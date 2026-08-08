package com.github.yohanki.egovconstant.intention

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.EgovSettings
import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.lang.EgovLanguageSupport
import com.github.yohanki.egovconstant.naming.NameSuggestions
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.RefactoringFactory
import com.intellij.util.text.nullize

/**
 * Renames a declaration to a standard name.
 *
 * ## Why this was rewritten rather than adjusted
 *
 * The previous implementation was not a rename. It located the identifier under the caret by walking
 * characters with `Character.isJavaIdentifierPart`, then called `document.replaceString` on that range.
 * PSI and references were never involved, so only the declaration changed and every use of the variable
 * became an unresolved symbol -- the action reliably broke compilation of the file it was invoked in.
 * Because the range came from raw character scanning it also fired inside comments, string literals and
 * any other file type, since the action was registered without a `<language>` and its availability check
 * only asked whether the word was at least two characters long.
 *
 * It now resolves a real [PsiNameIdentifierOwner] and delegates to [RefactoringFactory], which finds and
 * updates usages.
 */
class EgovRenameIntention : PsiElementBaseIntentionAction() {

    override fun getFamilyName(): String = EgovBundle.message("intention.rename.familyName")

    override fun getText(): String = EgovBundle.message("intention.rename.text")

    override fun startInWriteAction(): Boolean = false

    override fun isAvailable(project: Project, editor: Editor?, element: PsiElement): Boolean {
        if (editor == null) return false
        // Scopes the action to languages the plugin actually supports. The registration deliberately
        // carries no <language>, because registering this one class per language made the platform
        // report it as a duplicate intention.
        if (EgovLanguageSupport.forElement(element) == null) return false
        val declaration = declarationAt(element) ?: return false
        val name = declaration.name.nullize(nullizeSpaces = true) ?: return false
        return name.length >= MIN_NAME_LENGTH
    }

    override fun invoke(project: Project, editor: Editor?, element: PsiElement) {
        val declaration = declarationAt(element) ?: return
        val currentName = declaration.name ?: return

        val candidates = candidatesFor(element, currentName)
        if (candidates.isEmpty()) return

        val chosen = if (candidates.size == 1) {
            candidates.first()
        } else {
            Messages.showEditableChooseDialog(
                EgovBundle.message("intention.rename.chooseMessage", currentName),
                EgovBundle.message("intention.rename.chooseTitle"),
                null,
                candidates.toTypedArray(),
                candidates.first(),
                null,
            )
        }
        if (chosen.isNullOrBlank() || chosen == currentName) return

        RefactoringFactory.getInstance(project)
            .createRename(declaration, chosen)
            .run()
    }

    /**
     * Describes the outcome instead of performing it.
     *
     * Without this the platform falls back to running [invoke] against a non-physical copy in order to
     * diff it, which would open a modal chooser during preview rendering.
     */
    override fun generatePreview(project: Project, editor: Editor, file: PsiFile): IntentionPreviewInfo {
        val element = file.findElementAt(editor.caretModel.offset) ?: return IntentionPreviewInfo.EMPTY
        val declaration = declarationAt(element) ?: return IntentionPreviewInfo.EMPTY
        val currentName = declaration.name ?: return IntentionPreviewInfo.EMPTY
        val candidates = candidatesFor(element, currentName)
        if (candidates.isEmpty()) return IntentionPreviewInfo.EMPTY

        val list = candidates.take(PREVIEW_LIMIT).joinToString("") { "<li><code>$it</code></li>" }
        return IntentionPreviewInfo.Html(
            "<p>${EgovBundle.message("intention.rename.chooseMessage", currentName)}</p><ul>$list</ul>"
        )
    }

    /** The nearest declaration whose own name identifier the caret is on. */
    private fun declarationAt(element: PsiElement): PsiNameIdentifierOwner? {
        val owner = PsiTreeUtil.getParentOfType(element, PsiNameIdentifierOwner::class.java, false)
            ?: return null
        // Guard against offering to rename an enclosing declaration when the caret is somewhere in its
        // body rather than on its name -- the old character-scanning version did exactly that.
        val nameIdentifier = owner.nameIdentifier ?: return null
        return if (PsiTreeUtil.isAncestor(nameIdentifier, element, false)) owner else null
    }

    private fun candidatesFor(element: PsiElement, currentName: String): List<String> {
        val index: DictionaryIndex = DictionaryService.getInstance().indexIfReady() ?: return emptyList()
        val style = EgovLanguageSupport.forElement(element)?.preferredStyle
            ?: EgovSettings.getInstance().defaultStyle

        return index.search(DictionaryIndex.Query(text = currentName), CANDIDATE_LIMIT)
            .mapNotNull { NameSuggestions.textFor(it.entry, style) }
            .filter { it != currentName }
            .distinct()
    }

    private companion object {
        private const val MIN_NAME_LENGTH = 2
        private const val CANDIDATE_LIMIT = 8
        private const val PREVIEW_LIMIT = 5
    }
}
