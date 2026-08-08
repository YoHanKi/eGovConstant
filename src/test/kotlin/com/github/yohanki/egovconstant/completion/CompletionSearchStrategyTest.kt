package com.github.yohanki.egovconstant.completion

import com.github.yohanki.egovconstant.data.BundledDictionary
import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.naming.NameStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Completion behaviour against the real bundled dictionary.
 *
 * The dictionary is a vocabulary, not a list of finished identifiers, so most useful identifiers are
 * composed rather than looked up whole. These tests pin that composition down.
 */
class CompletionSearchStrategyTest {

    private val index by lazy { DictionaryIndex(BundledDictionary.load()) }

    private fun inserts(prefix: String, limit: Int = 20): List<String> =
        CompletionSearchStrategy.suggest(index, prefix, NameStyle.CAMEL, limit).map { it.insertText }

    private fun modeOf(prefix: String, insertText: String): CompletionSearchStrategy.Mode? =
        CompletionSearchStrategy.suggest(index, prefix, NameStyle.CAMEL, 20)
            .firstOrNull { it.insertText == insertText }?.mode

    // ------------------------------------------------- composing a new word

    /**
     * The case that motivates the whole APPEND mode.
     *
     * `HS` is 주택 and `NM` is 명, but there is no `HS_NM` entry. Typing `hsN` therefore cannot be answered
     * by a lookup; it has to be read as "keep `hs`, start a word with N" and answered with `hsNm`.
     */
    @Test
    fun `a capital after a word composes a new word`() {
        val results = inserts("hsN")
        assertTrue("expected hsNm among $results", results.contains("hsNm"))
        assertEquals(CompletionSearchStrategy.Mode.APPEND, modeOf("hsN", "hsNm"))
    }

    @Test
    fun `composition works several words in`() {
        assertTrue(inserts("userAccountN").contains("userAccountNm"))
        assertTrue(inserts("orderD").any { it.startsWith("orderD") })
    }

    /** Every APPEND suggestion must keep what the user already typed, or the popup filters it out. */
    @Test
    fun `appended suggestions preserve the typed head`() {
        for (prefix in listOf("hsN", "userN", "userAccountN", "memberR")) {
            val head = prefix.substring(0, prefix.indexOfLast { it.isUpperCase() })
            val appended = CompletionSearchStrategy.suggest(index, prefix, NameStyle.CAMEL, 20)
                .filter { it.mode == CompletionSearchStrategy.Mode.APPEND }
            assertTrue("no suggestions for $prefix", appended.isNotEmpty())
            assertTrue(
                "every suggestion for '$prefix' must start with '$head'",
                appended.all { it.insertText.startsWith(head) },
            )
        }
    }

    // ------------------------------------------------- whole-prefix matches

    /**
     * A whole-prefix match replaces the prefix instead of being appended to it.
     *
     * Previously both readings were composed the same way, so typing `userNm` found the `USER_NM` entry
     * and built `user` + `UserNm` = `userUserNm`. The IDE's prefix matcher then dropped it, and the exact
     * match the user was clearly reaching for silently disappeared.
     */
    @Test
    fun `an exact match replaces the prefix rather than doubling it`() {
        val results = inserts("userNm")
        assertTrue("expected userNm among $results", results.contains("userNm"))
        assertFalse("must not compose onto itself", results.contains("userUserNm"))
    }

    @Test
    fun `a lowercase prefix still matches whole entries`() {
        assertTrue(inserts("usernm").contains("userNm"))
        assertTrue(inserts("user").contains("user"))
    }

    /** A leading capital is one word, not a head plus a tail. */
    @Test
    fun `a leading capital is not a word boundary`() {
        val results = inserts("Nm")
        assertTrue("expected nm among $results", results.contains("nm"))
        assertFalse(results.any { it.startsWith("Nm") && it != "Nm" })
    }

    // ------------------------------------------------- hygiene

    @Test
    fun `suggestions are unique`() {
        for (prefix in listOf("hsN", "user", "userNm", "n", "a")) {
            val results = inserts(prefix)
            assertEquals("duplicates for '$prefix'", results.size, results.distinct().size)
        }
    }

    /**
     * An exactly-typed standard name is confirmed rather than composed onto.
     *
     * `userNm` must come from the `USER_NM` 사용자명 entry, not from appending 명 to `user` -- both produce
     * the same text, but only one shows the user the term they actually mean.
     */
    @Test
    fun `an exactly typed name is attributed to the whole-prefix entry`() {
        val match = CompletionSearchStrategy.suggest(index, "userNm", NameStyle.CAMEL, 20)
            .first { it.insertText == "userNm" }
        assertEquals(CompletionSearchStrategy.Mode.REPLACE, match.mode)
        assertEquals("사용자명", match.ranked.entry.koName)
    }

    @Test
    fun `the limit is honoured`() {
        assertEquals(5, inserts("n", limit = 5).size)
        assertTrue(inserts("zzzzzzzz").isEmpty())
        assertTrue(inserts("", limit = 10).isEmpty())
    }

    /** DOMAIN entries produce no identifier, so they must never reach the popup. */
    @Test
    fun `domain entries are excluded`() {
        val results = inserts("가격", limit = 30)
        assertTrue("domain entries have no identifier: $results", results.none { it.contains("가격") })
    }
}
