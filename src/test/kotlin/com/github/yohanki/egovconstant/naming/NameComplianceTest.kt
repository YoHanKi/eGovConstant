package com.github.yohanki.egovconstant.naming

import com.github.yohanki.egovconstant.data.BundledDictionary
import com.github.yohanki.egovconstant.index.DictionaryIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Compliance against the real bundled dictionary.
 *
 * Deliberately not against a hand-made fixture: the value of this check depends entirely on what the
 * 1,699 standard words actually say, and a fixture would only prove the code agrees with itself.
 */
class NameComplianceTest {

    private val index = DictionaryIndex(BundledDictionary.load())

    @Test
    fun `a name built from standard abbreviations is standard`() {
        val result = NameCompliance.check(index, "userNm")!!
        assertTrue(result.isStandard)
        assertEquals(listOf("user", "nm"), result.tokens)
        assertNull(result.suggestion)
    }

    /**
     * The case the `/convert` endpoint used to get backwards: both halves are English words the
     * dictionary knows, so the old `isKnownWord` check called the name standard. It is not -- the
     * standard word 명 is spelled `NM`.
     */
    @Test
    fun `an English word that has a standard abbreviation is reported and rewritten`() {
        val result = NameCompliance.check(index, "userName")!!
        assertFalse(result.isStandard)
        assertEquals(listOf(NameCompliance.Replacement("name", "nm")), result.replacements)
        assertTrue(result.unknown.isEmpty())
        assertEquals("userNm", result.suggestion?.camel)
        assertEquals("USER_NM", result.suggestion?.constant)
    }

    @Test
    fun `every spelling of the standardized name is offered`() {
        val suggestion = NameCompliance.check(index, "user_email_value")!!.suggestion!!
        assertEquals("userEmlVl", suggestion.camel)
        assertEquals("UserEmlVl", suggestion.pascal)
        assertEquals("user_eml_vl", suggestion.snake)
        assertEquals("USER_EML_VL", suggestion.constant)
    }

    /**
     * A word whose standard abbreviation is the word itself must not be "corrected". 유형 abbreviates
     * to `TYPE`, so `type` is already right, and rewriting it to something else would be a regression
     * dressed up as a fix.
     */
    @Test
    fun `a word that is its own abbreviation is left alone`() {
        assertTrue(NameCompliance.check(index, "userType")!!.isStandard)
    }

    /** Ordinary code is not this dictionary's business: one unknown token and there is no suggestion. */
    @Test
    fun `an unresolvable name yields no suggestion`() {
        val result = NameCompliance.check(index, "httpClientName")!!
        assertTrue(result.unknown.contains("http"))
        assertNull(result.suggestion)
        assertFalse(result.isStandard)
    }

    @Test
    fun `a name that cannot become an identifier is refused outright`() {
        assertNull(NameCompliance.check(index, "사용자명"))
        assertNull(NameCompliance.check(index, ""))
    }

    /**
     * A guard on the mapping itself rather than on the code: a word is only rewritten when the
     * dictionary gives exactly one answer, so no English name may map to two abbreviations.
     */
    @Test
    fun `the word mapping is unambiguous and drops multi-word English names`() {
        // 여부 is `YN`, spelled out as "Yes or No" -- three tokens, so no single word claims `yn`.
        assertNull(index.standardAbbreviationFor("yes"))
        assertEquals("nm", index.standardAbbreviationFor("name"))
        // 연도 is `YR` and its English name really is one word, so this one does map.
        assertEquals("yr", index.standardAbbreviationFor("year"))
        assertEquals("cd", index.standardAbbreviationFor("code"))
        // Abbreviations stay recognizable as such, and English names never became abbreviations.
        assertTrue(index.isStandardAbbreviation("nm"))
        assertFalse(index.isStandardAbbreviation("name"))
    }
}
