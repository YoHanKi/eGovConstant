package com.github.yohanki.egovconstant.data

import com.github.yohanki.egovconstant.json.jsonEscape

/**
 * Serializes entries back to the same JSON the import panel accepts.
 *
 * Exists so a team can share a dictionary: one person curates the entries and exports a file, everyone
 * else imports it. Round-trips through [DictionaryJson], and omits `source` and `importedAt` because those
 * describe this installation rather than the data.
 */
object DictionaryJsonWriter {

    fun write(entries: List<StdEntry>): String {
        val sb = StringBuilder(entries.size * 160)
        sb.append("[\n")
        entries.forEachIndexed { index, entry ->
            if (index > 0) sb.append(",\n")
            appendEntry(sb, entry)
        }
        sb.append("\n]\n")
        return sb.toString()
    }

    private fun appendEntry(sb: StringBuilder, entry: StdEntry) {
        val fields = ArrayList<String>(16)

        fun text(name: String, value: String?) {
            val trimmed = value?.trim()
            if (!trimmed.isNullOrEmpty()) fields += "\"$name\": \"${jsonEscape(trimmed)}\""
        }

        fun list(name: String, values: Collection<String>) {
            val cleaned = values.mapNotNull { it.trim().takeIf(String::isNotEmpty) }
            if (cleaned.isEmpty()) return
            fields += "\"$name\": [" + cleaned.joinToString(", ") { "\"${jsonEscape(it)}\"" } + "]"
        }

        fields += "\"type\": \"${entry.type.name}\""
        text("koName", entry.koName)
        text("enAbbr", entry.enAbbr)
        text("enName", entry.enName)
        text("description", entry.description)
        text("descriptionEn", entry.descriptionEn)
        text("domainGroup", entry.domainGroup)
        text("domainCategory", entry.domainCategory)
        text("domainName", entry.domainName)
        text("dataType", entry.dataType)
        text("dataLength", entry.dataLength)
        text("dataScale", entry.dataScale)
        text("storageFormat", entry.storageFormat)
        text("displayFormat", entry.displayFormat)
        text("unit", entry.unit)
        text("allowedValues", entry.allowedValues)
        list("synonyms", entry.synonyms)
        list("forbiddenWords", entry.forbiddenWords)

        // Indented rather than minified: an exported file is meant to be read, reviewed and committed.
        sb.append("  {\n    ").append(fields.joinToString(",\n    ")).append("\n  }")
    }
}
