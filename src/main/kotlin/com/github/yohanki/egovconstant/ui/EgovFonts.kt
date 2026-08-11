package com.github.yohanki.egovconstant.ui

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.util.ui.JBFont
import java.awt.Font

/**
 * The monospaced font this plugin's own components draw code with.
 *
 * ## Why this is not just the editor font
 *
 * The import panel and the detail pane both asked the colour scheme for `EditorFontType.PLAIN` and set
 * it on a Swing component directly. In the editor that font is only a starting point: the platform runs
 * every glyph through its own fallback chain (`FontFallbackIterator`), so a Korean syllable in a file
 * renders from a system font even though the configured editor font -- JetBrains Mono, the default, and
 * every other coding font in common use -- contains no Hangul at all.
 *
 * A plain `JTextArea` has no such chain. Handing it a physical font that lacks the glyph produces the
 * missing-glyph box, which is what the example JSON showed: the six Korean values in it came out as
 * rows of squares while the rest of the panel, drawn in the UI font, was fine.
 *
 * So the font is chosen by asking whether it can actually draw the text in question. The logical
 * `Monospaced` family is the fallback because the JDK maps it to a *composite* font -- a chain of
 * physical fonts including the platform's Korean one -- so it is monospaced where it can be and legible
 * everywhere else. The label font is the last resort: it is what the rest of the IDE's UI already draws
 * Korean with, so it is guaranteed to work even if it is proportional.
 */
object EgovFonts {

    /**
     * A Hangul syllable to test a font against: U+AC00, the first of the block.
     *
     * Spelled as a code point rather than as a literal so this file stays pure ASCII, matching
     * [com.github.yohanki.egovconstant.index.Hangul] and the JSON reader.
     */
    private val HANGUL_PROBE = Char(0xAC00)

    /**
     * Monospaced where possible, and able to draw Korean in every case.
     *
     * Read per call rather than cached: the user can change the editor font, and the IDE's font settings
     * take effect on open components without recreating them.
     */
    fun code(): Font {
        val editorFont = EditorColorsManager.getInstance().globalScheme.getFont(EditorFontType.PLAIN)
        if (editorFont.canDisplay(HANGUL_PROBE)) return editorFont

        val monospaced = Font(Font.MONOSPACED, editorFont.style, editorFont.size)
        if (monospaced.canDisplay(HANGUL_PROBE)) return monospaced

        return JBFont.label().deriveFont(editorFont.size.toFloat())
    }
}
