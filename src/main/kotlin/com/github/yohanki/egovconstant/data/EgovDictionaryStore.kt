package com.github.yohanki.egovconstant.data

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SettingsCategory
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import java.util.concurrent.atomic.AtomicReference

/**
 * What to do about an incoming entry that already exists.
 *
 * Asked before importing rather than assumed, because both readings are legitimate: a shared team
 * dictionary is usually meant to win, while a personal one usually is not.
 */
enum class ImportPolicy {
    /** Keep values already present, fill blanks from the import, union collections. The safe default. */
    MERGE,

    /** Let the imported values win, still unioning collections so nothing is lost outright. */
    OVERWRITE,

    /** Leave existing entries untouched and import only the genuinely new ones. */
    SKIP,
}

/** Counts describing what an import did. */
data class ImportSummary(
    val importedAt: Long,
    val added: Int = 0,
    val merged: Int = 0,
    val unchanged: Int = 0,
    val skipped: Int = 0,
    val rejected: Int = 0,
) {
    val total: Int get() = added + merged + unchanged + skipped + rejected
}

class ImportSummaryState() {
    @JvmField var importedAt: Long = 0
    @JvmField var added: Int = 0
    @JvmField var merged: Int = 0
    @JvmField var unchanged: Int = 0
    @JvmField var skipped: Int = 0
    @JvmField var rejected: Int = 0

    constructor(summary: ImportSummary) : this() {
        importedAt = summary.importedAt
        added = summary.added
        merged = summary.merged
        unchanged = summary.unchanged
        skipped = summary.skipped
        rejected = summary.rejected
    }

    fun toSummary() = ImportSummary(importedAt, added, merged, unchanged, skipped, rejected)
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

    class DictionaryState {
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

    fun userCount(): Int = myState.userEntries.size

    fun lastImport(): ImportSummary? = myState.lastImport?.toSummary()

    /**
     * The entries search should see. Parses the bundled files on first use, so call from a background
     * thread.
     */
    fun effectiveEntries(useCustomOnly: Boolean): List<StdEntry> {
        // Custom-only is cheap to build from scratch and rarely asked for, so only the merged view
        // is cached.
        if (useCustomOnly) return resolveDomains(dedupe(myState.userEntries.map { it.toEntry() }))

        effective.get()?.let { return it }
        val merged = resolveDomains(dedupe(bundled + myState.userEntries.map { it.toEntry() }))
        effective.set(merged)
        return merged
    }

    /**
     * Copies domain metadata onto the entries that reference a domain by name.
     *
     * The dataset models the term-to-domain relationship as a string reference and nothing resolved it.
     * Every one of the 5,395 bundled `TERM` rows carries a `domainName` such as `명V100`, and not one
     * carries `dataType`, `dataLength`, `dataScale`, `domainGroup` or `unit` -- those live on the 106
     * `DOMAIN` rows. Three separate features were reading fields that are empty for every term in the
     * dictionary:
     *
     *  - the lookup element's type slot, which is the whole point of showing `VARCHAR(100)` beside a
     *    suggested column name, was blank for every `TERM` and fell back to `enName`, which `TERM`
     *    entries never have either;
     *  - the detail pane's data-type row was never rendered;
     *  - `DictionaryIndex.Query.domainGroup` and `domainCategory` filtered on a field no term had, so a
     *    filtered search could only ever return domains.
     *
     * The reference resolves completely -- all 5,395 terms name one of the 106 domains, with no dangling
     * values -- so this is a join the data always supported and nobody performed.
     *
     * Only blank fields are filled. An imported entry that states its own type keeps it, and `DOMAIN`
     * rows are left alone: they are the source, not a target.
     */
    private fun resolveDomains(entries: List<StdEntry>): List<StdEntry> {
        val domains = HashMap<String, StdEntry>()
        for (entry in entries) {
            if (entry.type != EntryType.DOMAIN) continue
            val name = entry.domainName?.takeIf { it.isNotBlank() } ?: continue
            domains.putIfAbsent(domainKey(name), entry)
        }
        if (domains.isEmpty()) return entries

        return entries.map { entry ->
            if (entry.type == EntryType.DOMAIN) return@map entry
            val name = entry.domainName?.takeIf { it.isNotBlank() } ?: return@map entry
            val domain = domains[domainKey(name)] ?: return@map entry
            entry.copy(
                domainGroup = entry.domainGroup.orIfBlank(domain.domainGroup),
                domainCategory = entry.domainCategory.orIfBlank(domain.domainCategory),
                dataType = entry.dataType.orIfBlank(domain.dataType),
                dataLength = entry.dataLength.orIfBlank(domain.dataLength),
                dataScale = entry.dataScale.orIfBlank(domain.dataScale),
                unit = entry.unit.orIfBlank(domain.unit),
            )
            // `allowedValues` and the storage/display formats are deliberately not inherited: a term
            // carries its own, and they are more specific than the domain's.
        }
    }

    private fun domainKey(name: String): String = name.trim().replace(WHITESPACE, " ").uppercase()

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
     * How many of [incoming] already exist, so the UI can ask what to do before anything is written.
     */
    fun conflictCount(incoming: List<StdEntry>): Int {
        if (incoming.isEmpty()) return 0
        val existing = HashSet<String>(myState.userEntries.size * 2)
        myState.userEntries.forEach { existing += it.toEntry().stableKey }
        bundled.forEach { existing += it.stableKey }
        return incoming.count { it.stableKey in existing }
    }

    /** The entries the user imported, for export. */
    fun userEntries(): List<StdEntry> = myState.userEntries.map { it.toEntry() }

    /**
     * Imports [incoming] according to [policy].
     *
     * @param rejected count of records the parser could not use, carried through for reporting.
     */
    fun import(
        incoming: List<StdEntry>,
        rejected: Int,
        now: Long,
        policy: ImportPolicy = ImportPolicy.MERGE,
    ): ImportSummary {
        var added = 0
        var merged = 0
        var unchanged = 0
        var skipped = 0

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

            if (policy == ImportPolicy.SKIP) {
                skipped++
                continue
            }

            // OVERWRITE reverses the argument order: whichever side is first wins each populated field.
            val combined = when (policy) {
                ImportPolicy.OVERWRITE -> merge(entry, baseline)
                else -> merge(baseline, entry)
            }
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
        val summary = ImportSummary(now, added, merged, unchanged, skipped, rejected)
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
        private val WHITESPACE = Regex("\\s+")

        fun getInstance(): EgovDictionaryStore = service()
    }
}
