package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.EgovSettings
import com.github.yohanki.egovconstant.data.EntryType
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.naming.NameStyle
import com.github.yohanki.egovconstant.naming.NameSuggestions
import com.github.yohanki.egovconstant.service.DictionaryService
import com.github.yohanki.egovconstant.service.EgovDictionaryListener
import com.github.yohanki.egovconstant.service.IndexStatus
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonShortcuts
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.CollectionListModel
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SearchTextField
import com.intellij.ui.SideBorder
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.util.Alarm
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicLong
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent

/**
 * Dictionary search.
 *
 * Rewritten rather than adjusted; the previous panel had defects in every layer:
 *
 *  - `keyReleased` ran a full unlimited search on every key event, including modifier and arrow keys,
 *    with no debounce, no cancellation and no ordering guarantee -- so a slow earlier query could land
 *    after a newer one and overwrite it.
 *  - `service.ensureLoaded()` and `getIndex()` were called on the EDT, immediately before the pooled
 *    thread that did the search, so the expensive part ran on the UI thread anyway.
 *  - `project.messageBus.connect()` was given no parent disposable, leaking the whole panel -- and its
 *    result list -- for the lifetime of the project, with the stale listener still firing.
 *  - Paging was manual over what is now up to 72 pages, in a list that already renders lazily; the page
 *    field was 40x24 unscaled pixels, so a two-digit page number was clipped at 150% scaling.
 *  - The detail pane was toggled with `isVisible` plus a full `revalidate()`, jumping the layout and
 *    scrolling the row the user had just clicked out of view.
 *  - Every navigation control had `isFocusable = false`, so the panel could not be operated from the
 *    keyboard at all, and there was no Enter or double-click to insert.
 */
class EgovSearchPanel(private val project: Project) : BorderLayoutPanel(), com.intellij.openapi.Disposable {

    private val service = DictionaryService.getInstance()
    private val settings = EgovSettings.getInstance()

    /**
     * Recording is gated on the setting rather than the field being constructed without a history key.
     *
     * "Remember recent searches" was a checkbox that did nothing: it was bound and persisted, but no code
     * ever read it, and the field recorded every query regardless. Overriding the recording hook -- rather
     * than choosing a constructor -- means unticking it takes effect on the open tool window instead of
     * only on the next one.
     */
    private val searchField = object : SearchTextField(HISTORY_KEY) {
        override fun addCurrentTextToHistory() {
            if (settings.rememberSearchHistory) super.addCurrentTextToHistory()
        }
    }.apply {
        textEditor.emptyText.text = EgovBundle.message("search.placeholder")
    }

    private val model = CollectionListModel<DictionaryIndex.Ranked>()
    private val list = JBList(model)

