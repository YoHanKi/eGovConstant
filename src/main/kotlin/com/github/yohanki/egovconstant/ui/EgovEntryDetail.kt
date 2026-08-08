package com.github.yohanki.egovconstant.ui

import com.github.yohanki.egovconstant.EgovBundle
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.naming.NameStyle
import com.github.yohanki.egovconstant.naming.NameSuggestions
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil

/**
 * Builds the detail view for one entry.
 *
 * Replaces a `JEditorPane` fed a hand-built HTML string. That version hardcoded
 * `font-family: sans-serif; font-size: 11pt`, so it ignored the IDE's font settings and display scaling;
 * captured its background colour once at construction; injected `description` -- user-imported text --
 * without escaping; and printed the literal `-` placeholder that 6,379 synonym fields and 3,209
 * allowed-value fields carry, producing rows reading "Synonyms: -".
 *
 * The headline feature here is the four spellings. `NameGenerator` has always produced camel, snake and
 * Pascal forms, and every caller used only the camel one and discarded the rest.
 */
object EgovEntryDetail {

    fun build(
        entry: StdEntry,
        onCopy: (NameStyle) -> Unit,
        onInsert: (NameStyle) -> Unit,
    ): DialogPanel {
        val variants = NameSuggestions.variantsFor(entry)

        return panel {
            row {
                label(EgovPresentation.typeLabel(entry.type)).applyToComponent {
                    foreground = EgovColors.foreground(entry.type)
                    font = font.deriveFont(font.style or java.awt.Font.BOLD)
                }
                label(entry.koName).applyToComponent { font = JBFont.label().asBold() }
                entry.enAbbr?.let { abbr ->
                    label(abbr).applyToComponent { foreground = UIUtil.getInactiveTextColor() }
                }
            }

            if (variants != null) {
                group(EgovBundle.message("detail.variants")) {
                    for (style in NameStyle.entries) {
                        row(EgovPresentation.styleLabel(style)) {
                            label(variants.forStyle(style))
                                .resizableColumn()
                                .align(AlignX.LEFT)
                                .applyToComponent { font = editorFont() }
                            button(EgovBundle.message("action.copy")) { onCopy(style) }
                            button(EgovBundle.message("action.insert")) { onInsert(style) }
                        }
                    }
                }
            } else {
                row {
                    // Honest about the 106 domain entries that carry no Latin surface, instead of
                    // silently offering a Korean identifier as the old fallback did.
                    comment(EgovBundle.message("detail.noIdentifier"))
                }
            }

            EgovPresentation.description(entry)?.let { description ->
                row(EgovBundle.message("detail.description")) {
                    // `text` escapes its argument, unlike the raw HTML concatenation it replaces.
                    text(description)
                }
            }

            entry.synonyms.takeIf { it.isNotEmpty() }?.let { synonyms ->
                row(EgovBundle.message("detail.synonyms")) { label(synonyms.joinToString(", ")) }
            }

            entry.domainName?.let { row(EgovBundle.message("detail.domain")) { label(it) } }
            EgovPresentation.dataType(entry)?.let {
                row(EgovBundle.message("detail.dataType")) { label(it) }
            }
            entry.unit?.let { row(EgovBundle.message("detail.unit")) { label(it) } }
            entry.allowedValues?.let {
                row(EgovBundle.message("detail.allowedValues")) { label(it) }
            }

            row(EgovBundle.message("detail.source")) {
                label(EgovPresentation.sourceLabel(entry.source))
                    .applyToComponent { foreground = UIUtil.getInactiveTextColor() }
            }
        }.apply {
            border = JBUI.Borders.empty(EgovSpacing.SMALL)
        }
    }

    /** Identifiers are rendered in the editor font so they read as code, not as UI text. */
    private fun editorFont() =
        EditorColorsManager.getInstance().globalScheme.getFont(EditorFontType.PLAIN)
}
