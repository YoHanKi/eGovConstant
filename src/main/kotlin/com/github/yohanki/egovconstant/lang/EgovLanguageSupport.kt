package com.github.yohanki.egovconstant.lang

import com.github.yohanki.egovconstant.naming.NameStyle
import com.intellij.lang.LanguageExtension
import com.intellij.psi.PsiElement

/**
 * Per-language knowledge the core needs: where a name is being declared, and how names are spelled.
 *
 * The completion contributor used to hold this itself, as a `when` on the language id with Java and
 * Kotlin PSI classes imported directly. That made the plugin impossible to extend and impossible to
 * install anywhere else: both `com.intellij.java` and `org.jetbrains.kotlin` were hard dependencies, so
 * WebStorm, DataGrip and PyCharm Community rejected it outright -- despite SQL column naming being one
 * of the closest fits for this vocabulary, since the standard was written for database columns.
 *
 * Implementations are registered per language from the optional descriptors, so a language's support
 * class is only ever loaded when its plugin is present.
 */
interface EgovLanguageSupport {

    /**
     * True when [element] is the identifier of a declaration worth suggesting a name for.
     *
     * Called inside a completion session, so it must not be expensive and must tolerate incomplete PSI.
     */
    fun isDeclarationName(element: PsiElement): Boolean

    /**
     * Spelling this language prefers, or `null` to use the user's configured default.
     *
     * SQL overrides it: a column is `user_id`, not `userId`.
     */
    val preferredStyle: NameStyle? get() = null

    /**
     * True when [element] names a declaration after its own type, as `UserService userService` does.
     *
     * Such a name is a reference to an object, not a data value, and the naming standard has nothing to
     * say about it. Without this the compliance inspection reads `userService` as 사용자 plus 서비스 and
     * proposes `userSrvc`, which is a correct application of the standard to a name the standard was
     * never about -- measured across ordinary Spring code, it is the single largest source of noise.
     *
     * Defaults to `false`: a language that cannot answer cheaply should not guess, and the inspection
     * is only ever suppressed by a `true`.
     */
    fun isNamedAfterItsType(element: PsiElement): Boolean = false

    companion object {
        /** Must match the extension point declared in plugin.xml. */
        private const val EP_NAME = "com.github.yohanki.egovconstant.languageSupport"

        private val EP = LanguageExtension<EgovLanguageSupport>(EP_NAME)

        /**
         * The most specific registration for [element]'s language, or the catch-all.
         *
         * `forLanguage` alone walks the base-language chain and stops, so it never reaches the
         * registration made under [com.intellij.lang.Language.ANY] -- the plugin had support for exactly
         * the four languages named in its descriptors and returned `null` everywhere else, including in
         * IDEs where the generic implementation would have worked perfectly well.
         *
         * `allForLanguageOrAny` appends the catch-all to whatever the chain produced, and the chain's
         * results come first, so Java, Kotlin, SQL and JavaScript keep their own implementations and
         * TypeScript still inherits JavaScript's.
         */
        fun forElement(element: PsiElement): EgovLanguageSupport? =
            EP.allForLanguageOrAny(element.language).firstOrNull()
    }
}
