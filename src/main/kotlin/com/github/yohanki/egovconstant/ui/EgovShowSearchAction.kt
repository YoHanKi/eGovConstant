package com.github.yohanki.egovconstant.ui

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.psi.PsiFile

/**
 * Opens the dictionary with the identifier under the caret already looked up.
 *
 * Until this existed the plugin registered no actions at all. That had three consequences beyond the
 * missing menu item: the features could not be found through Find Action or Search Everywhere, there was
 * nothing for a user to bind a shortcut to in Keymap, and the only way to reach the tool window was to
 * recognize its icon on the stripe.
 *
 * The prefill is the point. The most common reason to open this dictionary is reading someone else's code
 * and wanting to know what `bplcSeCd` stands for -- which previously meant retyping it into the search
 * field by hand.
 *
 * No default keystroke is bound: every free combination in the IDE is free for a reason, and a plugin
 * claiming one silently shadows whatever the user already had there. Keymap is one search away now that
 * the action exists.
 */
class EgovShowSearchAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val query = queryFrom(e.getData(CommonDataKeys.EDITOR), e.getData(CommonDataKeys.PSI_FILE))

        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID) ?: return
        toolWindow.activate {
            val content = toolWindow.contentManager.contents
                .firstOrNull { it.component is EgovSearchPanel }
                ?: return@activate
            toolWindow.contentManager.setSelectedContent(content)
            (content.component as EgovSearchPanel).searchFor(query)
        }
    }

    /**
     * The selection if there is one, otherwise the identifier the caret sits in.
     *
     * A multi-line selection is ignored rather than pasted into a search field; at that size the user is
     * selecting code, not a name.
     */
    private fun queryFrom(editor: Editor?, file: PsiFile?): String? {
        if (editor == null) return null

        val selected = editor.selectionModel.selectedText?.trim()
        if (!selected.isNullOrEmpty()) {
            return selected.takeIf { it.length <= MAX_QUERY_LENGTH && !it.contains('\n') }
        }

        val element = file?.findElementAt(editor.caretModel.offset) ?: return null
        return element.text?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_QUERY_LENGTH }
    }

    private companion object {
        private const val TOOL_WINDOW_ID = "eGovConstant"

        /** Long enough for the longest bundled abbreviation (20) with room to spare. */
        private const val MAX_QUERY_LENGTH = 64
    }
}
