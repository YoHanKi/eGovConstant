package com.github.yohanki.egovconstant.data

/**
 * Serialized form of [StdEntry] for `PersistentStateComponent`.
 *
 * Shape is dictated by the platform's `com.intellij.util.xmlb` serializer: a no-arg constructor and
 * mutable properties. The plugin used to route persistence through Gson as well; it no longer does,
 * because xmlb already handles this class and Gson was never a declared dependency.
 */
class StdEntryState() {
    @JvmField var type: String = EntryType.TERM.name
    @JvmField var koName: String = ""
    @JvmField var enAbbr: String? = null
    @JvmField var enName: String? = null
    @JvmField var description: String? = null
    @JvmField var descriptionEn: String? = null
    @JvmField var domainGroup: String? = null
    @JvmField var domainCategory: String? = null
    @JvmField var domainName: String? = null
    @JvmField var dataType: String? = null
    @JvmField var dataLength: String? = null
    @JvmField var dataScale: String? = null
    @JvmField var storageFormat: String? = null
    @JvmField var displayFormat: String? = null
    @JvmField var unit: String? = null
    @JvmField var allowedValues: String? = null
    @JvmField var synonyms: MutableList<String> = mutableListOf()
    @JvmField var forbiddenWords: MutableList<String> = mutableListOf()
    @JvmField var source: String = EntrySource.USER.name
    @JvmField var importedAt: Long = 0
    @JvmField var version: Int = 1

    constructor(entry: StdEntry) : this() {
        type = entry.type.name
        koName = entry.koName
        enAbbr = entry.enAbbr
        enName = entry.enName
        description = entry.description
        descriptionEn = entry.descriptionEn
        domainGroup = entry.domainGroup
        domainCategory = entry.domainCategory
        domainName = entry.domainName
        dataType = entry.dataType
        dataLength = entry.dataLength
        dataScale = entry.dataScale
        storageFormat = entry.storageFormat
        displayFormat = entry.displayFormat
        unit = entry.unit
        allowedValues = entry.allowedValues
        synonyms = entry.synonyms.toMutableList()
        forbiddenWords = entry.forbiddenWords.toMutableList()
        source = entry.source.name
        importedAt = entry.importedAt ?: 0
        version = entry.version
    }

    fun toEntry(): StdEntry = StdEntry(
        type = parseType(type),
        koName = koName,
        enAbbr = enAbbr,
        enName = enName,
        description = description,
        descriptionEn = descriptionEn,
        domainGroup = domainGroup,
        domainCategory = domainCategory,
        domainName = domainName,
        dataType = dataType,
        dataLength = dataLength,
        dataScale = dataScale,
        storageFormat = storageFormat,
        displayFormat = displayFormat,
        unit = unit,
        allowedValues = allowedValues,
        synonyms = synonyms.filter { it.isNotBlank() && it != "-" }.toSet(),
        forbiddenWords = forbiddenWords.filter { it.isNotBlank() && it != "-" }.toSet(),
        source = parseSource(source),
        importedAt = importedAt.takeIf { it > 0 },
        version = version,
    )

    companion object {
        fun parseType(raw: String?): EntryType =
            EntryType.entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
                ?: EntryType.TERM

        /**
         * Accepts the pre-2.0 vocabulary as well.
         *
         * Persisted state and the bundled data files still say `DEFAULT` or `XLSX`; `XLSX` is a
         * leftover from the spreadsheet importer removed in 1.4.1. Both mean "not authored by this
         * user", so both map to [EntrySource.BUNDLED] and stop surfacing in the UI.
         */
        fun parseSource(raw: String?): EntrySource = when (raw?.trim()?.uppercase()) {
            "USER" -> EntrySource.USER
            else -> EntrySource.BUNDLED
        }
    }
}

fun StdEntry.toState(): StdEntryState = StdEntryState(this)
