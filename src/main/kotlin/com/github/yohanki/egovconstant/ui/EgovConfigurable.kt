package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.EgovSettings
import com.github.yohanki.egovconstant.naming.NameStyle
import com.github.yohanki.egovconstant.service.DictionaryService
import com.github.yohanki.egovconstant.service.IndexStatus
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import com.intellij.ui.dsl.builder.toNullableProperty
import com.intellij.util.text.DateFormatUtil
import javax.swing.DefaultListCellRenderer
import javax.swing.JList

/**
 * Settings | Tools | eGovConstant.
 *
 * Settings used to be a tab inside the tool window whose controls wrote directly to persistent state on
 * click. That put them outside the IDE's settings search and gave them no OK/Cancel/Apply semantics, so
 * nothing could be reverted -- including a "Reset" button that permanently deleted every imported entry
 * on a single click, with no confirmation.
 */
class EgovConfigurable(private val project: Project) : BoundSearchableConfigurable(
    EgovBundle.message("settings.title"),
    HELP_TOPIC,
    ID,
) {

    private val settings get() = EgovSettings.getInstance()
    private val service get() = DictionaryService.getInstance()

    override fun createPanel(): DialogPanel = panel {
        group(EgovBundle.message("settings.group.data")) {
            row {
                checkBox(EgovBundle.message("settings.useCustomOnly"))
                    .bindSelected(settings::useCustomOnly)
                    .comment(EgovBundle.message("settings.useCustomOnly.comment"))
            }
            row(EgovBundle.message("settings.currentDictionary")) {
                label(dictionarySummary())
            }
            row(EgovBundle.message("settings.lastImport")) {
                label(lastImportSummary())
            }
            row {
                button(EgovBundle.message("settings.import")) { openImportTab() }
                button(EgovBundle.message("settings.reset")) { confirmAndReset() }
            }
        }

        group(EgovBundle.message("settings.group.completion")) {
            lateinit var enabled: com.intellij.ui.dsl.builder.Cell<com.intellij.ui.components.JBCheckBox>
            row {
                enabled = checkBox(EgovBundle.message("settings.completionEnabled"))
                    .bindSelected(settings::completionEnabled)
            }
            indent {
                row(EgovBundle.message("settings.completionCount")) {
                    comboBox(EgovSettings.COMPLETION_COUNT_CHOICES)
                        .bindItem(settings::completionCount.toNullableProperty())
                }
                row(EgovBundle.message("settings.defaultStyle")) {
                    comboBox(NameStyle.entries.toList(), styleRenderer())
                        .bindItem(settings::defaultStyle.toNullableProperty())
                }
                row {
                    // A checkbox rather than a two-option radio group: the choice is genuinely binary,
                    // and the comment carries the recommendation, which is what actually matters here --
                    // ranking dictionary entries above the IDE's proposals buries variables that already
                    // exist in scope, so the default is off.
                    checkBox(EgovBundle.message("settings.priority.above"))
                        .bindSelected(settings::boostAboveIdeSuggestions)
                        .comment(EgovBundle.message("settings.priority.comment"))
                }
                // Everything under the checkbox is disabled with it, rather than staying live and
                // pretending to matter.
            }.enabledIf(enabled.selected)
        }

        group(EgovBundle.message("settings.group.editor")) {
            row {
                checkBox(EgovBundle.message("settings.spellchecker"))
                    .bindSelected(settings::spellcheckerEnabled)
                    .comment(EgovBundle.message("settings.spellchecker.comment"))
            }
        }

        group(EgovBundle.message("settings.group.search")) {
            row {
                checkBox(EgovBundle.message("settings.rememberHistory"))
                    .bindSelected(settings::rememberSearchHistory)
            }
            row {
                button(EgovBundle.message("settings.clearRecent")) { settings.clearRecentlyUsed() }
            }
        }
    }

    /**
     * Rebuilds the index when a change actually affects its contents.
     *
     * Only `useCustomOnly` does; suggestion count and ranking are read per completion session, so
     * rebuilding for them would throw away a valid index for nothing. The old setters rebuilt on every
     * change regardless.
     */
    override fun apply() {
        val beforeCustomOnly = settings.useCustomOnly
        val beforeHistory = settings.rememberSearchHistory
        super.apply()

        if (beforeCustomOnly != settings.useCustomOnly) service.invalidate()

        // Turning recording off discards what was already recorded. Without this the previous queries stay
        // in the dropdown, which reads as the setting having done nothing -- and the reason to untick it
        // is usually not wanting those queries kept.
        if (beforeHistory && !settings.rememberSearchHistory) {
            PropertiesComponent.getInstance().unsetValue(EgovSearchPanel.HISTORY_KEY)
        }
    }

    private fun dictionarySummary(): String =
        if (service.status() != IndexStatus.READY) {
            EgovBundle.message("settings.currentDictionary.loading")
        } else {
            val total = service.entryCount()
            val user = service.userEntryCount()
            EgovBundle.message(
                "settings.currentDictionary.value",
                total,
                (total - user).coerceAtLeast(0),
                user,
            )
        }

    private fun lastImportSummary(): String {
        val summary = service.lastImport() ?: return EgovBundle.message("settings.lastImport.none")
        return EgovBundle.message(
            "settings.lastImport.value",
            // Localized and in the user's time zone. The old status line printed
            // `Instant.toString()` -- a raw UTC ISO-8601 timestamp -- straight into Korean prose.
            DateFormatUtil.formatPrettyDateTime(summary.importedAt),
            summary.added,
            summary.merged,
        )
    }

    private fun openImportTab() {
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID) ?: return
        toolWindow.activate {
            val contents = toolWindow.contentManager.contents
            contents.firstOrNull { it.component is EgovImportPanel }
                ?.let { toolWindow.contentManager.setSelectedContent(it) }
        }
    }

    /** Destructive and irreversible, so it asks first. */
    private fun confirmAndReset() {
        val userCount = service.userEntryCount()
        val confirmed = MessageDialogBuilder
            .yesNo(
                EgovBundle.message("settings.reset.title"),
                EgovBundle.message("settings.reset.message", userCount),
            )
            .yesText(EgovBundle.message("settings.reset.confirm"))
            .asWarning()
            .ask(project)
        if (confirmed) service.resetToBundled()
    }

    private fun styleRenderer() = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ) = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus).also {
            text = (value as? NameStyle)?.let(EgovPresentation::styleLabel) ?: ""
        }
    }

    companion object {
        const val ID = "settings.egovconstant"
        private const val HELP_TOPIC = "settings.egovconstant"
        private const val TOOL_WINDOW_ID = "eGovConstant"
    }
}
