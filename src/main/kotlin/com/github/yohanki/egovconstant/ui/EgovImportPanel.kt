package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.DictionaryJson
import com.github.yohanki.egovconstant.data.ParseResult
import com.github.yohanki.egovconstant.json.JsonParseException
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SideBorder
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JPanel

/**
 * Imports a user dictionary pasted as JSON.
 *
 * The previous panel had two bugs that made it actively hostile:
 *
 *  - Typing `{` was intercepted unconditionally and replaced with a six-line template, with the event
 *    consumed. A literal brace could never be typed -- not even inside a string value -- while pasting one
 *    worked fine, so the behaviour was inconsistent as well as blocking.
 *  - The example JSON was the text area's actual content, and "is the field empty" was decided by string
 *    comparison against it. Pasting something identical to the example counted as empty, and the hint
 *    "see the example below" pointed at text that vanished the moment the field took focus.
 *
 * The import result is also now reported. `ImportSummary` has always carried added, merged and skipped
 * counts, and the old handler accepted the parameter and displayed "successfully imported".
 */
class EgovImportPanel(private val project: Project) : BorderLayoutPanel(), Disposable {

    private val editor = JBTextArea().apply {
        lineWrap = false
        font = EditorColorsManager.getInstance().globalScheme.getFont(EditorFontType.PLAIN)
        // A real placeholder, so the field is genuinely empty until the user types.
        emptyText.text = EgovBundle.message("import.hint")
    }

    private val statusLabel = JBLabel().apply { isVisible = false }
    private val importButton = JButton(EgovBundle.message("import.action"))
    private val clearButton = JButton(EgovBundle.message("import.clear"))

    init {
        val header = BorderLayoutPanel().apply {
            border = JBUI.Borders.empty(EgovSpacing.SMALL, EgovSpacing.SMALL, 0, EgovSpacing.SMALL)
            addToCenter(JBLabel(EgovBundle.message("import.hint")))
            addToRight(ActionLink(EgovBundle.message("import.example")) { insertExample() })
        }

        val actions = JPanel(FlowLayout(FlowLayout.LEFT, EgovSpacing.TINY, EgovSpacing.TINY)).apply {
            add(importButton)
            add(clearButton)
        }

        addToTop(header)
        addToCenter(
            ScrollPaneFactory.createScrollPane(editor, SideBorder.NONE).apply {
                border = JBUI.Borders.empty(EgovSpacing.SMALL)
            }
        )
        addToBottom(
            BorderLayoutPanel().apply {
                border = JBUI.Borders.empty(0, EgovSpacing.SMALL, EgovSpacing.SMALL, EgovSpacing.SMALL)
                addToTop(actions)
                addToCenter(statusLabel)
            }
        )

        importButton.addActionListener { startImport() }
        clearButton.addActionListener {
            editor.text = ""
            statusLabel.isVisible = false
        }
    }

    private fun insertExample() {
        if (editor.text.isBlank()) editor.text = EXAMPLE_JSON
        editor.requestFocusInWindow()
    }

    private fun startImport() {
        val text = editor.text
        if (text.isBlank()) {
            showStatus(EgovBundle.message("import.error.empty"), error = true)
            return
        }

        val parsed = try {
            DictionaryJson.parse(text)
        } catch (e: JsonParseException) {
            // A message written for a human, rather than a JSON library's internal complaint.
            showStatus(EgovBundle.message("import.error.format", e.message ?: ""), error = true)
            return
        }

        if (parsed.entries.isEmpty() && parsed.rejected.isEmpty()) {
            showStatus(EgovBundle.message("import.error.empty"), error = true)
            return
        }

        // Importing forces the bundled dataset to load, so it must not run on the EDT.
        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, EgovBundle.message("progress.import"), false) {
                private var message: String = ""

                override fun run(indicator: ProgressIndicator) {
                    val summary = DictionaryService.getInstance()
                        .importEntries(parsed.entries, parsed.rejected.size)
                    message = if (summary.rejected == 0) {
                        EgovBundle.message(
                            "import.done",
                            summary.added, summary.merged, summary.unchanged,
                        )
                    } else {
                        EgovBundle.message(
                            "import.done.rejected",
                            summary.added, summary.merged, summary.unchanged, summary.rejected,
                        )
                    }
                }

                override fun onFinished() {
                    ApplicationManager.getApplication().invokeLater {
                        showStatus(message, error = false)
                        if (parsed.rejected.isNotEmpty()) {
                            statusLabel.toolTipText = describeRejections(parsed.rejected)
                        }
                        editor.text = ""
                    }
                }
            }
        )
    }

    /** Per-row detail for skipped records, so a partly bad paste can be corrected. */
    private fun describeRejections(rejections: List<ParseResult.Rejection>): String =
        rejections.take(REJECTION_DETAIL_LIMIT).joinToString("\n") { rejection ->
            val reason = when (rejection.reason) {
                ParseResult.Reason.NOT_AN_OBJECT -> EgovBundle.message("import.rejected.notAnObject")
                ParseResult.Reason.MISSING_KO_NAME -> EgovBundle.message("import.rejected.missingKoName")
                ParseResult.Reason.UNKNOWN_TYPE ->
                    EgovBundle.message("import.rejected.unknownType", rejection.detail ?: "")
            }
            EgovBundle.message("import.rejected.detail", rejection.index + 1, reason)
        }

    private fun showStatus(text: String, error: Boolean) {
        statusLabel.text = text
        statusLabel.toolTipText = text
        statusLabel.foreground =
            if (error) com.intellij.ui.JBColor.RED else com.intellij.util.ui.UIUtil.getLabelForeground()
        statusLabel.isVisible = true
    }

    override fun dispose() = Unit

    private companion object {
        private const val REJECTION_DETAIL_LIMIT = 10

        private val EXAMPLE_JSON = """
            [
              {
                "type": "TERM",
                "koName": "사용자아이디",
                "enAbbr": "USER_ID",
                "description": "사용자를 유일하게 식별하는 값",
                "descriptionEn": "Value that uniquely identifies a user"
              },
              {
                "type": "WORD",
                "koName": "사용자",
                "enAbbr": "USER",
                "enName": "User"
              }
            ]
        """.trimIndent()
    }
}
