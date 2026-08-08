package com.github.yohanki.egovconstant.data

import com.github.yohanki.egovconstant.index.DictionaryIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Export, re-import, and what happens when an import collides with what is already there. */
class ImportExportTest {

    private fun term(
        ko: String,
        abbr: String,
        desc: String? = null,
        synonyms: Set<String> = emptySet(),
    ) = StdEntry(
        type = EntryType.TERM,
        koName = ko,
        enAbbr = abbr,
        enName = null,
        description = desc,
        synonyms = synonyms,
    )

    // ------------------------------------------------------------ conflicts

    @Test
    fun `conflicts are counted against both imported and bundled entries`() {
        val store = EgovDictionaryStore()
        store.import(listOf(term("사내표준코드", "CMPNY_STD_CD")), rejected = 0, now = 1)

        val incoming = listOf(
            term("사내표준코드", "CMPNY_STD_CD"), // already imported
            term("사용자명", "USER_NM"), // already bundled
            term("완전히새로운용어", "BRAND_NEW"), // new
        )
        assertEquals(2, store.conflictCount(incoming))
        assertEquals(0, store.conflictCount(emptyList()))
    }

    // ------------------------------------------------------------- policies

    private fun storeWithExisting(): EgovDictionaryStore {
        val store = EgovDictionaryStore()
        store.import(
            listOf(term("사내표준코드", "CMPNY_STD_CD", desc = "기존 설명", synonyms = setOf("기존동의어"))),
            rejected = 0,
            now = 1,
        )
        return store
    }

    private val incoming = listOf(
        term("사내표준코드", "CMPNY_STD_CD", desc = "새 설명", synonyms = setOf("새동의어")),
        term("완전히새로운용어", "BRAND_NEW"),
    )

    @Test
    fun `merge keeps existing values and still adds new entries`() {
        val store = storeWithExisting()
        val summary = store.import(incoming, rejected = 0, now = 2, policy = ImportPolicy.MERGE)

        assertEquals(1, summary.added)
        assertEquals(1, summary.merged)
        assertEquals(0, summary.skipped)

        val entry = store.effectiveEntries(useCustomOnly = true).single { it.enAbbr == "CMPNY_STD_CD" }
        assertEquals("기존 설명", entry.description)
        assertEquals(setOf("기존동의어", "새동의어"), entry.synonyms)
    }

    /** For a dictionary a team agreed on, the imported values are the point. */
    @Test
    fun `overwrite lets the imported values win`() {
        val store = storeWithExisting()
        val summary = store.import(incoming, rejected = 0, now = 2, policy = ImportPolicy.OVERWRITE)

        assertEquals(1, summary.added)
        assertEquals(1, summary.merged)

        val entry = store.effectiveEntries(useCustomOnly = true).single { it.enAbbr == "CMPNY_STD_CD" }
        assertEquals("새 설명", entry.description)
        // Collections still union: overwriting a field is a choice, discarding synonyms is just loss.
        assertEquals(setOf("기존동의어", "새동의어"), entry.synonyms)
    }

    @Test
    fun `skip leaves existing entries alone`() {
        val store = storeWithExisting()
        val summary = store.import(incoming, rejected = 0, now = 2, policy = ImportPolicy.SKIP)

        assertEquals(1, summary.added)
        assertEquals(0, summary.merged)
        assertEquals(1, summary.skipped)

        val entry = store.effectiveEntries(useCustomOnly = true).single { it.enAbbr == "CMPNY_STD_CD" }
        assertEquals("기존 설명", entry.description)
        assertEquals(setOf("기존동의어"), entry.synonyms)
    }

    // --------------------------------------------------------------- export

