package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.EntrySource
import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.naming.NameStyle

/**
 * Turns model values into text for the UI.
 *
 * Enum constants used to be printed raw: the type filter listed `TERM`/`WORD`/`DOMAIN`, result rows were
 * prefixed `[TERM]`, and the detail pane showed `Source: XLSX` -- a value that only exists because the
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
     * Compact data type, e.g. `NUMERIC(10)`.
     *
     * This is what belongs in a lookup element's type text -- the slot the IDE reserves for the type of
     * the thing being completed. The contributor previously put the entry's own enum name there.
     */
    fun dataType(entry: StdEntry): String? {
        val base = entry.dataType ?: return null
        val length = entry.dataLength ?: return base
        return "$base($length)"
    }

    /** Secondary line for a result row: the English name if there is one, else the domain. */
    fun secondaryText(entry: StdEntry): String? = entry.enName ?: entry.domainName
}
