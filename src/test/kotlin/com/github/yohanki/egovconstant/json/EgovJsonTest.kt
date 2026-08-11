package com.github.yohanki.egovconstant.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The reader's own edge cases; entry-level behaviour is covered by `DictionaryJsonTest`. */
class EgovJsonTest {

    @Test
    fun `reads the escapes JSON defines`() {
        val value = JsonReader.parse("""["a\tb", "가", "\\", "\"", "A"]""")
        val items = (value as JsonValue.Arr).items.map { (it as JsonValue.Str).value }
        assertEquals(listOf("a\tb", Char(0xAC00).toString(), "\\", "\"", "A"), items)
    }

    /**
     * A signed hex string is not four hex digits.
     *
     * `toIntOrNull(16)`, which this used to rely on, accepts a leading sign, so `\u+041` produced `A`
     * from a document that never said `A`. Silently inventing a character in an imported dictionary is
     * worse than refusing the file.
     */
    @Test
    fun `rejects a malformed unicode escape instead of guessing`() {
        assertThrows(JsonParseException::class.java) { JsonReader.parse("""["\u+041"]""") }
        assertThrows(JsonParseException::class.java) { JsonReader.parse("""["\u-041"]""") }
        assertThrows(JsonParseException::class.java) { JsonReader.parse("""["\u12g4"]""") }
        assertThrows(JsonParseException::class.java) { JsonReader.parse("""["\u12"]""") }
    }

    /** Pasted and downloaded JSON routinely carries a byte-order mark. */
    @Test
    fun `skips a byte order mark`() {
        val text = Char(0xFEFF) + """[{"koName": "사용자"}]"""
        assertEquals(1, (JsonReader.parse(text) as JsonValue.Arr).items.size)
    }

    @Test
    fun `reports the offset of the failure`() {
        val failure = assertThrows(JsonParseException::class.java) { JsonReader.parse("[1, 2, x]") }
        assertEquals(7, failure.offset)
    }
}
