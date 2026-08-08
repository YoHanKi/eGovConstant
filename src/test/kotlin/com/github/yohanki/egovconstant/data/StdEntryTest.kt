package com.github.yohanki.egovconstant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StdEntryTest {

    private fun entry(type: EntryType, ko: String, abbr: String? = null, domain: String? = null) =
        StdEntry(
            type = type,
            koName = ko,
            enAbbr = abbr,
            enName = null,
            description = null,
            domainName = domain,
        )

    /**
     * The bug that silently dropped 152 of 7,200 bundled entries.
     *
     * `stableKey` omitted the entry type, so a TERM and a WORD sharing an abbreviation collided -- 149 such
     * pairs exist in the bundled data (`XCRD`, `ADDTX`, `RN`, ...). Because the loader appended words after
     * terms and assigned into a map, the WORD overwrote the TERM and took its domain and format metadata
     * with it.
     */
    @Test
    fun `stable key distinguishes types that share an abbreviation`() {
        val term = entry(EntryType.TERM, "X좌표", "XCRD")
        val word = entry(EntryType.WORD, "X좌표", "XCRD")
        assertNotEquals(term.stableKey, word.stableKey)
        assertEquals("TERM:XCRD", term.stableKey)
        assertEquals("WORD:XCRD", word.stableKey)
    }

    /**
     * Normalization is uniform across types now. TERM previously skipped the `uppercase()` that WORD
     * applied, so the two could not have been reconciled even with a type prefix.
     */
    @Test
    fun `stable key normalization does not depend on type`() {
        assertEquals("TERM:USER_ID", entry(EntryType.TERM, "사용자아이디", "user_id").stableKey)
        assertEquals("WORD:USER", entry(EntryType.WORD, "사용자", "  user  ").stableKey)
    }

    @Test
    fun `stable key falls back to the korean name when there is no abbreviation`() {
        assertEquals("TERM:사용자아이디", entry(EntryType.TERM, "사용자아이디").stableKey)
    }

    @Test
    fun `domain entries key on the domain name`() {
        assertEquals("DOMAIN:가격N10", entry(EntryType.DOMAIN, "가격N10", domain = "가격N10").stableKey)
    }

    @Test
    fun `stable key collapses internal whitespace`() {
        assertEquals(
            entry(EntryType.WORD, "x", "USER ID").stableKey,
            entry(EntryType.WORD, "x", "USER   ID").stableKey,
        )
    }

    /**
     * Descriptions are no longer index tokens. Indexing whole definition sentences accounted for roughly
     * two thirds of all index nodes while being unreachable in practice, and description prefix hits
     * crowded genuine matches out of the ranking.
     */
    @Test
    fun `index tokens exclude the description`() {
        val e = StdEntry(
            type = EntryType.TERM,
            koName = "사용자",
            enAbbr = "USER",
            enName = "User",
            description = "시스템을 이용하는 사람",
            synonyms = setOf("이용자"),
        )
        val tokens = e.indexTokens()
        assertTrue(tokens.containsAll(setOf("사용자", "USER", "User", "이용자")))
        assertFalse(tokens.any { it.contains("시스템") })
    }

    /** `-` is the dataset's "not applicable" placeholder: 6,379 synonym fields carry it. */
    @Test
    fun `index tokens drop placeholder values`() {
        val e = StdEntry(
            type = EntryType.WORD,
            koName = "사용자",
            enAbbr = "-",
            enName = "  ",
            description = null,
            synonyms = setOf("-", ""),
        )
        assertEquals(setOf("사용자"), e.indexTokens())
    }

    @Test
    fun `identifier base prefers the abbreviation and requires latin letters`() {
        assertEquals("USER_ID", entry(EntryType.TERM, "사용자아이디", "USER_ID").identifierBase())
        assertEquals(
            "User",
            StdEntry(EntryType.WORD, "사용자", null, "User", null).identifierBase(),
        )
        // A DOMAIN row has neither, and must not fall back to the Korean name.
        assertNull(entry(EntryType.DOMAIN, "가격N10", domain = "가격N10").identifierBase())
    }

    @Test
    fun `localized description falls back to whichever exists`() {
        val koOnly = StdEntry(EntryType.TERM, "사용자", "USER", null, "한국어 설명")
        assertEquals("한국어 설명", koOnly.localizedDescription(english = true))
        assertEquals("한국어 설명", koOnly.localizedDescription(english = false))

        val both = koOnly.copy(descriptionEn = "English description")
        assertEquals("English description", both.localizedDescription(english = true))
        assertEquals("한국어 설명", both.localizedDescription(english = false))
    }
}
