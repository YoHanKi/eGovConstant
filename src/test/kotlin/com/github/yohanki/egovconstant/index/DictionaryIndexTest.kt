package com.github.yohanki.egovconstant.index

import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioural tests for search.
 *
 * The previous test class could not detect any of the real defects: every case called `search` with the
 * default unlimited `limit`, so candidate truncation and the filter-ordering bug were structurally
 * invisible, and its "synonym boost" case passed even with the boost set to zero because the second entry
 * was never a candidate in the first place.
 */
class DictionaryIndexTest {

    private fun term(ko: String, abbr: String?, synonyms: Set<String> = emptySet(), desc: String? = null) =
        StdEntry(
            type = EntryType.TERM,
            koName = ko,
            enAbbr = abbr,
            enName = null,
            description = desc,
            synonyms = synonyms,
        )

    private fun word(ko: String, abbr: String, en: String?) =
        StdEntry(type = EntryType.WORD, koName = ko, enAbbr = abbr, enName = en, description = null)

    private fun domain(ko: String) =
        StdEntry(
            type = EntryType.DOMAIN,
            koName = ko,
            enAbbr = null,
            enName = null,
            description = null,
            domainName = ko,
            dataType = "NUMERIC",
        )

    private val entries = listOf(
        term("사용자", "USER"),
        term("사용자명", "USER_NM"),
        term("사용자아이디", "USER_ID", synonyms = setOf("계정아이디")),
        term("사용자구분코드", "USER_SE_CD"),
        term("주문번호", "ORD_NO"),
        term("가맹점번호", "MRHST_NO"),
        term("등록일자", "REG_YMD"),
        term("수정일자", "UPD_YMD"),
        term("가동개시일자", "OPER_BGNG_YMD", desc = "사람이나 기계 등이 움직이기 시작한 날"),
        word("사용", "USE", "Use"),
        word("아이디", "ID", "Identifier"),
        domain("가격N10"),
    )

    private val index = DictionaryIndex(entries)

    // ------------------------------------------------------------------ no match

    /**
     * The old scorer added a per-type constant to every candidate unconditionally, so its `score > 0`
     * filter removed nothing, and a trie miss fell back to scanning the whole dictionary. A single typo
     * therefore returned all 7,200 entries in file order.
     */
    @Test
    fun `a query that matches nothing returns nothing`() {
        assertTrue(index.search(DictionaryIndex.Query("zzzz")).isEmpty())
        assertTrue(index.search(DictionaryIndex.Query("qqqqqq")).isEmpty())
        assertTrue(index.search(DictionaryIndex.Query("존재하지않는용어")).isEmpty())
    }

    // -------------------------------------------------------- ranking vs. limit

    /**
     * Candidates used to be truncated to the caller's limit *before* scoring, so asking for the top result
     * returned an arbitrary entry that happened to be reached first.
     */
    @Test
    fun `a small limit still returns the genuinely best match`() {
        val best = index.search(DictionaryIndex.Query("사용자"), limit = 1)
        assertEquals(1, best.size)
        assertEquals("사용자", best.first().entry.koName)

        val unlimited = index.search(DictionaryIndex.Query("사용자"), limit = 100)
        assertEquals(unlimited.first().entry.koName, best.first().entry.koName)
    }

    @Test
    fun `limit caps the result count without changing the order`() {
        val all = index.search(DictionaryIndex.Query("사용자"), limit = 100)
        val two = index.search(DictionaryIndex.Query("사용자"), limit = 2)
        assertEquals(2, two.size)
        assertEquals(all.take(2).map { it.entry.koName }, two.map { it.entry.koName })
    }

    // ------------------------------------------------------------------ filters

