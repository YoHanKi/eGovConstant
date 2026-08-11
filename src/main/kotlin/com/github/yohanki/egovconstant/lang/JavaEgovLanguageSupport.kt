package com.github.yohanki.egovconstant.lang

import com.intellij.psi.PsiClassType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiIdentifier
import com.intellij.psi.PsiVariable

/**
 * Java support: fields, local variables and parameters.
 *
 * `PsiVariable` already covers all three, which is why this replaces the two separate
 * `PsiJavaPatterns` checks the contributor used to run -- one of which only matched parameters, a
 * subtype it had already matched.
 */
class JavaEgovLanguageSupport : EgovLanguageSupport {

    override fun isDeclarationName(element: PsiElement): Boolean {
        if (element !is PsiIdentifier) return false
        val parent = element.parent as? PsiVariable ?: return false
        // An in-progress declaration has no name identifier yet; still offer suggestions there.
        val nameIdentifier = parent.nameIdentifier
        return nameIdentifier == null || nameIdentifier == element
    }

    /** `UserService userService` -- compared on the class name alone, so a package or generics do not matter. */
    override fun isNamedAfterItsType(element: PsiElement): Boolean {
        val variable = element.parent as? PsiVariable ?: return false
        val name = variable.name ?: return false
        val typeName = (variable.type as? PsiClassType)?.className ?: return false
        return name.equals(typeName, ignoreCase = true)
    }
}
