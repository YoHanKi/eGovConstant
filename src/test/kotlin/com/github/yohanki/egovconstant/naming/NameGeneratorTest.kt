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
     * Mixed input yields the Latin part, which is what a user-imported abbreviation like `명_NM` wants.
     *
     * That also means a domain name such as `가격N10` produces `n10`, since `N10` is Latin as far as this
     * function can tell. Deciding that a `DOMAIN` entry has nothing worth naming is
     * [com.github.yohanki.egovconstant.data.StdEntry.identifierBase]'s job, not this one's: it refuses
     * because the entry has no abbreviation and no English name at all, never consulting the Korean name.
     */
    @Test
    fun `mixed korean and latin keeps only the latin part`() {
        assertEquals("nm", variants("명_NM").camel)
        assertEquals("n10", variants("가격N10").camel)
    }
}
