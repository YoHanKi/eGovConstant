package com.github.yohanki.egovconstant.data

import com.github.yohanki.egovconstant.naming.NameStyle
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SettingsCategory
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service

/**
 * User preferences, stored once for the IDE rather than once per project.
 *
 * These were previously fields on the project-level dictionary store, which meant "enable completion"
 * and "suggestion count" had to be set again in every project, and they were written into
 * `.idea/eGovConstant.xml` and committed to version control alongside the team's project files.
 * They are IDE preferences, so they now roam with the user's settings.
 *
 * Extends [SimplePersistentStateComponent] so that assigning a property marks the component modified
 * and the platform schedules a save. The old code mutated `store.state` directly from callers and
 * relied on the periodic settings flush noticing.
 */
@Service(Service.Level.APP)
@State(
    name = "EgovConstantSettings",
    storages = [Storage(value = "egovconstant.xml", roamingType = RoamingType.DEFAULT)],
    category = SettingsCategory.TOOLS,
)
class EgovSettings : SimplePersistentStateComponent<EgovSettings.EgovState>(EgovState()) {

    class EgovState : BaseState() {
        /** Ignore the bundled dataset and use only imported entries. */
        var useCustomOnly: Boolean by property(false)

        var completionEnabled: Boolean by property(true)

        var completionCount: Int by property(DEFAULT_COMPLETION_COUNT)

        /**
         * Whether dictionary suggestions outrank the IDE's own completion proposals.
         *
         * Defaults to `false`, which reverses 1.6.2's behaviour. That release boosted dictionary
         * entries with a priority derived from the raw relevance score -- up to several thousand,
         * against the 0-100 range the platform's own variable and field proposals occupy -- so a
         * standard term always sorted above the local variable the user was actually reaching for.
         * Preferring an unrelated dictionary entry over a symbol that exists in scope is a bad
         * default, so it is now opt-in.
         */
        var boostAboveIdeSuggestions: Boolean by property(false)

        /** Spelling used by the toolbar insert action and the completion popup. */
        var defaultStyle: NameStyle by enum(NameStyle.CAMEL)

        /** Remember search input across sessions in the tool window. */
        var rememberSearchHistory: Boolean by property(true)

        /** Stable keys of starred entries, most recently added last. */
        var favorites: MutableList<String> by list()

        /** Stable keys of recently inserted entries, used as a small ranking boost. */
        var recentlyUsed: MutableList<String> by list()
    }

    var useCustomOnly: Boolean
        get() = state.useCustomOnly
        set(value) { state.useCustomOnly = value }

    var completionEnabled: Boolean
        get() = state.completionEnabled
        set(value) { state.completionEnabled = value }

    var completionCount: Int
        get() = state.completionCount.coerceIn(MIN_COMPLETION_COUNT, MAX_COMPLETION_COUNT)
        set(value) { state.completionCount = value.coerceIn(MIN_COMPLETION_COUNT, MAX_COMPLETION_COUNT) }

    var boostAboveIdeSuggestions: Boolean
        get() = state.boostAboveIdeSuggestions
        set(value) { state.boostAboveIdeSuggestions = value }

    var defaultStyle: NameStyle
        get() = state.defaultStyle
        set(value) { state.defaultStyle = value }

    var rememberSearchHistory: Boolean
        get() = state.rememberSearchHistory
        set(value) { state.rememberSearchHistory = value }

    fun isFavorite(stableKey: String): Boolean = stableKey in state.favorites

    fun toggleFavorite(stableKey: String): Boolean {
        val added = if (state.favorites.remove(stableKey)) false else {
            state.favorites.add(stableKey)
            true
        }
        state.intIncrementModificationCount()
        return added
    }

    fun favorites(): List<String> = state.favorites.toList()

    /** Records a use, newest first, so the ranking boost reflects recent behaviour. */
    fun noteUsed(stableKey: String) {
        with(state.recentlyUsed) {
            remove(stableKey)
            add(0, stableKey)
            while (size > RECENT_LIMIT) removeAt(size - 1)
        }
        state.intIncrementModificationCount()
    }

    fun recentlyUsed(): List<String> = state.recentlyUsed.toList()

    fun clearRecentlyUsed() {
        state.recentlyUsed.clear()
        state.intIncrementModificationCount()
    }

    companion object {
        const val DEFAULT_COMPLETION_COUNT = 20
        const val MIN_COMPLETION_COUNT = 5
        const val MAX_COMPLETION_COUNT = 100
        private const val RECENT_LIMIT = 50

        /** Counts offered in the settings UI. */
        val COMPLETION_COUNT_CHOICES = listOf(5, 10, 20, 40)

        fun getInstance(): EgovSettings = service()
    }
}
