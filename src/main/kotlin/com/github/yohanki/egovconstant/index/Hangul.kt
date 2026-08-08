package com.github.yohanki.egovconstant.index

/**
 * Hangul syllable handling for initial-consonant ("choseong") search.
 *
 * Typing only the leading consonants of a Korean phrase is the dominant search habit among Korean
 * users -- for "사용자" one types the three consonants for s/y/j. The dictionary had no support for
 * it, and because a miss fell through to a full scan that returned every entry, the failure was
 * worse than simply finding nothing.
 *
 * Code points are spelled numerically so this file stays pure ASCII and cannot be corrupted by
 * whatever charset a build happens to run under.
 */
object Hangul {

    /** Precomposed syllables, U+AC00 ... U+D7A3. */
    private const val SYLLABLE_FIRST = 0xAC00
    private const val SYLLABLE_LAST = 0xD7A3

    /** Each choseong covers 21 medials x 28 finals. */
    private const val CHOSEONG_SPAN = 588

    /** Compatibility-jamo block, U+3131 ... U+318E: what a Korean keyboard emits directly. */
    private const val COMPAT_JAMO_FIRST = 0x3131
    private const val COMPAT_JAMO_LAST = 0x318E

    /**
     * The 19 choseong as compatibility jamo, in syllable-index order.
     *
     * The compatibility block also holds clusters that never appear as a choseong (U+3133, U+3135,
     * ...), so this cannot be a contiguous range.
     */
    private val CHOSEONG_CODES = intArrayOf(
        0x3131, // g
        0x3132, // gg
        0x3134, // n
        0x3137, // d
        0x3138, // dd
        0x3139, // r
        0x3141, // m
        0x3142, // b
        0x3143, // bb
        0x3145, // s
        0x3146, // ss
        0x3147, // ng
        0x3148, // j
        0x3149, // jj
        0x314A, // ch
        0x314B, // k
        0x314C, // t
        0x314D, // p
        0x314E, // h
    )

    private val CHOSEONG_SET = CHOSEONG_CODES.toHashSet()

    fun isSyllable(c: Char): Boolean = c.code in SYLLABLE_FIRST..SYLLABLE_LAST

    fun isCompatJamo(c: Char): Boolean = c.code in COMPAT_JAMO_FIRST..COMPAT_JAMO_LAST

    /** True when [c] is a consonant that can legally begin a syllable. */
    fun isChoseongJamo(c: Char): Boolean = c.code in CHOSEONG_SET

    fun isHangul(c: Char): Boolean = isSyllable(c) || isCompatJamo(c)

    /**
     * The leading consonant of [c] as a compatibility jamo.
     *
     * Returns [c] unchanged when it is already a bare jamo or is not Hangul at all, so mixed Latin
     * and Korean input can be folded in a single pass.
     */
    fun choseongOf(c: Char): Char = when {
        isSyllable(c) -> CHOSEONG_CODES[(c.code - SYLLABLE_FIRST) / CHOSEONG_SPAN].toChar()
        else -> c
    }

    /** Folds every Hangul syllable in [text] to its leading consonant. */
    fun choseongOf(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        for (c in text) sb.append(choseongOf(c))
        return sb.toString()
    }

    /**
     * True when [text] should be treated as a choseong query.
     *
     * Requires at least one bare consonant and no full syllables. A query that already contains a
     * composed syllable is a normal search: folding "사" down to its consonant would match every
     * entry beginning with that sound and bury the exact hit the user is closer to.
     *
     * Trailing-jamo input such as the in-progress composition of a syllable still qualifies, which
     * is what makes results appear while an IME is mid-composition.
     */
    fun isChoseongQuery(text: String): Boolean {
        if (text.isEmpty()) return false
        var sawJamo = false
        for (c in text) {
            when {
                isSyllable(c) -> return false
                isChoseongJamo(c) -> sawJamo = true
                isCompatJamo(c) -> return false // a vowel or non-initial cluster
                else -> return false // Latin, digits, punctuation
            }
        }
        return sawJamo
    }

    /** True when [text] contains any Hangul at all. */
    fun containsHangul(text: String): Boolean = text.any { isHangul(it) }
}
