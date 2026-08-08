package com.github.yohanki.egovconstant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Import, merge and 1.x compatibility.
 *
 * None of this was covered before, which is why 152 bundled entries could disappear unnoticed.
 */
class EgovDictionaryStoreTest {

    private fun store() = EgovDictionaryStore()

    private fun parse(json: String): ParseResult = DictionaryJson.parse(json)

    private fun term(ko: String, abbr: String, desc: String? = null, synonyms: Set<String> = emptySet()) =
        StdEntry(
            type = EntryType.TERM,
            koName = ko,
            enAbbr = abbr,
            enName = null,
            description = desc,
            synonyms = synonyms,
        )

    // --------------------------------------------------------------- import

    @Test
    fun `a new entry is added`() {
        val store = store()
        val summary = store.import(listOf(term("사내표준코드", "CMPNY_STD_CD")), rejected = 0, now = 1000)

        assertEquals(1, summary.added)
        assertEquals(0, summary.merged)
        assertEquals(1, store.userCount())

        val stored = store.effectiveEntries(useCustomOnly = true).single()
        assertEquals("CMPNY_STD_CD", stored.enAbbr)
        assertEquals(EntrySource.USER, stored.source)
        assertEquals(1000L, stored.importedAt)
    }

    /** Importing the same thing twice must not keep re-counting it as a change. */
    @Test
    fun `re-importing an identical entry reports no change`() {
        val store = store()
        val entry = term("사내표준코드", "CMPNY_STD_CD", desc = "설명")
        store.import(listOf(entry), rejected = 0, now = 1000)

        val second = store.import(listOf(entry), rejected = 0, now = 2000)
        assertEquals(0, second.added)
        assertEquals(0, second.merged)
        assertEquals(1, second.unchanged)
        assertEquals(1, store.userCount())
    }

    /** A populated value is never silently replaced; a blank one is filled and collections union. */
    @Test
    fun `merging fills gaps without overwriting`() {
        val store = store()
        store.import(
            listOf(term("사내표준코드", "CMPNY_STD_CD", desc = "원래 설명", synonyms = setOf("사내코드"))),
            rejected = 0,
            now = 1000,
        )
        val summary = store.import(
            listOf(
                term("사내표준코드", "CMPNY_STD_CD", desc = "다른 설명", synonyms = setOf("회사표준코드"))
                    .copy(enName = "Company Standard Code"),
            ),
            rejected = 0,
            now = 2000,
        )

        assertEquals(1, summary.merged)
        val merged = store.effectiveEntries(useCustomOnly = true).single()
        assertEquals("원래 설명", merged.description)
        assertEquals("Company Standard Code", merged.enName)
        assertEquals(setOf("사내코드", "회사표준코드"), merged.synonyms)
    }

    /** Overriding a bundled entry keeps it a single entry rather than producing a duplicate. */
    @Test
    fun `importing over a bundled entry augments it`() {
        val store = store()
        val before = store.effectiveEntries(useCustomOnly = false).size

        val summary = store.import(
            listOf(term("사용자명", "USER_NM").copy(synonyms = setOf("이용자명"))),
            rejected = 0,
            now = 1000,
        )
        assertEquals(1, summary.merged)

        val effective = store.effectiveEntries(useCustomOnly = false)
        assertEquals("import must not add a row for an entry that already exists", before, effective.size)

        val entry = effective.single { it.stableKey == "TERM:USER_NM" }
        assertTrue("synonym should be merged in", entry.synonyms.contains("이용자명"))
    }

    @Test
    fun `custom-only view hides bundled entries`() {
        val store = store()
        store.import(listOf(term("사내표준코드", "CMPNY_STD_CD")), rejected = 0, now = 1000)

        assertEquals(1, store.effectiveEntries(useCustomOnly = true).size)
        assertTrue(store.effectiveEntries(useCustomOnly = false).size > 7000)
    }

    @Test
    fun `reset removes imported entries only`() {
        val store = store()
        store.import(listOf(term("사내표준코드", "CMPNY_STD_CD")), rejected = 0, now = 1000)
        store.reset()

        assertEquals(0, store.userCount())
        assertNull(store.lastImport())
        assertTrue(store.effectiveEntries(useCustomOnly = false).size > 7000)
    }

