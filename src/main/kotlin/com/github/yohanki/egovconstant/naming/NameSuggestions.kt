package com.github.yohanki.egovconstant.naming

import com.github.yohanki.egovconstant.data.StdEntry

/**
 * The single place that decides what identifier an entry yields.
 *
 * This policy used to be copy-pasted into four call sites -- the completion contributor, the search
 * panel's copy action, its insert action, and the rename intention -- each spelling out
 * `enAbbr ?: enName ?: koName` followed by `NameGenerator.fromAbbreviation(...).camel`. Any change had
 * to be made in four places, and the `snake` and `pascal` spellings that `NameGenerator` computed were
 * discarded by all four.
 */
object NameSuggestions {

    /**
     * Identifier spellings for [entry], or `null` when it cannot produce one.
     *
     * `null` is the honest answer for all 106 `DOMAIN` entries: they carry no Latin surface, and the
     * old Korean-name fallback wrote identifiers like `가격n10` into source files.
     */
    fun variantsFor(entry: StdEntry): NameVariants? = NameGenerator.from(entry.identifierBase())

    fun textFor(entry: StdEntry, style: NameStyle): String? = variantsFor(entry)?.forStyle(style)

    /** True when [entry] can be inserted into code, i.e. an identifier exists for it. */
    fun isInsertable(entry: StdEntry): Boolean = entry.identifierBase() != null

    /**
     * Rewrites a completion insertion so the part the user already typed is preserved.
     *
     * Given `userAccountN` with the caret after a capital `N`, and a suggestion whose camel spelling is
     * `nm`, the result is `userAccountNm`.
     *
     * The previous implementation computed `prefix.substring(0, lastUpper) + camel.substring(lastUpper)`
     * -- applying an index taken from the *prefix* to the *suggestion*. The two strings are unrelated,
     * so it threw [StringIndexOutOfBoundsException] whenever the suggestion was shorter than the index,
     * which the dictionary's many two-letter abbreviations (`ID`, `NO`, `YN`, `CD`; 51 of two characters
     * or fewer, 1,208 of four or fewer) made routine. Typing `val userNm` was enough to trigger it. Even
     * when it did not throw, the result was wrong: `usrI` plus `ipAddr` produced `usrddr`.
     */
    fun applyToPrefix(prefix: String, suggestion: String): String {
        val boundary = prefix.indexOfLast { it.isUpperCase() }
        if (boundary <= 0) return suggestion
        val head = prefix.substring(0, boundary)
        val tail = suggestion.replaceFirstChar { it.uppercaseChar() }
        return head + tail
    }
}
