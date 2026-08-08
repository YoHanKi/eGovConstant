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

    companion object {
        /** Must match the extension point declared in plugin.xml. */
        private const val EP_NAME = "com.github.yohanki.egovconstant.languageSupport"

        private val EP = LanguageExtension<EgovLanguageSupport>(EP_NAME)

        fun forElement(element: PsiElement): EgovLanguageSupport? = EP.forLanguage(element.language)
    }
}
