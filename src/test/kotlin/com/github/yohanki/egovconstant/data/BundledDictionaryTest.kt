package com.github.yohanki.egovconstant.data

import com.github.yohanki.egovconstant.index.DictionaryIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the bundled dataset itself.
 *
 * These are the numbers the whole refactor was measured against, so they are asserted rather than
 * remembered. Nothing covered `getEffectiveEntries` before, which is exactly why 152 entries could go
 * missing without anyone noticing.
 */
class BundledDictionaryTest {

    private val entries by lazy { BundledDictionary.load() }

    @Test
    fun `all bundled entries load`() {
        assertEquals(TOTAL_ENTRIES, entries.size)
        assertEquals(TERM_COUNT, entries.count { it.type == EntryType.TERM })
        assertEquals(WORD_COUNT, entries.count { it.type == EntryType.WORD })
        assertEquals(DOMAIN_COUNT, entries.count { it.type == EntryType.DOMAIN })
    }

    /**
     * With the type-qualified key, only three records still collide -- `납세자명`, `사업자명` and `상호`, each
     * present twice with different domain lengths. Under the old key 152 entries were lost.
     */
    @Test
    fun `stable keys are almost entirely unique`() {
        val unique = entries.map { it.stableKey }.distinct().size
        assertEquals(UNIQUE_STABLE_KEYS, unique)
        assertEquals(3, entries.size - unique)
    }

    @Test
    fun `no entry carries a placeholder value`() {
        assertTrue(entries.none { it.enAbbr == "-" || it.enName == "-" || it.allowedValues == "-" })
        assertTrue(entries.none { entry -> entry.synonyms.any { it == "-" } })
    }

    /** Every record came from the bundle, so none of them may claim to be user-authored. */
    @Test
    fun `every bundled entry is marked as bundled`() {
        assertTrue(entries.all { it.source == EntrySource.BUNDLED })
    }

    /** Terms always have an abbreviation; domains never do. Both facts are relied on elsewhere. */
    @Test
    fun `field availability matches what the code assumes`() {
        assertTrue(entries.filter { it.type == EntryType.TERM }.all { !it.enAbbr.isNullOrBlank() })
        assertTrue(entries.filter { it.type == EntryType.DOMAIN }.all { it.enAbbr == null })
        assertTrue(entries.filter { it.type == EntryType.DOMAIN }.all { it.identifierBase() == null })
    }

    /**
     * A search against the real dataset, not a handful of synthetic rows.
     *
     * `nm` is the case that exposed the old index most clearly: it reached 9 of the 972 entries that
     * contain it.
     */
    @Test
    fun `searching the real dataset finds suffix matches`() {
        val index = DictionaryIndex(entries)
        val nm = index.search(DictionaryIndex.Query("nm"), limit = 1000)
        assertTrue("expected many matches for 'nm', got ${nm.size}", nm.size > 100)

        val ymd = index.search(DictionaryIndex.Query("ymd"), limit = 1000)
        assertTrue("expected many matches for 'ymd', got ${ymd.size}", ymd.size > 100)
    }

    @Test
    fun `a nonsense query against the real dataset returns nothing`() {
        val index = DictionaryIndex(entries)
        assertTrue(index.search(DictionaryIndex.Query("zzzzzzzz"), limit = 1000).isEmpty())
    }

    private companion object {
        private const val TOTAL_ENTRIES = 7200
        private const val TERM_COUNT = 5395
        private const val WORD_COUNT = 1699
        private const val DOMAIN_COUNT = 106
        private const val UNIQUE_STABLE_KEYS = 7197
    }
}
