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

/**
 * Suggests standard names while a variable is being declared.
 *
 * Registered per language from the optional descriptors, and delegates the "is this a declaration"
 * question to [EgovLanguageSupport] so the core carries no language PSI.
 */
class EgovCompletionContributor : CompletionContributor() {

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

        val style = support.preferredStyle ?: settings.defaultStyle
        val prefix = result.prefixMatcher.prefix
        val limit = settings.completionCount

        val ranked = if (prefix.isEmpty()) recentSuggestions(index, limit) else search(index, prefix, limit)
        if (ranked.isEmpty()) return

        val seen = HashSet<String>(ranked.size)
        for (hit in ranked) {
            val element = toLookupElement(hit, prefix, style, settings) ?: continue
            // The two-pass search below can return the same entry twice; without this the popup showed
            // duplicate rows that were identical in every visible respect.
            if (!seen.add(hit.entry.stableKey)) continue
            result.addElement(element)
        }
    }

    /**
     * Searches the dictionary, additionally matching the tail after the last capital.
     *
     * Typing `userAccountN` should find entries for the trailing `N`, not just for the whole string.
     */
    private fun search(
        index: DictionaryIndex,
        prefix: String,
        limit: Int,
    ): List<DictionaryIndex.Ranked> {
        val boundary = prefix.indexOfLast { it.isUpperCase() }
        val whole = index.search(DictionaryIndex.Query(text = prefix), limit)
        if (boundary <= 0) return whole

        val tail = prefix.substring(boundary)
        val tailHits = index.search(DictionaryIndex.Query(text = tail), limit)
        // Tail matches are the more specific intent, so they lead. De-duplication happens at insertion.
        return tailHits + whole
    }

    /**
     * With no prefix typed there is nothing to rank on, so offer what the user reached for recently.
     *
     * 1.6.2 made suggestions appear immediately after `val ` with an empty prefix; against 7,200 entries
     * and no query, that produced an arbitrary list. Recency is real signal.
     */
    private fun recentSuggestions(index: DictionaryIndex, limit: Int): List<DictionaryIndex.Ranked> {
        val recent = EgovSettings.getInstance().recentlyUsed()
        if (recent.isEmpty()) return emptyList()
        // Resolved by key so this stays O(recent) rather than ranking the whole dictionary.
        return index.resolveAll(recent.take(limit))
            .mapIndexed { position, entry -> DictionaryIndex.Ranked(entry, limit - position) }
    }

    private fun toLookupElement(
        hit: DictionaryIndex.Ranked,
        prefix: String,
        style: NameStyle,
        settings: EgovSettings,
    ): LookupElement? {
        val entry = hit.entry
        val variants = NameSuggestions.variantsFor(entry) ?: return null
        val suggestion = variants.forStyle(style)
        val insertText = NameSuggestions.applyToPrefix(prefix, suggestion)

        val builder = LookupElementBuilder.create(entry.stableKey, insertText)
            .withIcon(EgovIcons.Entry)
            // Presentable text must equal what gets inserted. It used to show `suggestion` while
            // inserting the prefix-preserved form, so the popup advertised `apiNm` and typed `userm`.
            .withPresentableText(insertText)
            .withTailText("  ${entry.koName}", true)
            .withTypeText(EgovPresentation.dataType(entry) ?: entry.enName, true)
            .withLookupStrings(lookupStrings(entry, variants.camel, variants.pascal, variants.snake))
            .withInsertHandler { context: InsertionContext, _ ->
                EgovSettings.getInstance().noteUsed(entry.stableKey)
                context.commitDocument()
            }

        return PrioritizedLookupElement.withPriority(builder, priorityOf(hit, settings))
    }

    private fun lookupStrings(entry: StdEntry, vararg names: String): List<String> =
        (names.toList() + listOfNotNull(entry.enAbbr, entry.koName)).filter { it.isNotBlank() }.distinct()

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