    @Test
    fun `exported entries import back unchanged`() {
        val original = listOf(
            StdEntry(
                type = EntryType.TERM,
                koName = "사내표준코드",
                enAbbr = "CMPNY_STD_CD",
                enName = "Company Standard Code",
                description = "회사 내부 표준 코드",
                descriptionEn = "Internal standard code",
                domainName = "코드V10",
                dataType = "VARCHAR",
                dataLength = "10",
                unit = null,
                synonyms = setOf("사내코드", "회사코드"),
                forbiddenWords = setOf("사내표준"),
            ),
            StdEntry(
                type = EntryType.WORD,
                koName = "사내",
                enAbbr = "CMPNY",
                enName = "Company",
                description = null,
            ),
        )

        val json = DictionaryJsonWriter.write(original)
        val reparsed = DictionaryJson.parse(json)

        assertTrue(reparsed.rejected.isEmpty())
        assertEquals(original.size, reparsed.entries.size)

        original.zip(reparsed.entries).forEach { (before, after) ->
            assertEquals(before.type, after.type)
            assertEquals(before.koName, after.koName)
            assertEquals(before.enAbbr, after.enAbbr)
            assertEquals(before.enName, after.enName)
            assertEquals(before.description, after.description)
            assertEquals(before.descriptionEn, after.descriptionEn)
            assertEquals(before.domainName, after.domainName)
            assertEquals(before.dataType, after.dataType)
            assertEquals(before.dataLength, after.dataLength)
            assertEquals(before.synonyms, after.synonyms)
            assertEquals(before.forbiddenWords, after.forbiddenWords)
        }
    }

    /** Export describes the data, not this installation. */
    @Test
    fun `export omits installation metadata`() {
        val json = DictionaryJsonWriter.write(
            listOf(term("사내표준코드", "CMPNY_STD_CD").copy(source = EntrySource.USER, importedAt = 12345))
        )
        assertFalse(json.contains("importedAt"))
        assertFalse(json.contains("\"source\""))
    }

    @Test
    fun `export escapes characters that would break the document`() {
        val json = DictionaryJsonWriter.write(
            listOf(term("따옴표\"포함", "QUOTE").copy(description = "줄바꿈\n포함 그리고 역슬래시 \\"))
        )
        val reparsed = DictionaryJson.parse(json).entries.single()
        assertEquals("따옴표\"포함", reparsed.koName)
        assertEquals("줄바꿈\n포함 그리고 역슬래시 \\", reparsed.description)
    }

    @Test
    fun `exporting nothing produces a valid empty document`() {
        val json = DictionaryJsonWriter.write(emptyList())
        assertTrue(DictionaryJson.parse(json).entries.isEmpty())
    }

    @Test
    fun `a full round trip through the store preserves the user dictionary`() {
        val source = EgovDictionaryStore()
        source.import(
            listOf(
                term("사내표준코드", "CMPNY_STD_CD", desc = "설명", synonyms = setOf("사내코드")),
                term("완전히새로운용어", "BRAND_NEW"),
            ),
            rejected = 0,
            now = 1,
        )

        val json = DictionaryJsonWriter.write(source.userEntries())

        val target = EgovDictionaryStore()
        val parsed = DictionaryJson.parse(json)
        val summary = target.import(parsed.entries, parsed.rejected.size, now = 2)

        assertEquals(2, summary.added)
        assertEquals(
            source.userEntries().map { it.stableKey }.toSet(),
            target.userEntries().map { it.stableKey }.toSet(),
        )
    }

    // --------------------------------------------------- spell-check support

    /**
     * Words the spell checker should stop underlining.
     *
     * The IDE splits `userNm` into `user` and `nm` before checking, so the subtokens are what has to be
     * recognized -- not the assembled identifier.
     */
    @Test
    fun `abbreviation subtokens count as correctly spelled`() {
        val index = DictionaryIndex(BundledDictionary.load())

        assertTrue(index.isKnownWord("nm"))
        assertTrue(index.isKnownWord("ymd"))
        assertTrue(index.isKnownWord("user"))
        assertTrue(index.isKnownWord("USER"))
        assertTrue(index.isKnownWord("Nm"))

        assertFalse(index.isKnownWord("zzzzzz"))
        assertFalse(index.isKnownWord(""))
        // Single letters would suppress real typos across the whole project for no benefit.
        assertFalse(index.isKnownWord("a"))
    }
}
