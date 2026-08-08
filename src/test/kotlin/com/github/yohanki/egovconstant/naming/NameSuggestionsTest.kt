package com.github.yohanki.egovconstant.naming

import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the completion insertion bug.
 *
 * The old expression was `prefix.substring(0, lastUpper) + camel.substring(lastUpper)`, applying an index
 * taken from the prefix to the unrelated suggestion string. Each case below threw
 * `StringIndexOutOfBoundsException` under that code; the dictionary's 51 abbreviations of two characters
 * or fewer made it routine, and `val userNm` alone was enough to trigger it.
 */
class NameSuggestionsTest {

    @Test
    fun `preserves the typed head and capitalizes the suggestion`() {
        assertEquals("userNm", NameSuggestions.applyToPrefix("userN", "nm"))
        assertEquals("userAccountNm", NameSuggestions.applyToPrefix("userAccountN", "nm"))
        assertEquals("orderNo", NameSuggestions.applyToPrefix("orderN", "no"))
    }

    /** The five inputs that reproduced the crash, now returning a sane identifier. */
    @Test
    fun `short suggestions no longer overflow the prefix index`() {
        assertEquals("userNm", NameSuggestions.applyToPrefix("userNm", "nm"))
        assertEquals("userNm", NameSuggestions.applyToPrefix("userName", "nm"))
        assertEquals("ordNo", NameSuggestions.applyToPrefix("ordNo", "no"))
        assertEquals("userAccountNrs", NameSuggestions.applyToPrefix("userAccountN", "nrs"))
        assertEquals("memberRegDprt", NameSuggestions.applyToPrefix("memberRegD", "dprt"))
    }

    @Test
    fun `no capital in the prefix means the suggestion is used as-is`() {
        assertEquals("userId", NameSuggestions.applyToPrefix("user", "userId"))
        assertEquals("userId", NameSuggestions.applyToPrefix("", "userId"))
    }

    /** A leading capital is not a word boundary, so the whole suggestion still replaces the prefix. */
    @Test
    fun `leading capital is not treated as a boundary`() {
        assertEquals("nm", NameSuggestions.applyToPrefix("Nm", "nm"))
        assertEquals("name", NameSuggestions.applyToPrefix("Name", "name"))
    }

    @Test
    fun `domain entries yield no identifier`() {
        val domain = StdEntry(
            type = EntryType.DOMAIN,
            koName = "가격N10",
            enAbbr = null,
            enName = null,
            description = null,
            domainName = "가격N10",
            dataType = "NUMERIC",
        )
        assertNull(NameSuggestions.variantsFor(domain))
        assertNull(NameSuggestions.textFor(domain, NameStyle.CAMEL))
        assertFalse(NameSuggestions.isInsertable(domain))
    }

    @Test
    fun `term entries yield all four spellings`() {
        val term = StdEntry(
            type = EntryType.TERM,
            koName = "사용자아이디",
            enAbbr = "USER_ID",
            enName = null,
            description = null,
        )
        assertTrue(NameSuggestions.isInsertable(term))
        assertEquals("userId", NameSuggestions.textFor(term, NameStyle.CAMEL))
        assertEquals("UserId", NameSuggestions.textFor(term, NameStyle.PASCAL))
        assertEquals("user_id", NameSuggestions.textFor(term, NameStyle.SNAKE))
        assertEquals("USER_ID", NameSuggestions.textFor(term, NameStyle.CONSTANT))
    }
}
