package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.EntrySource
import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.naming.NameStyle

/**
 * Turns model values into text for the UI.
 *
 * Enum constants used to be printed raw: the type filter listed TERM, WORD and DOMAIN, result rows were
 * prefixed with the same names in square brackets, and the detail pane showed `Source: XLSX` -- a value
 * that only exists because the
 * bundled data was produced by a spreadsheet importer deleted in 1.4.1, and which every one of the 7,200
 * bundled records carried. None of that is meaningful to a user.
 */
object EgovPresentation {

    fun typeLabel(type: EntryType): String = when (type) {
        EntryType.TERM -> EgovBundle.message("type.term")
        EntryType.WORD -> EgovBundle.message("type.word")
        EntryType.DOMAIN -> EgovBundle.message("type.domain")
    }

    fun sourceLabel(source: EntrySource): String = when (source) {
        EntrySource.BUNDLED -> EgovBundle.message("source.bundled")
        EntrySource.USER -> EgovBundle.message("source.user")
    }

    /** Case names are conventions, not prose, so they are deliberately not translated. */
    fun styleLabel(style: NameStyle): String = when (style) {
        NameStyle.CAMEL -> "camelCase"
        NameStyle.PASCAL -> "PascalCase"
        NameStyle.SNAKE -> "snake_case"
        NameStyle.CONSTANT -> "CONSTANT_CASE"
    }

    /** Description in the UI language, falling back to whichever the entry has. */
    fun description(entry: StdEntry): String? = entry.localizedDescription(EgovBundle.isEnglish())

    /**
     * Compact data type, e.g. `NUMERIC(10)` or `NUMERIC(15,2)`.
     *
     * `TERM` entries carry no type of their own; they reference a domain by name and the store resolves
     * that reference before indexing, so by the time an entry reaches the UI the fields are populated.
     */
    fun dataType(entry: StdEntry): String? {
        val base = entry.dataType?.takeIf { it.isNotBlank() } ?: return null
        val length = entry.dataLength?.takeIf { it.isNotBlank() } ?: return base
        val scale = entry.dataScale?.takeIf { it.isNotBlank() && it != "0" }
        return if (scale == null) "$base($length)" else "$base($length,$scale)"
    }

    /**
     * What belongs in a lookup element's type slot -- the place the IDE reserves for the type of the
     * thing being completed.
     *
     * For a `TERM` that is the column type inherited from its domain. `WORD` entries have no type, and
     * putting their English name there -- which is what used to happen, for all 1,699 of them -- reads
     * as one: a popup row ending in `Account` looks like it completes something of that type. They get
     * their kind instead, which is the distinction that actually matters when choosing: a `TERM` is a
     * finished name, a `WORD` is a fragment to compose one from.
     */
    fun completionTypeText(entry: StdEntry): String =
        dataType(entry) ?: if (entry.type == EntryType.TERM) "" else typeLabel(entry.type)
}
