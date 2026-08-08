package com.github.yohanki.egovconstant.data

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SettingsCategory
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import java.util.concurrent.atomic.AtomicReference

/** Counts describing what an import did. */
data class ImportSummary(
    val importedAt: Long,
    val added: Int = 0,
    val merged: Int = 0,
    val unchanged: Int = 0,
    val rejected: Int = 0,
) {
    val total: Int get() = added + merged + unchanged + rejected
}

class ImportSummaryState() {
    @JvmField var importedAt: Long = 0
    @JvmField var added: Int = 0
    @JvmField var merged: Int = 0
    @JvmField var unchanged: Int = 0
    @JvmField var rejected: Int = 0

    constructor(summary: ImportSummary) : this() {
        importedAt = summary.importedAt
        added = summary.added
        merged = summary.merged
        unchanged = summary.unchanged
        rejected = summary.rejected
    }

    fun toSummary() = ImportSummary(importedAt, added, merged, unchanged, rejected)
}

/**
 * The dictionary itself: the bundled dataset plus whatever the user imported.
 *
 * Application-level, not project-level. The data is a national standard and has nothing to do with any
 * particular project, and the old project scoping cost real money: opening N projects parsed the
 * bundled files N times and held N copies of the entries and index, an imported dictionary had to be
 * re-imported for every project, and the state file landed in `.idea/` where it was committed.
 *
 * Imported entries live in their own storage file with roaming disabled -- a user dictionary can be
 * megabytes, which is not something to push through settings sync.
 */
@Service(Service.Level.APP)
@State(
    name = "EgovConstantDictionary",
    storages = [Storage(value = "egovconstant-dictionary.xml", roamingType = RoamingType.DISABLED)],
    category = SettingsCategory.TOOLS,
)
class EgovDictionaryStore : PersistentStateComponent<EgovDictionaryStore.DictionaryState> {

    class DictionaryState() {
        @JvmField var userEntries: MutableList<StdEntryState> = mutableListOf()
        @JvmField var lastImport: ImportSummaryState? = null
    }

    private var myState = DictionaryState()

    /**
     * Parsed on first access, never re-parsed: the bundled files cannot change at runtime.
     *
     * Deliberately not loaded in the constructor. A `PersistentStateComponent` is constructed before
     * `loadState`, and this one was reached from the tool window's constructor, so ~3.7MB of JSON was
     * parsed on the event dispatch thread every time the tool window first opened.
     */
    private val bundled: List<StdEntry> by lazy { BundledDictionary.load() }

    /** Cached merge of bundled + user entries; the merge is not cheap enough to redo per call. */
    private val effective = AtomicReference<List<StdEntry>?>(null)

    override fun getState(): DictionaryState = myState

    override fun loadState(state: DictionaryState) {
        myState = state
        effective.set(null)
    }

    override fun noStateLoaded() {
        effective.set(null)
    }

    /** Number of bundled entries. Triggers bundled loading; call off the EDT. */
    fun bundledCount(): Int = bundled.size

    fun userCount(): Int = myState.userEntries.size

    fun lastImport(): ImportSummary? = myState.lastImport?.toSummary()

    /**
     * The entries search should see. Parses the bundled files on first use, so call from a background
     * thread.
     */
    fun effectiveEntries(useCustomOnly: Boolean): List<StdEntry> {
        // Custom-only is cheap to build from scratch and rarely asked for, so only the merged view
        // is cached.
        if (useCustomOnly) return dedupe(myState.userEntries.map { it.toEntry() })

        effective.get()?.let { return it }
        val merged = dedupe(bundled + myState.userEntries.map { it.toEntry() })
        effective.set(merged)
        return merged
    }

    /**
     * Collapses entries that share a [StdEntry.stableKey], combining them instead of discarding.
     *
     * The old loader assigned into a map, so a later entry silently replaced an earlier one. With the
     * type-qualified key that now only affects three records in the bundled data -- `납세자명`, `사업자명`
     * and `상호` each appear twice with different domain lengths -- but overwriting still lost the
     * synonyms attached to one of the two. Merging keeps them.
     */
    private fun dedupe(entries: List<StdEntry>): List<StdEntry> {
        val byKey = LinkedHashMap<String, StdEntry>(entries.size)
        for (entry in entries) {
            val key = entry.stableKey
            val existing = byKey[key]
            byKey[key] = if (existing == null) entry else merge(existing, entry)
        }
        return byKey.values.toList()
    }

