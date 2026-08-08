package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory

/**
 * Builds the tool window as two native tabs.
 *
 * The old structure nested a Swing `JBTabbedPane` with three tabs inside the single tool window content,
 * so the panel carried two stacked tab strips -- the tool window's own header plus the Swing one -- and
 * the inner tabs did not look like any other tool window in the IDE. Registering multiple `Content`s
 * instead gives the platform's own tabs.
 *
 * The third tab is gone: settings now live under Settings | Tools | eGovConstant, where they are reachable
 * from the IDE's settings search and follow the OK/Cancel/Apply contract. Previously each control wrote
 * straight through to persistent state on click, with no way to cancel -- including a "Reset" button that
 * deleted every imported entry without confirmation.
 *
 * [DumbAware] because nothing here needs indices; the tool window used to be unusable while the IDE was
 * indexing.
 */
class EgovToolWindowFactory : ToolWindowFactory, DumbAware {

    override fun shouldBeAvailable(project: Project): Boolean = true

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val contentFactory = ContentFactory.getInstance()
        val contentManager = toolWindow.contentManager

        val search = EgovSearchPanel(project)
        contentManager.addContent(
            contentFactory.createContent(search, EgovBundle.message("toolwindow.tab.dictionary"), false)
                .also {
                    it.isCloseable = false
                    // Ties the panel's lifetime to the content, which is what releases its message bus
                    // subscription and debounce alarm.
                    Disposer.register(it, search)
                }
        )

        val import = EgovImportPanel(project)
        contentManager.addContent(
            contentFactory.createContent(import, EgovBundle.message("toolwindow.tab.import"), false)
                .also {
                    it.isCloseable = false
                    Disposer.register(it, import)
                }
        )

        toolWindow.setTitleActions(listOf(ReloadAction(), OpenSettingsAction(project)))
    }

    private class ReloadAction : DumbAwareAction(
        EgovBundle.message("toolwindow.action.refresh"),
        null,
        AllIcons.Actions.Refresh,
    ) {
        override fun actionPerformed(e: AnActionEvent) {
            DictionaryService.getInstance().invalidate()
        }

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    }

    private class OpenSettingsAction(private val project: Project) : DumbAwareAction(
        EgovBundle.message("toolwindow.action.settings"),
        null,
        AllIcons.General.Settings,
    ) {
        override fun actionPerformed(e: AnActionEvent) {
            ShowSettingsUtil.getInstance()
                .showSettingsDialog(project, EgovConfigurable::class.java)
        }

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
    }
}
