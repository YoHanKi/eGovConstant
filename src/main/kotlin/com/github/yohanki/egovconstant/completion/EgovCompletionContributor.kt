package com.github.yohanki.egovconstant.completion

import com.github.yohanki.egovconstant.data.EgovSettings
import com.github.yohanki.egovconstant.data.StdEntry
import com.github.yohanki.egovconstant.index.DictionaryIndex
import com.github.yohanki.egovconstant.lang.EgovLanguageSupport
import com.github.yohanki.egovconstant.naming.NameStyle
import com.github.yohanki.egovconstant.naming.NameSuggestions
import com.github.yohanki.egovconstant.service.DictionaryService
import com.github.yohanki.egovconstant.ui.EgovIcons
import com.github.yohanki.egovconstant.ui.EgovPresentation
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAware

/**
 * Suggests standard names while a variable is being declared.
 *
 * Registered per language from the optional descriptors, and delegates the "is this a declaration"
 * question to [EgovLanguageSupport] so the core carries no language PSI.
 *
 * [DumbAware] because nothing here consults an IDE index. The dictionary index is this plugin's own
 * structure, built from bundled JSON on a background thread, and the declaration check reads only local
 * PSI. Without the marker the platform filters this contributor out for the whole of indexing, so the
 * feature simply vanished on every project open and after every large VCS update.
 */
class EgovCompletionContributor : CompletionContributor(), DumbAware {

    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        // Only basic completion. Smart completion (Ctrl+Shift+Space) is asking for expressions of a
        // known type, and injecting name suggestions there was pure noise.
        if (parameters.completionType != CompletionType.BASIC) return

        val settings = EgovSettings.getInstance()
        if (!settings.completionEnabled) return

        val position = parameters.position
        val support = EgovLanguageSupport.forElement(position) ?: return

        val isDeclaration = try {
            support.isDeclarationName(position)
        } catch (e: ProcessCanceledException) {
            // Rethrowing is mandatory. The previous `catch (e: Throwable) { false }` swallowed it, which
            // breaks platform cancellation and fills the log with "PCE must be rethrown".
            throw e
        } catch (e: Throwable) {
            false
        }
        if (!isDeclaration) return

        val service = DictionaryService.getInstance()
        val index = service.indexIfReady()
        if (index == null) {
            // The dictionary is still loading on a background thread. Ask to be re-invoked rather than
            // building the index here -- doing that on this thread is what used to freeze the IDE.
            result.restartCompletionOnAnyPrefixChange()
            return
        }

        // Mandatory, not an optimization. Without a restart condition the platform keeps the elements
        // already in the popup and merely re-filters them against the longer prefix -- which is correct
        // for a contributor whose result set only ever shrinks as the user types, and wrong for this one.
        // `CompletionSearchStrategy` runs a *different search* per prefix: at `hs` it replaces the whole
        // word, and at `hsN` it recognizes the capital as a boundary and appends, producing `hsNm`. That
        // element was never in the `hs` result set, so filtering could not surface it. Typing `hs` and
        // then `N` therefore showed nothing, while typing `hsN` outright worked -- and the strategy's own
        // unit tests passed throughout, because they call the strategy directly.
        result.restartCompletionOnAnyPrefixChange()

        val style = support.preferredStyle ?: settings.defaultStyle
        val prefix = result.prefixMatcher.prefix
        val limit = settings.completionCount

        val suggestions = if (prefix.isEmpty()) {
            recentSuggestions(index, style, limit)
        } else {
            CompletionSearchStrategy.suggest(index, prefix, style, limit) {
                ProgressManager.checkCanceled()
            }
        }

        for (suggestion in suggestions) {
            result.addElement(toLookupElement(suggestion, settings))
        }
    }

    /**
     * With no prefix typed there is nothing to rank on, so offer what the user reached for recently.
     *
     * 1.6.2 made suggestions appear immediately after `val ` with an empty prefix; against 7,200 entries
     * and no query, that produced an arbitrary list. Recency is real signal.
     */
    private fun recentSuggestions(
        index: DictionaryIndex,
        style: NameStyle,
        limit: Int,
    ): List<CompletionSearchStrategy.Suggestion> {
        val recent = EgovSettings.getInstance().recentlyUsed()
        if (recent.isEmpty()) return emptyList()
        // Resolved by key so this stays O(recent) rather than ranking the whole dictionary.
        return index.resolveAll(recent.take(limit)).mapIndexedNotNull { position, entry ->
            val text = NameSuggestions.textFor(entry, style) ?: return@mapIndexedNotNull null
            CompletionSearchStrategy.Suggestion(
                ranked = DictionaryIndex.Ranked(entry, limit - position),
                mode = CompletionSearchStrategy.Mode.REPLACE,
                insertText = text,
            )
        }
    }

    private fun toLookupElement(
        suggestion: CompletionSearchStrategy.Suggestion,
        settings: EgovSettings,
    ): LookupElement {
        val entry = suggestion.ranked.entry
        val insertText = suggestion.insertText

        val builder = LookupElementBuilder.create(entry.stableKey, insertText)
            .withIcon(EgovIcons.Entry)
            // Presentable text must equal what gets inserted. It used to show `suggestion` while
            // inserting the prefix-preserved form, so the popup advertised `apiNm` and typed `userm`.
            .withPresentableText(insertText)
            .withTailText("  ${entry.koName}", true)
            .withTypeText(EgovPresentation.completionTypeText(entry), true)
            .withLookupStrings(lookupStrings(entry, insertText))
            .withInsertHandler { context: InsertionContext, _ ->
                EgovSettings.getInstance().noteUsed(entry.stableKey)
                context.commitDocument()
            }

        return PrioritizedLookupElement.withPriority(builder, priorityOf(suggestion.ranked, settings))
    }

    /**
     * Strings the IDE's prefix matcher may match against.
     *
     * The inserted text must be first: it is the one guaranteed to start with what the user typed. The
     * abbreviation and Korean name let the same entry be reached by typing `USER_` or 한글.
     */
    private fun lookupStrings(entry: StdEntry, insertText: String): List<String> {
        val variants = NameSuggestions.variantsFor(entry)
        return (
            listOf(insertText) +
                listOfNotNull(variants?.camel, variants?.pascal, variants?.snake, variants?.constant) +
                listOfNotNull(entry.enAbbr, entry.koName)
            ).filter { it.isNotBlank() }.distinct()
    }

    /**
     * Priority relative to the IDE's own proposals.
     *
     * 1.6.2 set this to `1000 + rawScore`, and the raw score reached several thousand, so dictionary
     * entries sat thousands of points above the platform's variable and field proposals, which occupy
     * roughly 0-100. A term from the dictionary therefore always outranked a variable that actually
     * existed in scope, and Enter would take it. The offset is now bounded and, by default, negative.
     */
    private fun priorityOf(hit: DictionaryIndex.Ranked, settings: EgovSettings): Double {
        val normalized = (hit.score / 10_000.0).coerceIn(0.0, 2.0)
        val base = if (settings.boostAboveIdeSuggestions) ABOVE_IDE_BASE else BELOW_IDE_BASE
        return base + normalized
    }

    private companion object {
        private const val ABOVE_IDE_BASE = 100.0
        private const val BELOW_IDE_BASE = -100.0
    }
}
