package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.index.DictionaryIndex

/**
 * Locates the part of a result row that the query actually matched.
 *
 * Separated from the renderer so it can be tested without a `JList`, a look-and-feel or an IDE.
 *
 * ## Why not `indexOf`
 *
 * The renderer used a plain case-insensitive `indexOf`, while claiming in its own documentation to
 * ignore separators the way the index does. It does not: the index normalizes `USER_ID`, `user id` and
 * `userid` to one string, so all three retrieve the same entry -- but the row that came back highlighted
 * nothing unless the query happened to be spelled exactly as the row was. Typing `user_id` matched
 * `USER_ID` and then drew it plain, which reads as "this row is here for some other reason".
 *
 * Both sides are normalized here, and the match is mapped back to offsets in the original string so the
 * row still shows the entry's own spelling.
 */
object EgovMatchRange {

    /**
     * Indices in [text] covered by [query], or `null` when the query does not occur in it.
     *
     * The range is inclusive at both ends, and can be wider than the query: a query of `userid` against
     * `USER_ID` covers the underscore between the two halves, since highlighting `USER` and `ID` but not
     * what joins them would be less legible, not more.
     */
    fun of(text: String, query: String): IntRange? {
        val needle = DictionaryIndex.normalize(query.trim())
        if (needle.isEmpty() || text.isEmpty()) return null

        // Normalized text plus, for each of its characters, where it came from.
        val folded = StringBuilder(text.length)
        val origin = IntArray(text.length)
        for ((i, c) in text.withIndex()) {
            if (DictionaryIndex.isSeparator(c)) continue
            origin[folded.length] = i
            folded.append(c.lowercaseChar())
        }

        val start = folded.indexOf(needle)
        if (start < 0) return null
        return origin[start]..origin[start + needle.length - 1]
    }
}
