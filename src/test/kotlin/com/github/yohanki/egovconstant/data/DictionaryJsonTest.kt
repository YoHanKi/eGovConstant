package com.github.yohanki.egovconstant.data

import com.github.yohanki.egovconstant.json.JsonParseException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryJsonTest {

    @Test
    fun `parses a well-formed document`() {
        val result = DictionaryJson.parse(
            """
            [
              {
                "type": "TERM",
                "koName": "사용자아이디",
                "enAbbr": "USER_ID",
                "description": "사용자를 유일하게 식별하는 값",
                "descriptionEn": "Value that uniquely identifies a user",
                "synonyms": ["계정아이디"]
              },
              { "type": "WORD", "koName": "사용자", "enAbbr": "USER", "enName": "User" }
            ]
            """.trimIndent()
        )

        assertEquals(2, result.entries.size)
        assertTrue(result.rejected.isEmpty())

        val term = result.entries.first()
        assertEquals(EntryType.TERM, term.type)
        assertEquals("USER_ID", term.enAbbr)
        assertEquals("Value that uniquely identifies a user", term.descriptionEn)
        assertEquals(setOf("계정아이디"), term.synonyms)
    }

    /** `-` and blanks are the dataset's "not applicable" placeholders and must not become values. */
    @Test
    fun `placeholder values are treated as absent`() {
        val result = DictionaryJson.parse(
            """
            [{ "type": "TERM", "koName": "사용자", "enAbbr": "-", "enName": "  ",
               "allowedValues": "-", "synonyms": ["-"] }]
            """.trimIndent()
        )
        val entry = result.entries.single()
        assertNull(entry.enAbbr)
        assertNull(entry.enName)
        assertNull(entry.allowedValues)
        assertTrue(entry.synonyms.isEmpty())
    }

    /**
     * The bundled files carry a `stableKey$delegate` artifact from having been produced by serializing
     * Kotlin objects. Unknown fields must be ignored rather than rejected.
     */
    @Test
    fun `unknown fields are ignored`() {
        val result = DictionaryJson.parse(
            """
            [{ "type": "TERM", "koName": "사용자", "enAbbr": "USER",
               "stableKey${'$'}delegate": { "initializer": {}, "_value": {} },
               "somethingElse": 12 }]
            """.trimIndent()
        )
        assertEquals(1, result.entries.size)
        assertEquals("USER", result.entries.single().enAbbr)
    }

    /** One bad record should not discard the rest of the paste. */
    @Test
    fun `bad records are reported individually`() {
        val result = DictionaryJson.parse(
            """
            [
              { "type": "TERM", "koName": "사용자", "enAbbr": "USER" },
              { "type": "TERM", "enAbbr": "NO_KO_NAME" },
              "not an object",
              { "type": "NOPE", "koName": "잘못된유형" }
            ]
            """.trimIndent()
        )

        assertEquals(1, result.entries.size)
        assertEquals(3, result.rejected.size)
        assertEquals(ParseResult.Reason.MISSING_KO_NAME, result.rejected[0].reason)
        assertEquals(1, result.rejected[0].index)
        assertEquals(ParseResult.Reason.NOT_AN_OBJECT, result.rejected[1].reason)
        assertEquals(ParseResult.Reason.UNKNOWN_TYPE, result.rejected[2].reason)
        assertEquals("NOPE", result.rejected[2].detail)
    }

    @Test
    fun `a numeric field is accepted as text`() {
        val result = DictionaryJson.parse(
            """[{ "type": "DOMAIN", "koName": "가격N10", "dataLength": 10.0 }]"""
        )
        // 10.0 reads back as "10", not "10.0": the bundled data stores lengths as whole doubles.
        assertEquals("10", result.entries.single().dataLength)
    }

    /**
     * Distinguishable from a syntax error on purpose: pasting one entry without its brackets is the
     * common mistake, and the import panel has a translated sentence for exactly that case.
     */
    @Test
    fun `a non-array document is rejected as such`() {
        assertThrows(NotAnArrayException::class.java) {
            DictionaryJson.parse("""{ "type": "TERM", "koName": "사용자" }""")
        }
        // Still a JsonParseException, so handlers that only care that parsing failed are unaffected.
        assertThrows(JsonParseException::class.java) { DictionaryJson.parse("\"a string\"") }
    }

    @Test
    fun `malformed json is rejected`() {
        assertThrows(JsonParseException::class.java) { DictionaryJson.parse("[{ \"koName\": }]") }
        assertThrows(JsonParseException::class.java) { DictionaryJson.parse("[") }
        assertThrows(JsonParseException::class.java) { DictionaryJson.parse("") }
    }

    @Test
    fun `legacy source values are normalized away`() {
        val result = DictionaryJson.parse(
            """
            [{ "type": "TERM", "koName": "사용자", "enAbbr": "USER", "source": "XLSX" }]
            """.trimIndent()
        )
        // XLSX is a leftover from an importer removed in 1.4.1 and must never reach the UI.
        assertEquals(EntrySource.BUNDLED, result.entries.single().source)
    }
}