    /**
     * Type filtering was applied after truncation, so a filtered search could report zero results while
     * matches existed.
     */
    @Test
    fun `type filter is applied before scoring, not after truncation`() {
        val words = index.search(DictionaryIndex.Query("사용", type = EntryType.WORD), limit = 5)
        assertTrue(words.isNotEmpty())
        assertTrue(words.all { it.entry.type == EntryType.WORD })

        val terms = index.search(DictionaryIndex.Query("사용", type = EntryType.TERM), limit = 5)
        assertTrue(terms.isNotEmpty())
        assertTrue(terms.all { it.entry.type == EntryType.TERM })
    }

    // ------------------------------------------------------- subtoken recall

    /**
     * The trie stored `USER_NM` as the single blob `usernm` because normalization stripped underscores, so
     * the suffix vocabulary this standard is built from was unreachable. Measured against the real data,
     * `nm` reached 9 of 972 matching entries and `ymd` reached 1 of 1,012.
     */
    @Test
    fun `abbreviation suffixes are searchable`() {
        val nm = index.search(DictionaryIndex.Query("nm"))
        assertTrue("expected USER_NM for query 'nm'", nm.any { it.entry.enAbbr == "USER_NM" })

        val ymd = index.search(DictionaryIndex.Query("ymd")).map { it.entry.enAbbr }
        assertTrue(ymd.contains("REG_YMD"))
        assertTrue(ymd.contains("UPD_YMD"))

        val no = index.search(DictionaryIndex.Query("no")).map { it.entry.enAbbr }
        assertTrue(no.contains("ORD_NO"))
        assertTrue(no.contains("MRHST_NO"))
    }

    @Test
    fun `leading subtoken is searchable`() {
        val hits = index.search(DictionaryIndex.Query("user")).map { it.entry.enAbbr }
        assertTrue(hits.contains("USER"))
        assertTrue(hits.contains("USER_NM"))
        assertTrue(hits.contains("USER_SE_CD"))
    }

    /** `USER_SE_CD` -> initials `usc`, which is how developers habitually abbreviate. */
    @Test
    fun `abbreviation initials are searchable`() {
        val hits = index.search(DictionaryIndex.Query("usc")).map { it.entry.enAbbr }
        assertTrue(hits.contains("USER_SE_CD"))
    }

    // ---------------------------------------------------- korean substring

    /** Korean substring matching, previously impossible: only prefixes were retrievable. */
    @Test
    fun `korean substring matches mid-word`() {
        val hits = index.search(DictionaryIndex.Query("번호")).map { it.entry.koName }
        assertTrue(hits.contains("주문번호"))
        assertTrue(hits.contains("가맹점번호"))
    }

    @Test
    fun `korean substring matches a suffix`() {
        val hits = index.search(DictionaryIndex.Query("일자")).map { it.entry.koName }
        assertTrue(hits.contains("등록일자"))
        assertTrue(hits.contains("수정일자"))
    }

    // ---------------------------------------------------------------- choseong

    /** Initial-consonant search: three consonants for "사용자". */
    @Test
    fun `initial consonants find the matching entries`() {
        val query = Hangul.choseongOf("사용자")
        val hits = index.search(DictionaryIndex.Query(query)).map { it.entry.koName }
        assertTrue(hits.contains("사용자"))
        assertTrue(hits.contains("사용자명"))
        assertTrue(hits.contains("사용자아이디"))
        assertFalse(hits.contains("주문번호"))
    }

    @Test
    fun `a composed syllable is not treated as an initial-consonant query`() {
        // "사" is a full syllable, so it must behave as an ordinary prefix search rather than matching
        // everything that merely begins with the same consonant.
        val hits = index.search(DictionaryIndex.Query("사")).map { it.entry.koName }
        assertTrue(hits.contains("사용자"))
        assertFalse(hits.contains("수정일자"))
    }

    // ----------------------------------------------------------------- ranking

    /** Exact match outranks a prefix match, and coverage keeps short entries ahead of long ones. */
    @Test
    fun `exact match ranks first and length is normalized`() {
        val hits = index.search(DictionaryIndex.Query("사용자")).map { it.entry.koName }
        assertEquals("사용자", hits.first())
        assertTrue(hits.indexOf("사용자명") < hits.indexOf("사용자구분코드"))
    }

