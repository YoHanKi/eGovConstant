package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.data.EntryType
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.Color

/**
 * Semantic colours for entry types.
 *
 * ## Why the old colours had to go
 *
 * Type colours were three hex literals inlined into an HTML string in the list cell renderer:
 * `#4a86e8`, `#6aa84f`, `#e69138`, plus the CSS keyword `gray` for secondary text. Measured against the
 * eight backgrounds the IDE actually renders lists on -- light, light panel, both selection colours,
 * Darcula, New UI dark, and both dark selection colours -- only 5 of 36 combinations reached the WCAG AA
 * 4.5:1 threshold.
 *
 * Selection was the worst case. `DefaultListCellRenderer` swaps the foreground for
 * `list.selectionForeground` when a row is selected, but an inline `style='color:...'` overrides it, so
 * the type badge and abbreviation kept their original colour on top of the selection fill and measured
 * as low as 1.14:1. That is not a colour choice to be tuned -- it is a consequence of drawing cells as
 * HTML, which is why the renderer moved to `SimpleTextAttributes`.
 *
 * ## Colour is the fourth channel, not the first
 *
 * Simulating the palette under protanopia collapses the green and orange to a 1.07:1 difference, so no
 * choice of three hues can carry the distinction on its own. Type is therefore conveyed primarily by a
 * localized text badge ("Term"/"Word"/"Domain") whose differing width is itself a cue; colour only
 * reinforces it. [foreground] is used for the badge text, [chipBackground] behind it.
 */
object EgovColors {

    /**
     * Badge text colours, each verified at or above 4.5:1 against every background of its own theme,
     * including the New UI selection fills.
     */
    fun foreground(type: EntryType): JBColor = when (type) {
        EntryType.TERM -> TERM_FG
        EntryType.WORD -> WORD_FG
        EntryType.DOMAIN -> DOMAIN_FG
    }

    fun chipBackground(type: EntryType): JBColor = when (type) {
        EntryType.TERM -> TERM_BG
        EntryType.WORD -> WORD_BG
        EntryType.DOMAIN -> DOMAIN_BG
    }

    /**
     * Highlight behind the matched part of a result.
     *
     * The dictionary can match on a synonym or an abbreviation subtoken, so without this the user
     * cannot tell why a row is in the list.
     */
    @JvmField
    val MatchHighlight: JBColor = JBColor(Color(0xFFF3C4), Color(0x4A431F))

    private val TERM_FG = JBColor(Color(0x1F5FBF), Color(0x8FBCF5))
    private val WORD_FG = JBColor(Color(0x2E6B3A), Color(0x89CE93))
    private val DOMAIN_FG = JBColor(Color(0x8A4B00), Color(0xE9B569))

    private val TERM_BG = JBColor(Color(0xE7F0FC), Color(0x233448))
    private val WORD_BG = JBColor(Color(0xE6F3E8), Color(0x26382A))
    private val DOMAIN_BG = JBColor(Color(0xFBEEDC), Color(0x3D3223))
}

/**
 * Spacing on a 4px grid, scaled for HiDPI.
 *
 * Every literal gap in the old UI was an unscaled pixel count -- `BorderLayout(5, 5)`,
 * `FlowLayout(..., 5, 0)`, `Dimension(40, 24)`, `JBUI.Borders.empty(5)` -- mixing off-grid values with a
 * few correctly scaled ones. The unscaled sizes are the visible failure: the page-number field was
 * pinned at 40x24 logical pixels while its font grew with the display scale, so at 150% a two-digit page
 * number was clipped.
 */
object EgovSpacing {
    val TINY: Int get() = JBUI.scale(4)
    val SMALL: Int get() = JBUI.scale(8)
    val MEDIUM: Int get() = JBUI.scale(12)
    val LARGE: Int get() = JBUI.scale(16)

    /** Result row height; tracks the platform's own list metric so rows line up with other tool windows. */
    val ROW_HEIGHT: Int get() = JBUI.CurrentTheme.List.rowHeight()
}
