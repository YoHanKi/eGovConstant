package com.github.yohanki.egovconstant.completion

import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.naming.NameStyle
import com.github.yohanki.egovconstant.naming.NameSuggestions

/**
 * Decides what a typed prefix should offer, and how the chosen entry becomes inserted text.
 *
 * Extracted from the contributor so it can be tested without the platform: the prefix arithmetic here is
 * where the pre-2.0 crash lived, and it had no test at all.
 *
 * ## Composing a new word after a capital
 *
 * The dictionary is a vocabulary, not a list of finished identifiers. `HS` is 주택 and `NM` is 명, but
 * `HS_NM` is not an entry -- so typing `hsN` has to be understood as "I have `hs`, now start a word with
 * N", and answered with `hsNm`. That is what [Mode.APPEND] does: it searches only the text after the last
 * capital and keeps everything before it.
 *
 * ## Why two modes
 *
 * The previous code searched both the tail and the whole prefix but composed every result the same way,
 * appending to the head. For a whole-prefix match that is wrong: typing `userNm` found the `USER_NM` entry
 * and then built `user` + `UserNm` = `userUserNm`. The IDE's prefix matcher quietly dropped it, so an exact
 * match disappeared instead of being offered. A whole-prefix match replaces the prefix; only a tail match
 * appends to it.
 */
object CompletionSearchStrategy {

    enum class Mode {
        /** The suggestion replaces the whole prefix. */
        REPLACE,

        /** The suggestion becomes a new word after the last capital, keeping the head. */
        APPEND,
    }

    data class Suggestion(
        val ranked: DictionaryIndex.Ranked,
        val mode: Mode,
        val insertText: String,
    )

    /**
     * @param limit maximum suggestions to return.
     * @param checkCanceled forwarded to the index so a stale keystroke stops early.
     */
    fun suggest(
        index: DictionaryIndex,
        prefix: String,
        style: NameStyle,
        limit: Int,
        checkCanceled: () -> Unit = {},
    ): List<Suggestion> {
        if (limit <= 0 || prefix.isEmpty()) return emptyList()

        val boundary = prefix.indexOfLast { it.isUpperCase() }
        val out = LinkedHashMap<String, Suggestion>(limit * 2)

        // A tail match is the more specific reading of the input, so it is collected first and wins on
        // ties. A leading capital is not a word boundary -- `Nm` is one word, not head plus tail.
        if (boundary > 0) {
            val tail = prefix.substring(boundary)
            collect(index, tail, style, limit, Mode.APPEND, prefix, out, checkCanceled)
        }

        if (out.size < limit) {
            collect(index, prefix, style, limit, Mode.REPLACE, prefix, out, checkCanceled)
        }

        return out.values.take(limit)
    }

    private fun collect(
        index: DictionaryIndex,
        query: String,
        style: NameStyle,
        limit: Int,
        mode: Mode,
        prefix: String,
        into: LinkedHashMap<String, Suggestion>,
        checkCanceled: () -> Unit,
    ) {
        val hits = index.search(DictionaryIndex.Query(text = query), limit, checkCanceled)
        for (hit in hits) {
            if (into.size >= limit) return
            val suggestion = NameSuggestions.textFor(hit.entry, style) ?: continue
            val insertText = when (mode) {
                Mode.APPEND -> NameSuggestions.applyToPrefix(prefix, suggestion)
                Mode.REPLACE -> suggestion
            }

            // An APPEND result that merely reproduces what is already typed is not a suggestion, and
            // letting it through would also claim the slot before the whole-prefix reading can fill it
            // with the right entry: typing `userNm` composes `user` + `Nm` from 명, when the entry the
            // user means is `USER_NM` 사용자명. Skipping it here lets REPLACE supply that one, correctly
            // attributed. A REPLACE result equal to the prefix is kept -- it confirms the name is
            // standard and shows its Korean term.
            if (mode == Mode.APPEND && insertText == prefix) continue

            // Keyed by the text that ends up in the file: two entries that would insert the same thing are
            // one suggestion as far as the user is concerned.
            into.putIfAbsent(insertText, Suggestion(hit, mode, insertText))
        }
    }
}
