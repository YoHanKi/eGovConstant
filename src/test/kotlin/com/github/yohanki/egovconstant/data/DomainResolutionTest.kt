package com.github.yohanki.egovconstant.data

import com.github.yohanki.egovconstant.ui.EgovPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The term-to-domain join.
 *
 * The dataset expresses this relationship as a string reference and nothing ever followed it. All 5,395
 * bundled `TERM` rows name a domain; none of them carried `dataType`, `dataLength`, `domainGroup` or
 * `unit`, because those live on the 106 `DOMAIN` rows. Three features read those fields, so all three
 * were reading blanks for every term in the dictionary: the completion popup's type slot, the detail
 * pane's data-type row, and the `domainGroup` search filter.
 */
class DomainResolutionTest {

    private val resolved by lazy { EgovDictionaryStore().effectiveEntries(useCustomOnly = false) }

    private val terms by lazy { resolved.filter { it.type == EntryType.TERM } }

    private fun term(koName: String): StdEntry =
        terms.first { it.koName == koName }

    /** The reference resolves for every term, which is what makes an unconditional join safe. */
    @Test
    fun `every term reports a domain name`() {
        assertEquals(TERM_COUNT, terms.size)
        assertTrue(terms.all { !it.domainName.isNullOrBlank() })
    }

    /**
     * The regression this exists to prevent.
     *
     * Before the join this count was zero, while the README and the changelog both advertised the type
     * being shown next to a suggestion.
     */
    @Test
    fun `every term inherits its domain's data type`() {
        val withType = terms.count { !it.dataType.isNullOrBlank() }
        assertEquals("every term should resolve to a domain", TERM_COUNT, withType)
    }

    @Test
    fun `terms inherit the grouping the search filter uses`() {
        assertTrue(terms.all { !it.domainGroup.isNullOrBlank() })
        assertTrue(terms.all { !it.domainCategory.isNullOrBlank() })
    }

    /** A named case, checked end to end through the string the popup actually shows. */
    @Test
    fun `a known term resolves to a usable type string`() {
        val userName = term("사용자명")
        assertEquals("명V100", userName.domainName)
        assertEquals("VARCHAR", userName.dataType)
        assertEquals("100", userName.dataLength)
        assertEquals("VARCHAR(100)", EgovPresentation.dataType(userName))
    }

    /**
     * Lengths used to arrive as `10.0`, a float artifact of the spreadsheet the dataset came from, so a
     * join would have produced `NUMERIC(10.0)` -- worse than showing nothing.
     */
    @Test
    fun `numeric lengths are integers`() {
        val numeric = terms.filter { it.dataType == "NUMERIC" }
        assertTrue("expected many NUMERIC terms, got ${numeric.size}", numeric.size > 100)
        assertTrue(numeric.none { it.dataLength.orEmpty().contains('.') })
        assertTrue(EgovPresentation.dataType(numeric.first())!!.none { it == '.' })
    }

    /** A scale, where present, belongs in the rendered type -- `NUMERIC(15,2)`, not `NUMERIC(15)`. */
    @Test
    fun `a scale is carried into the type string`() {
        val scaled = terms.firstOrNull { !it.dataScale.isNullOrBlank() && it.dataScale != "0" }
        assertNotNull("expected at least one term with a scale", scaled)
        val rendered = EgovPresentation.dataType(scaled!!)!!
        assertTrue("expected a scale in $rendered", rendered.contains(','))
    }

    /** Domains are the source of the metadata, so nothing should be copied onto them. */
    @Test
    fun `domain rows are left alone`() {
        val domains = resolved.filter { it.type == EntryType.DOMAIN }
        assertEquals(DOMAIN_COUNT, domains.size)
        assertTrue(domains.all { it.domainName == it.koName })
        assertTrue(domains.all { it.identifierBase() == null })
    }

    /** Words reference no domain, so the join must leave them untouched rather than guess. */
    @Test
    fun `word rows gain nothing`() {
        val words = resolved.filter { it.type == EntryType.WORD }
        assertEquals(WORD_COUNT, words.size)
        assertTrue(words.all { it.dataType == null })
    }

    /**
     * An imported entry that states its own type keeps it.
     *
     * The join fills blanks; it does not overrule a user who has said what they mean.
     */
    @Test
    fun `an imported type wins over the domain's`() {
        val store = EgovDictionaryStore()
        store.import(
            listOf(
                StdEntry(
                    type = EntryType.TERM,
                    koName = "사내사용자명",
                    enAbbr = "CMPNY_USER_NM",
                    enName = null,
                    description = null,
                    domainName = "명V100",
                    dataType = "TEXT",
                )
            ),
            rejected = 0,
            now = 1_000,
        )

        val imported = store.effectiveEntries(useCustomOnly = false)
            .first { it.enAbbr == "CMPNY_USER_NM" }

        assertEquals("TEXT", imported.dataType)
        // The blank field is still filled from the domain it named.
        assertEquals("100", imported.dataLength)
    }

    /** A reference to a domain that does not exist is left as-is rather than dropped or invented. */
    @Test
    fun `an unresolvable reference is harmless`() {
        val store = EgovDictionaryStore()
        store.import(
            listOf(
                StdEntry(
                    type = EntryType.TERM,
                    koName = "임의항목",
                    enAbbr = "ARBITRARY_ITEM",
                    enName = null,
                    description = null,
                    domainName = "존재하지않는도메인X9",
                )
            ),
            rejected = 0,
            now = 1_000,
        )

        val orphan = store.effectiveEntries(useCustomOnly = false)
            .first { it.enAbbr == "ARBITRARY_ITEM" }

        assertEquals("존재하지않는도메인X9", orphan.domainName)
        assertNull(orphan.dataType)
        assertNull(EgovPresentation.dataType(orphan))
    }

    /** Custom-only mode has no bundled domains to join against, and must not fail on that. */
    @Test
    fun `custom only mode resolves against whatever domains it has`() {
        val store = EgovDictionaryStore()
        store.import(
            listOf(
                StdEntry(
                    type = EntryType.DOMAIN,
                    koName = "사내금액N12",
                    enAbbr = null,
                    enName = null,
                    description = null,
                    domainName = "사내금액N12",
                    dataType = "NUMERIC",
                    dataLength = "12",
                    unit = "원",
                ),
                StdEntry(
                    type = EntryType.TERM,
                    koName = "사내정산금액",
                    enAbbr = "CMPNY_STLM_AMT",
                    enName = null,
                    description = null,
                    domainName = "사내금액N12",
                ),
            ),
            rejected = 0,
            now = 1_000,
        )

        val custom = store.effectiveEntries(useCustomOnly = true)
        val amount = custom.first { it.enAbbr == "CMPNY_STLM_AMT" }

        assertEquals("NUMERIC", amount.dataType)
        assertEquals("12", amount.dataLength)
        assertEquals("원", amount.unit)
        assertEquals("NUMERIC(12)", EgovPresentation.dataType(amount))
        assertFalse(custom.any { it.source == EntrySource.BUNDLED })
    }

    private companion object {
        private const val TERM_COUNT = 5392
        private const val WORD_COUNT = 1699
        private const val DOMAIN_COUNT = 106
    }
}