    @Test
    fun `rejected records are carried into the summary`() {
        val store = store()
        val parsed = parse(
            """
            [
              { "type": "TERM", "koName": "사내표준코드", "enAbbr": "CMPNY_STD_CD" },
              { "type": "TERM", "enAbbr": "NO_KO_NAME" }
            ]
            """.trimIndent()
        )
        val summary = store.import(parsed.entries, parsed.rejected.size, now = 1000)

        assertEquals(1, summary.added)
        assertEquals(1, summary.rejected)
        assertEquals(2, summary.total)
        assertNotNull(store.lastImport())
    }

    // ------------------------------------------------------ 1.x compatibility

    /**
     * State written by 1.x must still deserialize.
     *
     * The persisted shape is unchanged apart from an added field, but the vocabulary moved: `source` used
     * to be `DEFAULT`, `XLSX` or `USER`, and `XLSX` was on every record because the bundled data came from
     * a spreadsheet importer removed in 1.4.1. All of them have to keep loading.
     */
    @Test
    fun `legacy persisted entries still load`() {
        for (legacySource in listOf("DEFAULT", "XLSX", "USER", "unknown", "")) {
            val state = StdEntryState().apply {
                type = "TERM"
                koName = "사용자아이디"
                enAbbr = "USER_ID"
                description = "사용자를 유일하게 식별하는 값"
                source = legacySource
                synonyms = mutableListOf("계정아이디", "-")
            }
            val entry = state.toEntry()

            assertEquals("사용자아이디", entry.koName)
            assertEquals("USER_ID", entry.enAbbr)
            assertEquals("TERM:USER_ID", entry.stableKey)
            // Only USER survives as user-authored; everything else means "not written by this user".
            val expected = if (legacySource == "USER") EntrySource.USER else EntrySource.BUNDLED
            assertEquals("source '$legacySource'", expected, entry.source)
            // The 1.x placeholder must not survive into the new model.
            assertEquals(setOf("계정아이디"), entry.synonyms)
        }
    }

    /** A field 1.x never wrote must default rather than fail. */
    @Test
    fun `legacy state without the english description loads`() {
        val entry = StdEntryState().apply {
            type = "WORD"
            koName = "사용자"
            enAbbr = "USER"
        }.toEntry()

        assertNull(entry.descriptionEn)
        assertEquals(1, entry.version)
        assertNull(entry.importedAt)
    }

    /** An unrecognized type falls back instead of throwing, so one bad record cannot block startup. */
    @Test
    fun `legacy state with an unknown type falls back`() {
        val entry = StdEntryState().apply {
            type = "SOMETHING_ELSE"
            koName = "사용자"
        }.toEntry()
        assertEquals(EntryType.TERM, entry.type)
    }

    /**
     * The migration path: entries carried from a 1.x project store become user entries at the IDE level.
     */
    @Test
    fun `migrated project entries are adopted as user entries`() {
        val legacy = listOf(
            StdEntryState().apply {
                type = "TERM"
                koName = "사내표준코드"
                enAbbr = "CMPNY_STD_CD"
                source = "XLSX"
            }.toEntry(),
            StdEntryState().apply {
                type = "WORD"
                koName = "사내"
                enAbbr = "CMPNY"
                source = "USER"
            }.toEntry(),
        )

        val store = store()
        store.adoptMigrated(legacy, now = 5000)

        assertEquals(2, store.userCount())
        val adopted = store.effectiveEntries(useCustomOnly = true)
        assertTrue("everything migrated is the user's own", adopted.all { it.source == EntrySource.USER })
        assertEquals(setOf("TERM:CMPNY_STD_CD", "WORD:CMPNY"), adopted.map { it.stableKey }.toSet())
    }

    @Test
    fun `migrating nothing does nothing`() {
        val store = store()
        store.adoptMigrated(emptyList(), now = 5000)
        assertEquals(0, store.userCount())
        assertNull(store.lastImport())
    }

    /** Re-running the migration must not duplicate what it already carried over. */
    @Test
    fun `migration is idempotent`() {
        val entries = listOf(term("사내표준코드", "CMPNY_STD_CD"))
        val store = store()
        store.adoptMigrated(entries, now = 5000)
        store.adoptMigrated(entries, now = 6000)
        assertEquals(1, store.userCount())
    }
}
