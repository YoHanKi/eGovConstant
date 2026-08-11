package com.github.yohanki.egovconstant.lang

import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtDestructuringDeclarationEntry
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtUserType

/**
 * Kotlin support: properties, parameters and destructuring entries.
 *
 * A declaration mid-typing (`val ` with nothing after it) has no name identifier yet, and 1.6.2 was
 * specifically about making suggestions appear there. That case is accepted explicitly rather than
 * relying on an identity check against a null.
 */
class KotlinEgovLanguageSupport : EgovLanguageSupport {

    override fun isDeclarationName(element: PsiElement): Boolean {
        val parent = element.parent ?: return false
        val nameIdentifier = when (parent) {
            is KtProperty -> parent.nameIdentifier
            is KtParameter -> parent.nameIdentifier
            is KtDestructuringDeclarationEntry -> parent.nameIdentifier
            else -> return false
        }
        return nameIdentifier == null || nameIdentifier == element
    }

    /**
     * `val userService: UserService`, read from the written type only.
     *
     * An inferred type is not resolved here: that is a compiler call from a highlighting pass, and the
     * answer is only used to *suppress* a suggestion, so not knowing costs a false positive rather than
     * a wrong rename.
     */
    override fun isNamedAfterItsType(element: PsiElement): Boolean {
        val declaration = element.parent as? KtCallableDeclaration ?: return false
        val name = declaration.name ?: return false
        val typeName = declaration.typeReference
            ?.typeElement
            ?.let { it as? KtUserType }
            ?.referencedName
            ?: return false
        return name.equals(typeName, ignoreCase = true)
    }
}
