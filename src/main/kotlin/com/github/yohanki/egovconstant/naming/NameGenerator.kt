package com.github.yohanki.egovconstant.naming

/** The four identifier spellings offered for a dictionary entry. */
data class NameVariants(
    val camel: String,
    val pascal: String,
    val snake: String,
    val constant: String,
) {
    fun forStyle(style: NameStyle): String = when (style) {
        NameStyle.CAMEL -> camel
        NameStyle.PASCAL -> pascal
        NameStyle.SNAKE -> snake
        NameStyle.CONSTANT -> constant
    }
}

enum class NameStyle { CAMEL, PASCAL, SNAKE, CONSTANT }

/**
 * Turns a standard abbreviation into identifier spellings.
 *
 * ## What changed and why
 *
 * The previous implementation carried an `acronyms` set (`API`, `URL`, `JSON`, ...) and a `suffixes`
 * set (`YN`, `CD`, `NO`, ...) that were intended to keep those tokens upper-cased. Neither worked:
 * the shared `capitalizeFirst()` helper lower-cased everything after the first character, so the
 * acronym branch and the ordinary branch produced identical output for every input, and `suffixes`
 * was never consulted by the camel-case path at all -- only by the snake-case path, which is how
 * `USER_ID_YN` came out as `user_id_YN`. Measured over the bundled data, 1,230 abbreviations produced
 * a mixed-case snake spelling.
 *
 * Rather than repair the sets, they are gone. Acronym preservation is the wrong target for this
 * vocabulary: Korean public-sector Java code spells `USER_ID_YN` as `userIdYn`, not `userIdYN`, and
 * treating every token as an ordinary word is both the prevailing convention and the only rule that
 * keeps all four spellings internally consistent.
 *
 * Tokenization was also wrong. The doc comment claimed to split on "non-alphanumeric boundaries" but
 * only ever split on underscores, so a `WORD` entry's English name -- `Reference Amount For One
 * Serving` -- became the un-compilable identifier `reference amount for one serving`.
 */
object NameGenerator {

    /**
     * @return spellings for [base], or `null` when [base] is not something an identifier can be built
     *   from.
     *
     * The null case is load-bearing. All 106 `DOMAIN` entries lack both an abbreviation and an English
     * name, and callers used to fall back to the Korean name, generating identifiers like `가격n10` and
     * inserting them into Java and Kotlin source. Refusing is the correct answer; the UI disables
     * insertion for those rows instead of offering a broken name.
     *
     * Two things are refused:
     *
     *  - input with no Latin letters at all, which is the original check;
     *  - input that *mixes* Korean with Latin. [tokenize] treats a Hangul syllable as a separator and
     *    drops it, so `가격N10` survived the letter check on the strength of its `n` and came back as the
     *    identifier `n10` -- as did `API명` -> `api` and `CPU사용률` -> `cpu`. The tool window never showed
     *    these because it goes through [com.github.yohanki.egovconstant.data.StdEntry.identifierBase],
     *    but `GET /convert` calls this function directly, so the MCP server handed them to agents.
     */
    fun from(base: String?): NameVariants? {
        val input = base ?: return null
        if (input.any(::isIgnorableLetter)) return null

        val raw = tokenize(input)
        if (raw.isEmpty()) return null
        // Checked before the leading-digit fix below, which would otherwise supply the very letter being
        // looked for and turn "123" into the identifier "n123".
        if (raw.none { token -> token.any { it in 'a'..'z' } }) return null

        val tokens = ensureValidStart(raw)

        return NameVariants(
            camel = tokens.first() + tokens.drop(1).joinToString("") { it.capitalizeAscii() },
            pascal = tokens.joinToString("") { it.capitalizeAscii() },
            snake = tokens.joinToString("_"),
            constant = tokens.joinToString("_") { it.uppercase() },
        )
    }

    /**
     * Splits on every non-alphanumeric character and on camel-case boundaries, lower-casing each part.
     *
     * A digit run is kept attached to the token it follows (`V100` stays one token) because the
     * dataset's domain names rely on that grouping, but a leading digit is separated so the camel-case
     * spelling never begins with one.
     */
    private fun tokenize(raw: String): List<String> {
        val tokens = ArrayList<String>(4)
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                tokens += current.toString().lowercase()
                current.clear()
            }
        }

        raw.trim().forEachIndexed { i, c ->
            when {
                !isAsciiAlphanumeric(c) -> flush()
                c in 'A'..'Z' && i > 0 && raw[i - 1] in 'a'..'z' -> {
                    flush()
                    current.append(c)
                }
                else -> current.append(c)
            }
        }
        flush()
        return tokens
    }

    /** Java and Kotlin both reject an identifier that begins with a digit. */
    private fun ensureValidStart(tokens: List<String>): List<String> {
        if (tokens.first().first().isDigit()) {
            return listOf("n" + tokens.first()) + tokens.drop(1)
        }
        return tokens
    }

    private fun isAsciiAlphanumeric(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    /**
     * A letter [tokenize] would silently discard rather than transliterate.
     *
     * Punctuation and whitespace are legitimate separators -- `Reference Amount For One Serving` has to
     * split somewhere. A letter is different: dropping it loses meaning, and what comes out is a name
     * that looks deliberate and means something else. Covers Hangul and any other non-Latin script,
     * since the failure is the same for all of them.
     */
    private fun isIgnorableLetter(c: Char): Boolean = c.isLetter() && !isAsciiAlphanumeric(c)

    private fun String.capitalizeAscii(): String =
        if (isEmpty()) this else this[0].uppercaseChar() + substring(1)
}