    /**
     * Imports [incoming], merging into anything already present.
     *
     * @param rejected count of records the parser could not use, carried through for reporting.
     */
    fun import(incoming: List<StdEntry>, rejected: Int, now: Long): ImportSummary {
        var added = 0
        var merged = 0
        var unchanged = 0

        val byKey = LinkedHashMap<String, StdEntryState>(myState.userEntries.size + incoming.size)
        for (state in myState.userEntries) {
            byKey[state.toEntry().stableKey] = state
        }
        val bundledByKey = bundled.associateBy { it.stableKey }

        for (entry in incoming) {
            val key = entry.stableKey
            val existingUser = byKey[key]?.toEntry()
            val baseline = existingUser ?: bundledByKey[key]

            if (baseline == null) {
                byKey[key] = entry
                    .copy(source = EntrySource.USER, importedAt = now)
                    .toState()
                added++
                continue
            }

            val combined = merge(baseline, entry)
            if (combined == baseline) {
                unchanged++
            } else {
                byKey[key] = combined
                    .copy(
                        source = EntrySource.USER,
                        importedAt = now,
                        version = baseline.version + 1,
                    )
                    .toState()
                merged++
            }
        }

        myState.userEntries = byKey.values.toMutableList()
        val summary = ImportSummary(now, added, merged, unchanged, rejected)
        myState.lastImport = ImportSummaryState(summary)
        effective.set(null)
        return summary
    }

    /** Discards every imported entry. Callers must confirm first: this is not recoverable. */
    fun reset() {
        myState.userEntries = mutableListOf()
        myState.lastImport = null
        effective.set(null)
    }

    /** Adopts entries carried over from the pre-2.0 project-level store. */
    fun adoptMigrated(entries: List<StdEntry>, now: Long) {
        if (entries.isEmpty()) return
        import(entries.map { it.copy(source = EntrySource.USER) }, rejected = 0, now = now)
    }

    fun invalidate() {
        effective.set(null)
    }

    /**
     * Field-wise union that never silently discards a populated value.
     *
     * A present value on [existing] wins; a blank one is filled from [incoming]; collections are
     * unioned.
     */
    private fun merge(existing: StdEntry, incoming: StdEntry): StdEntry = existing.copy(
        enAbbr = existing.enAbbr.orIfBlank(incoming.enAbbr),
        enName = existing.enName.orIfBlank(incoming.enName),
        description = existing.description.orIfBlank(incoming.description),
        descriptionEn = existing.descriptionEn.orIfBlank(incoming.descriptionEn),
        domainGroup = existing.domainGroup.orIfBlank(incoming.domainGroup),
        domainCategory = existing.domainCategory.orIfBlank(incoming.domainCategory),
        domainName = existing.domainName.orIfBlank(incoming.domainName),
        dataType = existing.dataType.orIfBlank(incoming.dataType),
        dataLength = existing.dataLength.orIfBlank(incoming.dataLength),
        dataScale = existing.dataScale.orIfBlank(incoming.dataScale),
        storageFormat = existing.storageFormat.orIfBlank(incoming.storageFormat),
        displayFormat = existing.displayFormat.orIfBlank(incoming.displayFormat),
        unit = existing.unit.orIfBlank(incoming.unit),
        allowedValues = existing.allowedValues.orIfBlank(incoming.allowedValues),
        synonyms = (existing.synonyms + incoming.synonyms).filter { it.isNotBlank() }.toSet(),
        forbiddenWords = (existing.forbiddenWords + incoming.forbiddenWords)
            .filter { it.isNotBlank() }
            .toSet(),
    )

    private fun String?.orIfBlank(other: String?): String? = if (isNullOrBlank()) other else this

    companion object {
        fun getInstance(): EgovDictionaryStore = service()
    }
}
