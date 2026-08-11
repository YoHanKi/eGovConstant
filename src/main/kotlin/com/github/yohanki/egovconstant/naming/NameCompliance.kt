package com.github.yohanki.egovconstant.naming

import com.github.yohanki.egovconstant.index.DictionaryIndex

/**
 * Checks an identifier against the standard vocabulary, and says how to spell it if it is off.
 *
 * ## What "standard" means here
 *
 * The public-sector standard defines *words* (공통표준단어), each with a Korean name, an English name
 * and an English abbreviation, and composes *terms* (공통표준용어) out of them. It is the abbreviation
 * that becomes the physical column name -- and, by the same convention, the field name in eGovFrame
 * code. `USER_NM` is standard; `USER_NAME` is the same concept spelled the way the standard says not
 * to.
 *
 * The dictionary has carried both spellings for all 1,699 words since the beginning. Nothing read them
 * together, and one thing read them in a way that was actively wrong: `GET /convert` decided whether a
 * name was standard with [DictionaryIndex.isKnownWord], which is the spell checker's question and
 * accepts English names as well as abbreviations. So the endpoint whose purpose is to stop an agent
 * inventing identifiers answered `"standard": true` for `USER_NAME`.
 *
 * ## What it deliberately does not do
 *
 * A token that is neither an abbreviation nor a word the dictionary knows leaves the name unresolvable,
 * and [Result.suggestion] stays `null` rather than offering a name that is half standardized. Most code
 * is like this -- `httpClient`, `dtoList` -- and it is not this dictionary's business to rename it.
 */
object NameCompliance {

    /** A word that should be spelled as its standard abbreviation. */
    data class Replacement(val word: String, val abbreviation: String)

    data class Result(
        /** The input's own four spellings, so a caller does not have to generate them again. */
        val variants: NameVariants,
        /** Lowercase subtokens the name is made of, in order. */
        val tokens: List<String>,
        /** Tokens that are neither a standard abbreviation nor a word the dictionary knows. */
        val unknown: List<String>,
        /** Words that are known but spelled out rather than abbreviated. */
        val replacements: List<Replacement>,
        /** Spellings of the fully standardized name, or `null` when it cannot be produced. */
        val suggestion: NameVariants?,
    ) {
        /** True when every token is already a standard abbreviation. */
        val isStandard: Boolean get() = unknown.isEmpty() && replacements.isEmpty()
    }

    /**
     * @return the verdict for [name], or `null` when it cannot become an identifier at all -- the same
     *   condition [NameGenerator.from] refuses on, such as a Korean or mixed-script name.
     */
    fun check(index: DictionaryIndex, name: String): Result? {
        val variants = NameGenerator.from(name) ?: return null
        // The generator's own tokenization, recovered from the spelling that spells it out. Splitting
        // the input again would risk disagreeing with the name being reported alongside it.
        val tokens = variants.snake.split('_').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null

        val unknown = ArrayList<String>()
        val replacements = ArrayList<Replacement>()
        val standardized = ArrayList<String>(tokens.size)

        for (token in tokens) {
            if (index.isStandardAbbreviation(token)) {
                standardized += token
                continue
            }
            val abbreviation = index.standardAbbreviationFor(token)
            if (abbreviation == null) {
                unknown += token
                standardized += token
            } else {
                replacements += Replacement(token, abbreviation)
                standardized += abbreviation
            }
        }

        return Result(
            variants = variants,
            tokens = tokens,
            unknown = unknown,
            replacements = replacements,
            // Only when the whole name resolves: a suggestion is something a rename refactoring will be
            // run with, and half of a standard name is not a name anyone asked for.
            suggestion = if (replacements.isEmpty() || unknown.isNotEmpty()) null
            else NameGenerator.from(standardized.joinToString("_")),
        )
    }
}
