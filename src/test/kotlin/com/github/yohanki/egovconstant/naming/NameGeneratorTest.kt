package com.github.yohanki.egovconstant.naming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Golden cases for identifier generation.
 *
 * There was no test for this class at all, despite it producing the exact string that gets written into
 * the user's source file.
 */
class NameGeneratorTest {

    private fun variants(base: String) = NameGenerator.from(base)!!

    @Test
    fun `splits on underscores`() {
        val v = variants("USER_ID")
        assertEquals("userId", v.camel)
        assertEquals("UserId", v.pascal)
        assertEquals("user_id", v.snake)
        assertEquals("USER_ID", v.constant)
    }

    /**
     * The `suffixes` set used to leave snake case mixed: `USER_ID_YN` produced `user_id_YN`, because the
     * set was consulted only by the snake path and never by the camel path. 1,230 abbreviations in the
     * bundled data hit this. All four spellings are now internally consistent.
     */
    @Test
    fun `suffix tokens are cased like any other word`() {
        val v = variants("USER_ID_YN")
        assertEquals("userIdYn", v.camel)
        assertEquals("UserIdYn", v.pascal)
        assertEquals("user_id_yn", v.snake)
        assertEquals("USER_ID_YN", v.constant)
    }

    @Test
    fun `date-time suffix is not left upper-cased in snake`() {
        assertEquals("reg_dttm", variants("REG_DTTM").snake)
        assertEquals("regDttm", variants("REG_DTTM").camel)
    }

    /**
     * Acronyms are treated as ordinary words. The old `acronyms` set intended to preserve them but could
     * not: the shared capitalize helper lower-cased everything after the first character, so both
     * branches returned the same thing. Treating them as words is also the convention this vocabulary is
     * written to -- `apiNm`, not `APINm`.
     */
    @Test
    fun `acronyms are treated as words`() {
        assertEquals("api", variants("API").camel)
        assertEquals("Api", variants("API").pascal)
        assertEquals("xmlHttpId", variants("XML_HTTP_ID").camel)
        assertEquals("json_data_cd", variants("JSON_DATA_CD").snake)
    }

    /**
     * `tokenize` claimed to split on non-alphanumeric boundaries but only split on underscores, so a
     * `WORD` entry's English name became an identifier containing spaces -- not compilable.
     */
    @Test
    fun `splits on spaces and punctuation`() {
        assertEquals(
            "referenceAmountForOneServing",
            variants("Reference Amount For One Serving").camel,
        )
        assertEquals("userName", variants("user.name").camel)
        assertEquals("userName", variants("user-name").camel)
    }

    @Test
    fun `splits on camel-case boundaries in mixed input`() {
        assertEquals("userAccountName", variants("userAccountName").camel)
        assertEquals("USER_ACCOUNT_NAME", variants("userAccountName").constant)
    }

    /** A digit run stays attached, but an identifier may not begin with one. */
    @Test
    fun `digits are kept but never lead`() {
        assertEquals("codeV100", variants("CODE_V100").camel)
        assertEquals("n10Code", variants("10_CODE").camel)
    }

    /**
     * Nothing to build from means no identifier, rather than a Korean one.
     *
     * Callers used to fall back to the entry's Korean name, which generated identifiers such as `가격n10`
     * and wrote them into Java and Kotlin source.
     */
    @Test
    fun `refuses input with no latin letters`() {
        assertNull(NameGenerator.from("사용자"))
        assertNull(NameGenerator.from("가격"))
        assertNull(NameGenerator.from(""))
        assertNull(NameGenerator.from(null))
        assertNull(NameGenerator.from("123"))
        assertNull(NameGenerator.from("-"))
    }

    /**
     * Mixed Korean and Latin is refused rather than reduced to its Latin part.
     *
     * This previously kept the Latin and dropped the rest, on the reasoning that a user-imported
     * abbreviation like `명_NM` wants `nm`. The same rule turned the domain name `가격N10` into the
     * identifier `n10`, `API명` into `api` and `CPU사용률` into `cpu` -- names that look deliberate and
     * mean something else.
     *
     * The tool window never showed those, because it asks
     * [com.github.yohanki.egovconstant.data.StdEntry.identifierBase] first and a `DOMAIN` row has no
     * abbreviation to offer. `GET /convert` calls this function directly, so the MCP server was handing
     * `n10` to agents as the standard spelling of 가격N10.
     *
     * Dropping a letter is not the same as splitting on a separator: a space or an underscore says
     * "boundary", a letter says "meaning". Refusing surfaces the bad input -- an imported entry with
     * Hangul in its `enAbbr` shows as having no identifier, which is true -- instead of hiding it inside
     * a plausible-looking name.
     */
    @Test
    fun `mixed korean and latin is refused`() {
        assertNull(NameGenerator.from("명_NM"))
        assertNull(NameGenerator.from("가격N10"))
        assertNull(NameGenerator.from("API명"))
    }

    /** Separators still split; only letters that would be discarded are grounds for refusal. */
    @Test
    fun `latin with separators is unaffected`() {
        assertEquals("referenceAmount", variants("Reference Amount").camel)
        assertEquals("userId", variants("user-id").camel)
        assertEquals("v100", variants("V100").camel)
    }
}
