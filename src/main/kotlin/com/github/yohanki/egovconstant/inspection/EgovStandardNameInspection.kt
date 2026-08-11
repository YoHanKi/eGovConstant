package com.github.yohanki.egovconstant.inspection

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.EgovSettings
import com.github.yohanki.egovconstant.lang.EgovLanguageSupport
import com.github.yohanki.egovconstant.naming.NameCompliance
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.codeInspection.util.IntentionFamilyName
import com.intellij.codeInspection.util.IntentionName
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.RefactoringFactory

/**
 * Reports a declaration named with an English word where the standard defines an abbreviation.
 *
 * ## What it is for
 *
 * The standard composes a term out of standard words and it is each word's *abbreviation* that becomes
 * the name -- 명 is `NM`, 코드 is `CD`, 금액 is `AMT`. `userName` is therefore the right concept spelled
 * the way the standard says not to, and until now the plugin could only offer the right name while a
 * declaration was being typed. Once the name existed, nothing noticed.
 *
 * ## Why it is off by default, and narrow when on
 *
 * Applied indiscriminately this is a machine for producing noise: run it over ordinary Spring code and
 * it will propose `userSrvc` for `userService` and `rspnsEntty` for `responseEntity`, both of which are
 * correct applications of a standard that was written for database columns, to names that are not data
 * at all. Three things keep it honest:
 *
 *  - It is disabled by default. A user who wants standard compliance enables it, and can scope it to
 *    the packages that hold DTOs, VOs and entities the way any other inspection is scoped.
 *  - It only reports when *every* token resolves -- each is either already a standard abbreviation or a
 *    standard word with one unambiguous abbreviation. One unrecognized token (`http`, `dto`, `mapper`)
 *    and the name is left alone, which is what excludes most code.
 *  - It skips a declaration named after its own type, which is a reference rather than a value. See
 *    [EgovLanguageSupport.isNamedAfterItsType].
 *
 * A single-token name is also skipped: `name` or `code` on its own is not evidence that anyone was
 * composing a standard term, and those are precisely the words that appear in every codebase.
 */
class EgovStandardNameInspection : LocalInspectionTool() {

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                inspect(element, holder)
            }
        }

    private fun inspect(element: PsiElement, holder: ProblemsHolder) {
        val support = EgovLanguageSupport.forElement(element) ?: return

        val isDeclaration = try {
            support.isDeclarationName(element) && !support.isNamedAfterItsType(element)
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Throwable) {
            false
        }
        if (!isDeclaration) return

        val name = (element.parent as? PsiNamedElement)?.name ?: return
        // Never builds the index: this runs in a highlighting pass, and a name is simply not judged
        // until the dictionary is loaded.
        val index = DictionaryService.getInstance().indexIfReady() ?: return

        val result = NameCompliance.check(index, name) ?: return
        if (result.tokens.size < MIN_TOKENS) return
        val suggestion = result.suggestion ?: return

        val style = support.preferredStyle ?: EgovSettings.getInstance().defaultStyle
        val standardName = suggestion.forStyle(style)
        if (standardName == name) return

        holder.registerProblem(
            element,
            EgovBundle.message(
                "inspection.standardName.problem",
                name,
                standardName,
                result.replacements.joinToString(", ") {
                    EgovBundle.message("inspection.standardName.replacement", it.word, it.abbreviation)
                },
            ),
            ProblemHighlightType.GENERIC_ERROR_OR_WARNING,
            StandardizeNameFix(standardName),
        )
    }

    /**
     * Renames through the refactoring engine, so usages follow.
     *
     * The new name is held rather than the element: a quick fix outlives the inspection pass, and
     * holding PSI in one keeps whole files alive. The element comes from the descriptor instead.
     */
    private class StandardizeNameFix(private val standardName: String) : LocalQuickFix {

        override fun getName(): @IntentionName String =
            EgovBundle.message("inspection.standardName.fix", standardName)

        override fun getFamilyName(): @IntentionFamilyName String =
            EgovBundle.message("inspection.standardName.fixFamily")

        /** A rename refactoring runs its own command; starting one inside a write action deadlocks it. */
        override fun startInWriteAction(): Boolean = false

        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val declaration = declarationFor(descriptor) ?: return
            RefactoringFactory.getInstance(project)
                .createRename(declaration, standardName)
                .run()
        }

        /**
         * Renames only the declaration in the preview copy.
         *
         * The default preview runs [applyFix] against a non-physical copy, which would start a real
         * refactoring -- including its conflict dialog -- while the user is merely hovering the fix.
         */
        override fun generatePreview(
            project: Project,
            previewDescriptor: ProblemDescriptor,
        ): IntentionPreviewInfo {
            val declaration = declarationFor(previewDescriptor) ?: return IntentionPreviewInfo.EMPTY
            declaration.setName(standardName)
            return IntentionPreviewInfo.DIFF
        }

        private fun declarationFor(descriptor: ProblemDescriptor): PsiNameIdentifierOwner? {
            val element = descriptor.psiElement ?: return null
            return PsiTreeUtil.getParentOfType(element, PsiNameIdentifierOwner::class.java, false)
        }
    }

    private companion object {
        /**
         * Below this a name is a single standard word, which is not evidence of anything.
         *
         * The standard's own terms are compositions -- 사용자 + 명 -- and the one-word case is where the
         * vocabulary overlaps ordinary English hardest: `name`, `code`, `value`, `size`.
         */
        private const val MIN_TOKENS = 2
    }
}
