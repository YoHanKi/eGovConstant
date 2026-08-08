package com.github.yohanki.egovconstant.service

import com.github.yohanki.egovconstant.data.DictionaryJsonWriter
import com.github.yohanki.egovconstant.data.EgovDictionaryStore
import com.github.yohanki.egovconstant.data.EgovSettings
import com.github.yohanki.egovconstant.data.ImportPolicy
import com.github.yohanki.egovconstant.data.ImportSummary
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.messages.Topic
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Notified whenever the dictionary or a setting that affects it changes. */
interface EgovDictionaryListener {
    fun dictionaryChanged()

    companion object {
        @Topic.AppLevel
        val TOPIC: Topic<EgovDictionaryListener> =
            Topic.create("eGovConstant dictionary changed", EgovDictionaryListener::class.java)
    }
}

/** Whether the index is usable yet. */
enum class IndexStatus { NOT_STARTED, BUILDING, READY }

/**
 * Owns the search index and is the only thing allowed to build one.
 *
 * ## Why ownership is centralized
 *
 * Index construction previously happened in four separate places, guarded only by a `@Volatile`
 * null check. `@Volatile` gives visibility, not atomicity, so two completion threads arriving together
 * each built a full index and one was thrown away. Worse, the lazy build ran wherever it was first
 * touched -- including the tool window constructor on the event dispatch thread, where it parsed the
 * bundled files and indexed 7,200 entries while the UI was blocked.
 *
 * Now there is a single build path, it always runs on a background executor, and the result is swapped
 * in atomically. Callers ask for the index and get `null` if it is not ready rather than causing it to
 * be built underneath them.
 */
@Service(Service.Level.APP)
class DictionaryService {

    private val log = logger<DictionaryService>()

    private val index = AtomicReference<DictionaryIndex?>(null)
    private val building = AtomicBoolean(false)

    private val store: EgovDictionaryStore get() = EgovDictionaryStore.getInstance()
    private val settings: EgovSettings get() = EgovSettings.getInstance()

    /**
     * The index, or `null` when it is still being built.
     *
     * Never blocks and never builds on the calling thread. A background build is scheduled if none is
     * running, so the first caller warms the index for the next one.
     */
    fun indexIfReady(): DictionaryIndex? {
        val current = index.get()
        if (current != null) return current
        scheduleBuild()
        return null
    }

    fun status(): IndexStatus = when {
        index.get() != null -> IndexStatus.READY
        building.get() -> IndexStatus.BUILDING
        else -> IndexStatus.NOT_STARTED
    }

    /**
     * Builds the index on the calling thread.
     *
     * Only for background contexts that genuinely need a result now -- a REST request, or a test.
     */
    fun indexBlocking(): DictionaryIndex {
        index.get()?.let { return it }
        val built = buildIndex()
        index.set(built)
        return built
    }

    /** Runs a search, returning an empty list when the index is not ready yet. */
    fun search(
        query: DictionaryIndex.Query,
        limit: Int = DictionaryIndex.DEFAULT_LIMIT,
    ): List<DictionaryIndex.Ranked> {
        val idx = indexIfReady() ?: return emptyList()
        // Forwarded so a search abandoned mid-flight actually stops instead of running to completion.
        return idx.search(query, limit) { ProgressManager.checkCanceled() }
    }

    private fun scheduleBuild() {
        if (!building.compareAndSet(false, true)) return
        AppExecutorUtil.getAppExecutorService().execute {
            try {
                val built = buildIndex()
                index.set(built)
                notifyChanged()
            } catch (e: ProcessCanceledException) {
                // Must propagate: swallowing this breaks platform cancellation.
                throw e
            } catch (e: Throwable) {
                log.warn("Failed to build the eGovConstant dictionary index", e)
            } finally {
                building.set(false)
            }
        }
    }

    private fun buildIndex(): DictionaryIndex {
        val entries = store.effectiveEntries(settings.useCustomOnly)
        return DictionaryIndex(entries)
    }

    /** Drops the index and rebuilds in the background. */
    fun invalidate() {
        store.invalidate()
        index.set(null)
        scheduleBuild()
        notifyChanged()
    }

    fun entryCount(): Int = index.get()?.size ?: 0

    fun userEntryCount(): Int = store.userCount()

    fun lastImport(): ImportSummary? = store.lastImport()

    /**
     * Imports parsed entries. Must be called from a background thread.
     *
     * @param rejected how many records the parser rejected, so the UI can report them.
     * @param policy what to do with entries that already exist.
     */
    fun importEntries(
        entries: List<StdEntry>,
        rejected: Int,
        policy: ImportPolicy = ImportPolicy.MERGE,
    ): ImportSummary {
        val summary = store.import(entries, rejected, System.currentTimeMillis(), policy)
        index.set(null)
        scheduleBuild()
        return summary
    }

    /** How many of [entries] already exist, so the UI can ask before overwriting anything. */
    fun conflictCount(entries: List<StdEntry>): Int = store.conflictCount(entries)

    /** The user's own entries, serialized for sharing with a team. */
    fun exportUserEntries(): String = DictionaryJsonWriter.write(store.userEntries())

    fun hasUserEntries(): Boolean = store.userCount() > 0

    fun resetToBundled() {
        store.reset()
        invalidate()
    }

    private fun notifyChanged() {
        val app = ApplicationManager.getApplication()
        if (app == null || app.isDisposed) return
        // Published on a pooled thread; listeners that touch Swing must hop to the EDT themselves.
        app.messageBus.syncPublisher(EgovDictionaryListener.TOPIC).dictionaryChanged()
    }

    companion object {
        fun getInstance(): DictionaryService = service()
    }
}
