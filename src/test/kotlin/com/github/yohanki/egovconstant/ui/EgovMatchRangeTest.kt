package com.github.yohanki.egovconstant.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EgovMatchRangeTest {

    @Test
    fun `matches ignoring case`() {
        assertEquals(0..5, EgovMatchRange.of("userId", "USERID"))
    }

    /**
     * The case the old `indexOf` could not do. The index normalizes separators away, so `user_id`
     * retrieves the entry whose identifier is `userId` -- and the row then has to show why.
     */
    @Test
    fun `matches across separators on either side`() {
        assertEquals(0..5, EgovMatchRange.of("userId", "user_id"))
        assertEquals(0..6, EgovMatchRange.of("USER_ID", "userid"))
        assertEquals(0..6, EgovMatchRange.of("USER_ID", "  user id  "))
    }

    @Test
    fun `reports offsets in the original string, not the folded one`() {
        // The query starts at the "ID" half, which is index 5 once the underscore is counted.
        assertEquals(5..6, EgovMatchRange.of("USER_ID", "id"))
    }

    @Test
    fun `matches Korean`() {
        assertEquals(3..5, EgovMatchRange.of("사용자아이디", "아이디"))
    }

    @Test
    fun `returns null when there is no match`() {
        assertNull(EgovMatchRange.of("userId", "code"))
        assertNull(EgovMatchRange.of("userId", "   "))
        assertNull(EgovMatchRange.of("", "user"))
        // A choseong query is answered by the index, not by string containment; the row stays plain.
        assertNull(EgovMatchRange.of("사용자", "ㅅㅇㅈ"))
    }
}
