package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.naming.NameStyle
import com.github.yohanki.egovconstant.naming.NameSuggestions
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import javax.swing.JList

/**
 * Draws one search result.
 *
 * Replaces a `DefaultListCellRenderer` that built an HTML string per row with inline `style='color:...'`
 * declarations. That had three defects at once: the colours were theme-blind, the HTML was never escaped
 * so an imported entry containing `<` or `&` corrupted the row, and -- worst -- the inline colour
 * overrode `list.selectionForeground`, so a selected row kept its original type colour on top of the
 * selection fill and measured 1.14:1 contrast.
 *
 * Ordering puts the generated identifier ahead of the Korean term on purpose. The identifier is what gets
 * inserted, and the old row never showed it: it rendered the raw type name, the Korean term and the
 * abbreviation - 1회섭취참고량명 (RAFOS_NM) - while inserting `rafosNm`, so the user could not see what they
 * were about to get.
 */
class EgovResultRenderer(
    private val styleProvider: () -> NameStyle,
    private val queryProvider: () -> String,
    private val isFavorite: (String) -> Boolean,
) : ColoredListCellRenderer<DictionaryIndex.Ranked>() {

    override fun customizeCellRenderer(
        list: JList<out DictionaryIndex.Ranked>,
        value: DictionaryIndex.Ranked?,
        index: Int,
        selected: Boolean,
        hasFocus: Boolean,
    ) {
        val entry = value?.entry ?: return
        icon = EgovIcons.Entry

        // A selected row drops every custom colour and uses the platform's selection foreground. Type
        // stays distinguishable because the badge is localized words of differing width
        // ("Term"/"Word"/"Domain") rather than a colour -- which is also what keeps it readable for
        // red-green colour blindness, where this palette's green and orange differ by only 1.07:1.
        val typeAttributes = if (selected) {
            SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
        } else {
            SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, EgovColors.foreground(entry.type))
        }
        append(EgovPresentation.typeLabel(entry.type), typeAttributes)
        append("  ")

        if (isFavorite(entry.stableKey)) append("★ ", SimpleTextAttributes.REGULAR_ATTRIBUTES)

        val query = queryProvider()

        NameSuggestions.textFor(entry, styleProvider())?.let { identifier ->
            appendHighlighted(identifier, query, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES, selected)
            append("  ")
        }

        appendHighlighted(entry.koName, query, SimpleTextAttributes.REGULAR_ATTRIBUTES, selected)

        EgovPresentation.dataType(entry)?.let {
            append("  $it", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }
    }

    /**
     * Appends [text], tinting the part that matched [query].
     *
     * Highlighting is done here rather than through `SpeedSearchUtil`, which only produces anything when
     * a speed-search component is installed and silently renders plain text otherwise. The dictionary can
     * match on a synonym or an abbreviation subtoken, so showing why a row is present is worth the few
     * lines.
     *
     * The comparison is case-insensitive and ignores separators, matching how the index normalizes, so
     * typing `user_id` still highlights inside `userId`. That is [EgovMatchRange]'s job; it used to be a
     * plain `indexOf`, which meant a query the index had matched on frequently highlighted nothing.
     */
    private fun appendHighlighted(
        text: String,
        query: String,
        attributes: SimpleTextAttributes,
        selected: Boolean,
    ) {
        val matched = if (selected) null else EgovMatchRange.of(text, query)
        if (matched == null) {
            append(text, attributes)
            return
        }
        val highlight = SimpleTextAttributes(
            EgovColors.MatchHighlight,
            attributes.fgColor,
            null,
            attributes.style,
        )
        if (matched.first > 0) append(text.substring(0, matched.first), attributes)
        append(text.substring(matched.first, matched.last + 1), highlight)
        append(text.substring(matched.last + 1), attributes)
    }
}