    private val splitter = OnePixelSplitter(true, DETAIL_PROPORTION_KEY, 0.62f)
    private val statusLabel = JBLabel()

    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)

    /** Separate from [alarm] so a transient status message never cancels a pending search. */
    private val flashAlarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)

    /** Guards against a slow earlier search overwriting a newer one. */
    private val generation = AtomicLong()

    private var typeFilter: EntryType? = null
    private var favoritesOnly = false

    /** Written by the search thread, read by the EDT when it renders the status line. */
    @Volatile
    private var totalCount = 0

    init {
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.cellRenderer = EgovResultRenderer(
            styleProvider = { settings.defaultStyle },
            queryProvider = { searchField.text },
            isFavorite = settings::isFavorite,
        )
        list.fixedCellHeight = EgovSpacing.ROW_HEIGHT

        splitter.firstComponent = ScrollPaneFactory.createScrollPane(list, SideBorder.NONE)
        // Closing the detail view removes the component instead of hiding it, so the splitter collapses
        // cleanly and no layout jump is needed.
        splitter.secondComponent = null

        addToTop(buildHeader())
        addToCenter(splitter)
        addToBottom(buildStatusBar())

        installListeners()
        updateEmptyText()
        scheduleSearch(immediately = true)
    }

    // ------------------------------------------------------------------ layout

    private fun buildHeader(): BorderLayoutPanel {
        val filters = DefaultActionGroup().apply {
            add(TypeFilterAction(null, EgovBundle.message("search.filter.all")))
            add(TypeFilterAction(EntryType.TERM, EgovBundle.message("search.filter.term")))
            add(TypeFilterAction(EntryType.WORD, EgovBundle.message("search.filter.word")))
            add(TypeFilterAction(EntryType.DOMAIN, EgovBundle.message("search.filter.domain")))
            addSeparator()
            add(FavoritesFilterAction())
            add(ToggleFavoriteAction())
        }
        val toolbar = ActionManager.getInstance()
            .createActionToolbar(TOOLBAR_PLACE, filters, true)
            .apply { targetComponent = this@EgovSearchPanel }

        return BorderLayoutPanel().apply {
            border = JBUI.Borders.empty(EgovSpacing.TINY, EgovSpacing.SMALL, 0, EgovSpacing.SMALL)
            addToTop(searchField)
            addToCenter(toolbar.component)
        }
    }

    private fun buildStatusBar(): BorderLayoutPanel = BorderLayoutPanel().apply {
        border = JBUI.Borders.empty(EgovSpacing.TINY, EgovSpacing.SMALL)
        addToCenter(statusLabel)
    }

    // --------------------------------------------------------------- listeners

    private fun installListeners() {
        searchField.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = scheduleSearch()
        })

        // Down from the search field moves into the results, so the whole panel is reachable by keyboard.
        searchField.textEditor.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_DOWN && model.size > 0) {
                    list.requestFocusInWindow()
                    list.selectedIndex = 0
                    e.consume()
                }
            }
        })

        list.addListSelectionListener { event ->
            // Without this guard a single click fired twice, rebuilding the detail view each time.
            if (event.valueIsAdjusting) return@addListSelectionListener
            showDetail(list.selectedValue?.entry)
        }

        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean {
                insertSelected(settings.defaultStyle)
                return true
            }
        }.installOn(list)

        DumbAwareAction.create { insertSelected(settings.defaultStyle) }
            .registerCustomShortcutSet(CommonShortcuts.ENTER, list, this)
        DumbAwareAction.create { copySelected(settings.defaultStyle) }
            .registerCustomShortcutSet(CommonShortcuts.getCopy(), list, this)

        // Bound to this panel's lifetime, so closing the tool window actually releases it.
        ApplicationManager.getApplication().messageBus.connect(this)
            .subscribe(EgovDictionaryListener.TOPIC, object : EgovDictionaryListener {
                override fun dictionaryChanged() {
                    ApplicationManager.getApplication().invokeLater({
                        if (!Disposer.isDisposed(this@EgovSearchPanel)) scheduleSearch(immediately = true)
                    }, com.intellij.openapi.application.ModalityState.any())
                }
            })
    }

    // ------------------------------------------------------------------ search

    private fun scheduleSearch(immediately: Boolean = false) {
        alarm.cancelAllRequests()
        alarm.addRequest({ runSearch() }, if (immediately) 0 else DEBOUNCE_MS)
    }

    private fun runSearch() {
        val text = searchField.text
        val type = typeFilter
        val onlyFavorites = favoritesOnly
        val ticket = generation.incrementAndGet()

        if (service.status() != IndexStatus.READY) {
            // Touching the index here is what schedules the background build.
            service.indexIfReady()
            model.removeAll()
            updateEmptyText()
            updateStatus(0)
            return
        }

        AppExecutorUtil.getAppExecutorService().execute {
            val results = try {
                collect(text, type, onlyFavorites)
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: Throwable) {
                emptyList()
            }
            ApplicationManager.getApplication().invokeLater({
                // A stale result is dropped rather than allowed to replace a newer one.
                if (generation.get() != ticket) return@invokeLater
                if (Disposer.isDisposed(this)) return@invokeLater
                model.replaceAll(results)
                if (results.isNotEmpty()) list.selectedIndex = -1
                updateEmptyText()
                updateStatus(results.size)
            }, com.intellij.openapi.application.ModalityState.any())
        }
    }

    private fun collect(
        text: String,
        type: EntryType?,
        onlyFavorites: Boolean,
    ): List<DictionaryIndex.Ranked> {
        val index = service.indexIfReady() ?: return emptyList()
        totalCount = index.size

        if (onlyFavorites) {
            val starred = index.resolveAll(settings.favorites())
                .filter { type == null || it.type == type }
            return starred.mapIndexed { i, entry ->
                DictionaryIndex.Ranked(entry, starred.size - i)
            }
        }

        // With nothing typed and no filter there is nothing to rank on, and listing the dictionary in key
        // order just fills the panel with arbitrary three-syllable terms. Offer what the user reached for
        // recently, or fall through to the empty-state hint. A type filter is a deliberate "browse this
        // category" request, though -- there are only 106 domains -- so that still lists.
        if (text.isBlank() && type == null) {
            val recent = index.resolveAll(settings.recentlyUsed())
            return recent.mapIndexed { i, entry ->
                DictionaryIndex.Ranked(entry, recent.size - i)
            }
        }

        return index.search(DictionaryIndex.Query(text = text, type = type), RESULT_LIMIT)
    }

    // -------------------------------------------------------------------- view

    private fun showDetail(entry: StdEntry?) {
        if (entry == null) {
            splitter.secondComponent = null
            return
        }
        splitter.secondComponent = ScrollPaneFactory.createScrollPane(
            EgovEntryDetail.build(
                entry = entry,
                onCopy = { style -> copy(entry, style) },
                onInsert = { style -> insert(entry, style) },
            ),
            SideBorder.NONE,
        )
    }

    /**
     * Explains an empty list instead of leaving the platform's bare "Nothing to show".
     *
     * The custom-only branch matters: with that option on and nothing imported, the panel is
     * permanently empty and the old UI gave no hint why or how to recover.
     */
    private fun updateEmptyText() {
        val status = list.emptyText
        status.clear()

        when {
            // Before the generic "not ready" branch: a failed build is not a slow one, and the message
            // that used to cover both told the user to wait for something that was never coming.
            service.status() == IndexStatus.FAILED -> {
                status.appendText(EgovBundle.message("search.empty.failed"))
                status.appendSecondaryText(
                    EgovBundle.message("search.empty.action.retry"),
                    SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES,
                ) {
                    service.retryBuild()
                    scheduleSearch(immediately = true)
                }
            }

            service.status() != IndexStatus.READY ->
                status.appendText(EgovBundle.message("search.empty.building"))

            favoritesOnly && settings.favorites().isEmpty() ->
                status.appendText(EgovBundle.message("search.empty.noFavorites"))

            settings.useCustomOnly && service.userEntryCount() == 0 -> {
                status.appendText(EgovBundle.message("search.empty.customOnly"))
                status.appendSecondaryText(
                    EgovBundle.message("search.empty.action.disableCustomOnly"),
                    SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES,
                ) {
                    settings.useCustomOnly = false
                    service.invalidate()
                }
            }

            searchField.text.isBlank() ->
                status.appendText(EgovBundle.message("search.empty.initial", totalCount))

            else -> {
                status.appendText(EgovBundle.message("search.empty.noResults", searchField.text))
                if (typeFilter != null) {
                    status.appendSecondaryText(
                        EgovBundle.message("search.empty.action.clearFilter"),
                        SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES,
                    ) {
                        typeFilter = null
                        scheduleSearch(immediately = true)
                    }
                }
            }
        }
    }

    private fun updateStatus(resultCount: Int) {
        val text = when {
            service.status() == IndexStatus.FAILED -> EgovBundle.message("search.status.failed")
            service.status() != IndexStatus.READY -> EgovBundle.message("search.status.building")
            searchField.text.isBlank() -> EgovBundle.message("search.status.ready", totalCount)
            // The count used to read "500 of 7,200" once the limit was hit, which says the dictionary has
            // 7,200 entries -- true but not the question -- while hiding that the list was truncated.
            resultCount >= RESULT_LIMIT -> EgovBundle.message("search.status.truncated", RESULT_LIMIT)
            else -> EgovBundle.message("search.status.results", resultCount)
        }
        statusLabel.text = text
        // Always tooltipped: the tool window is narrow enough that this line is routinely elided, and
        // the old label had no tooltip, so the information was simply lost.
        statusLabel.toolTipText = text
    }

    // ----------------------------------------------------------------- actions

    private fun insertSelected(style: NameStyle) {
        list.selectedValue?.entry?.let { insert(it, style) }
    }

    private fun copySelected(style: NameStyle) {
        list.selectedValue?.entry?.let { copy(it, style) }
    }

    /**
     * Both of these used to end in a bare `?: return`, three times over, and report nothing on success
     * either. Pressing Enter on one of the 106 domain rows -- which have no name to insert -- or with no
     * file open did exactly nothing, with no way to tell a refusal from a bug. The bundle already carried
     * a `{0} copied` string that no code referenced.
     */
    private fun copy(entry: StdEntry, style: NameStyle) {
        val text = NameSuggestions.textFor(entry, style)
        if (text == null) {
            flash(EgovBundle.message("action.error.noIdentifier"))
            return
        }
        java.awt.Toolkit.getDefaultToolkit().systemClipboard
            .setContents(StringSelection(text), null)
        settings.noteUsed(entry.stableKey)
        flash(EgovBundle.message("action.copied", text))
    }

    private fun insert(entry: StdEntry, style: NameStyle) {
        val text = NameSuggestions.textFor(entry, style)
        if (text == null) {
            flash(EgovBundle.message("action.error.noIdentifier"))
            return
        }
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        if (editor == null) {
            flash(EgovBundle.message("action.error.noEditor"))
            return
        }
        WriteCommandAction.runWriteCommandAction(project) {
            val offset = editor.caretModel.offset
            editor.document.insertString(offset, text)
            editor.caretModel.moveToOffset(offset + text.length)
        }
        settings.noteUsed(entry.stableKey)
        editor.contentComponent.requestFocusInWindow()
    }

    /**
     * Shows [message] on the status line, then restores the usual counts.
     *
     * The status line is already the panel's one persistent piece of prose, so a transient message there
     * needs no new furniture and cannot be missed the way a balloon in the corner can.
     */
    private fun flash(message: String) {
        statusLabel.text = message
        statusLabel.toolTipText = message
        flashAlarm.cancelAllRequests()
        flashAlarm.addRequest({
            if (!Disposer.isDisposed(this)) updateStatus(model.size)
        }, FLASH_MS)
    }

    /**
     * Brings the panel to the front with [query] already entered.
     *
     * Backs the editor action: the common move is reading an unfamiliar identifier in code and wanting to
     * know what it stands for, and retyping it into the tool window was the only way to ask.
     */
    fun searchFor(query: String?) {
        if (!query.isNullOrBlank()) {
            searchField.text = query
            scheduleSearch(immediately = true)
        }
        searchField.selectText()
        // The text editor, not the SearchTextField wrapper: the wrapper is a panel, and focusing it
        // leaves the caret nowhere, so the prefilled query cannot be edited without a click.
        searchField.textEditor.requestFocusInWindow()
    }

    override fun dispose() = Unit

    // ----------------------------------------------------------------- filters

    private inner class TypeFilterAction(
        private val type: EntryType?,
        text: String,
    ) : ToggleAction(text), DumbAware {

        init {
            // Required for the label to appear at all: an ActionToolbar renders icons, not text, so these
            // filters otherwise show up as four blank round buttons. Set as a presentation property rather
            // than by overriding `displayTextInToolbar()`, which is deprecated and marked for removal.
            templatePresentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
        }

        override fun isSelected(e: AnActionEvent): Boolean = !favoritesOnly && typeFilter == type

        override fun setSelected(e: AnActionEvent, state: Boolean) {
            typeFilter = type
            favoritesOnly = false
            scheduleSearch(immediately = true)
        }

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
    }

    /** Stars or unstars the selected entry, which is what fills the Starred filter. */
    private inner class ToggleFavoriteAction : DumbAwareAction(
        EgovBundle.message("action.favorite.add"),
        null,
        AllIcons.Nodes.Favorite,
    ) {
        override fun actionPerformed(e: AnActionEvent) {
            val entry = list.selectedValue?.entry ?: return
            settings.toggleFavorite(entry.stableKey)
            list.repaint()
            if (favoritesOnly) scheduleSearch(immediately = true)
        }

        override fun update(e: AnActionEvent) {
            val entry = list.selectedValue?.entry
            e.presentation.isEnabled = entry != null
            e.presentation.text = when {
                entry != null && settings.isFavorite(entry.stableKey) ->
                    EgovBundle.message("action.favorite.remove")
                else -> EgovBundle.message("action.favorite.add")
            }
        }

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
    }

    private inner class FavoritesFilterAction :
        ToggleAction(EgovBundle.message("search.filter.favorites"), null, AllIcons.Nodes.Favorite),
        DumbAware {

        override fun isSelected(e: AnActionEvent): Boolean = favoritesOnly

        override fun setSelected(e: AnActionEvent, state: Boolean) {
            favoritesOnly = state
            scheduleSearch(immediately = true)
        }

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
    }

    companion object {
        /** Also read by the settings page, which clears the stored history when recording is turned off. */
        const val HISTORY_KEY = "egovconstant.search.history"

        private const val DETAIL_PROPORTION_KEY = "egovconstant.detail.proportion"
        private const val TOOLBAR_PLACE = "EgovConstantSearchFilters"

        /** Long enough to skip intermediate keystrokes, short enough to feel immediate. */
        private const val DEBOUNCE_MS = 180

        /** How long a copy/insert message stays before the counts come back. */
        private const val FLASH_MS = 2500

        /**
         * Upper bound on displayed results.
         *
         * The old panel searched with no limit at all and paged the outcome, which meant a one-character
         * query built thousands of result objects on every keystroke.
         */
        private const val RESULT_LIMIT = 500
    }
}
