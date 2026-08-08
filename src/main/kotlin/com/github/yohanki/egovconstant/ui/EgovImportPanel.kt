package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.DictionaryJson
import com.github.yohanki.egovconstant.data.ImportPolicy
import com.github.yohanki.egovconstant.data.ParseResult
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.json.JsonParseException
import com.github.yohanki.egovconstant.service.DictionaryService
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import java.io.IOException
import java.nio.file.Path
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
    private val exportButton = JButton(EgovBundle.message("export.action"))

    init {
        val header = BorderLayoutPanel().apply {
            border = JBUI.Borders.empty(EgovSpacing.SMALL, EgovSpacing.SMALL, 0, EgovSpacing.SMALL)
            addToCenter(JBLabel(EgovBundle.message("import.hint")))
            addToRight(ActionLink(EgovBundle.message("import.example")) { insertExample() })
        }

        val actions = JPanel(FlowLayout(FlowLayout.LEFT, EgovSpacing.TINY, EgovSpacing.TINY)).apply {
            add(importButton)
            add(clearButton)
            add(exportButton)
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
        exportButton.addActionListener { exportDictionary() }
    }

    /**
     * Writes the user's own entries to a file so a team can share one dictionary.
     *
     * Only imported entries are exported; the bundled dataset is the same for everyone and would just make
     * the file 7,197 entries longer.
     */
    private fun exportDictionary() {
        val service = DictionaryService.getInstance()
        if (!service.hasUserEntries()) {
            showStatus(EgovBundle.message("export.error.empty"), error = true)
            return
        }

        val descriptor = FileSaverDescriptor(
            EgovBundle.message("export.dialog.title"),
            EgovBundle.message("export.dialog.description"),
            "json",
        )
        // The null base directory is typed explicitly: the overloads taking VirtualFile and Path are
        // otherwise ambiguous.
        val wrapper = FileChooserFactory.getInstance()
            .createSaveFileDialog(descriptor, project)
            .save(null as Path?, DEFAULT_EXPORT_NAME)
            ?: return

        try {
            val json = service.exportUserEntries()
            wrapper.file.writeText(json, Charsets.UTF_8)
            showStatus(EgovBundle.message("export.done", service.userEntryCount(), wrapper.file.name), false)
        } catch (e: IOException) {
            showStatus(EgovBundle.message("export.error.failed", e.message ?: ""), error = true)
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
            // A message written for a human, rather than a JSON library's internal complaint, and pointing
            // at where the document actually goes wrong.
            val where = positionOf(text, e.offset)
            showStatus(
                EgovBundle.message("import.error.format", "${e.message} ($where)"),
                error = true,
            )
            return
        }

        if (parsed.entries.isEmpty() && parsed.rejected.isEmpty()) {
            showStatus(EgovBundle.message("import.error.empty"), error = true)
            return
        }

        val policy = askPolicy(parsed.entries) ?: return

        // Importing forces the bundled dataset to load, so it must not run on the EDT.
        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, EgovBundle.message("progress.import"), false) {
                private var message: String = ""

                override fun run(indicator: ProgressIndicator) {
                    val summary = DictionaryService.getInstance()
                        .importEntries(parsed.entries, parsed.rejected.size, policy)
                    message = when {
                        summary.skipped == 0 && summary.rejected == 0 -> EgovBundle.message(
                            "import.done",
                            summary.added, summary.merged, summary.unchanged,
                        )
                        summary.skipped == 0 -> EgovBundle.message(
                            "import.done.rejected",
                            summary.added, summary.merged, summary.unchanged, summary.rejected,
                        )
                        else -> EgovBundle.message(
                            "import.done.skipped",
                            summary.added, summary.merged, summary.unchanged,
                            summary.skipped, summary.rejected,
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

    /**
     * Asks what to do about entries that already exist, and returns `null` if the user cancels.
     *
     * Silently merging is the wrong default to assume for everyone: a dictionary a team agreed on is
     * usually meant to win, a personal one usually is not. The question is only asked when it matters.
     */
    private fun askPolicy(incoming: List<StdEntry>): ImportPolicy? {
        val conflicts = DictionaryService.getInstance().conflictCount(incoming)
        if (conflicts == 0) return ImportPolicy.MERGE

        val choice = Messages.showDialog(
            project,
            EgovBundle.message("import.conflict.message", conflicts, incoming.size),
            EgovBundle.message("import.conflict.title"),
            arrayOf(
                EgovBundle.message("import.conflict.merge"),
                EgovBundle.message("import.conflict.overwrite"),
                EgovBundle.message("import.conflict.skip"),
                EgovBundle.message("import.conflict.cancel"),
            ),
            0,
            Messages.getQuestionIcon(),
        )

        return when (choice) {
            0 -> ImportPolicy.MERGE
            1 -> ImportPolicy.OVERWRITE
            2 -> ImportPolicy.SKIP
            else -> null
        }
    }

    /** Turns a character offset into a line and column, which is what a person can act on. */
    private fun positionOf(text: String, offset: Int): String {
        val safe = offset.coerceIn(0, text.length)
        var line = 1
        var lineStart = 0
        for (i in 0 until safe) {
            if (text[i] == '\n') {
                line++
                lineStart = i + 1
            }
        }
        return EgovBundle.message("import.error.position", line, safe - lineStart + 1)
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
        private const val DEFAULT_EXPORT_NAME = "egovconstant-dictionary.json"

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