    @Test
    fun `synonym matches are found and scored`() {
        val hits = index.search(DictionaryIndex.Query("계정아이디"))
        assertTrue(hits.isNotEmpty())
        assertEquals("사용자아이디", hits.first().entry.koName)
        assertTrue(hits.first().score > 0)
    }

    /**
     * A description-only match no longer produces a result on its own.
     *
     * Descriptions used to be indexed as prefix keys, so `사` matched `가동개시일자` -- whose only connection
     * is that its definition starts with that syllable -- and that noise crowded out real hits.
     */
    @Test
    fun `description alone does not create a match`() {
        val hits = index.search(DictionaryIndex.Query("사")).map { it.entry.koName }
        assertFalse(hits.contains("가동개시일자"))
    }

    /**
     * Typo tolerance now applies to abbreviations, where the old fuzzy branch was dead: it only ever
     * compared against the Korean name, so a Korean-to-Latin comparison could never come within the
     * threshold and the branch never fired for the English queries completion produces.
     *
     * The result must also rank first. Against the real dataset a one-character typo initially landed
     * below `USER_ENG_NM`, which matched only as a scattered subsequence.
     */
    @Test
    fun `a mistyped abbreviation ranks first`() {
        val hits = index.search(DictionaryIndex.Query("user_nn")).map { it.entry.enAbbr }
        assertTrue("expected USER_NM for a one-character typo, got $hits", hits.contains("USER_NM"))
        assertEquals("USER_NM", hits.first())
    }

    /** A near-miss must beat a subsequence match on the same query. */
    @Test
    fun `a near-exact match outranks a subsequence match`() {
        val subsequenceDecoy = term("사용자영문명", "USER_ENG_NM")
        val withDecoy = DictionaryIndex(entries + subsequenceDecoy)
        val hits = withDecoy.search(DictionaryIndex.Query("user_nn")).map { it.entry.enAbbr }
        assertEquals("USER_NM", hits.first())
    }

    // -------------------------------------------------------------- mechanics

    @Test
    fun `an empty query returns everything up to the limit`() {
        assertEquals(entries.size, index.search(DictionaryIndex.Query(""), limit = 100).size)
        assertEquals(3, index.search(DictionaryIndex.Query(""), limit = 3).size)
    }

    @Test
    fun `a non-positive limit returns nothing`() {
        assertTrue(index.search(DictionaryIndex.Query("사용자"), limit = 0).isEmpty())
    }

    @Test
    fun `separators and case are ignored`() {
        val expected = index.search(DictionaryIndex.Query("userid")).map { it.entry.stableKey }
        assertEquals(expected, index.search(DictionaryIndex.Query("USER_ID")).map { it.entry.stableKey })
        assertEquals(expected, index.search(DictionaryIndex.Query("user id")).map { it.entry.stableKey })
    }

    @Test
    fun `entries are addressable by stable key`() {
        val entry = index.findByStableKey("TERM:USER_ID")
        assertEquals("사용자아이디", entry?.koName)
        assertEquals(listOf("사용자아이디"), index.resolveAll(listOf("TERM:USER_ID")).map { it.koName })
    }

    @Test
    fun `cancellation callback is invoked`() {
        var calls = 0
        index.search(DictionaryIndex.Query("사용자"), limit = 10) { calls++ }
        assertTrue("the search should poll for cancellation", calls > 0)
    }

    @Test
    fun `tokenize splits separators and camel humps`() {
        assertEquals(listOf("user", "nm"), DictionaryIndex.tokenize("USER_NM"))
        assertEquals(listOf("user", "account", "nm"), DictionaryIndex.tokenize("userAccountNm"))
        assertEquals(listOf("reference", "amount"), DictionaryIndex.tokenize("Reference Amount"))
        assertTrue(DictionaryIndex.tokenize(null).isEmpty())
    }
}
