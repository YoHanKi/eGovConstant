package com.github.yohanki.egovconstant.lang

import com.github.yohanki.egovconstant.naming.NameStyle
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNameIdentifierOwner

/**
 * Declaration detection written against the platform rather than any one language's PSI.
 *
 * `PsiNameIdentifierOwner` is a core platform interface that SQL definitions and JavaScript variables
 * both implement, so this needs no compile-time or runtime dependency on the SQL or JavaScript plugins
 * and cannot fail with a missing class. That is the whole reason those two languages are supported this
 * way instead of importing their PSI: the plugin has to keep loading in IDEs where neither exists.
 *
 * It is looser than the Java and Kotlin implementations -- in JavaScript it will also fire on a function
 * or class name -- which is an acceptable trade for a suggestion list the user can ignore.
 */
open class GenericEgovLanguageSupport : EgovLanguageSupport {

    override fun isDeclarationName(element: PsiElement): Boolean {
        val parent = element.parent as? PsiNameIdentifierOwner ?: return false
        val nameIdentifier = parent.nameIdentifier
        return nameIdentifier == null || nameIdentifier == element
    }
}

/**
 * SQL support.
 *
 * The Korean administrative terminology standard was written for database columns in the first place,
 * so this is arguably the closest fit of any supported language -- and it was unreachable until now,
 * because DataGrip could not install the plugin at all.
 */
class SqlEgovLanguageSupport : GenericEgovLanguageSupport() {
    /** A column is `user_id`, never `userId`, regardless of the user's global preference. */
    override val preferredStyle: NameStyle get() = NameStyle.SNAKE
}

/** JavaScript and TypeScript support. */
class JavaScriptEgovLanguageSupport : GenericEgovLanguageSupport()
