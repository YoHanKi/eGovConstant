package com.github.yohanki.egovconstant.data

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SettingsCategory
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

/**
 * Reads the pre-2.0 project-level state so it can be carried into the application-level store.
 *
 * Registered under the old component name and storage file on purpose: that is what makes the platform
 * hand us the `.idea/eGovConstant.xml` an existing user already has. Without this, moving the store to
 * application level would silently orphan every dictionary anyone had imported.
 *
 * The class is write-capable only so the migration can empty it; nothing else should use it.
 */
@Service(Service.Level.PROJECT)
@State(
    name = "com.github.yohanki.egovconstant.data.CanonicalStore",
    storages = [Storage("eGovConstant.xml")],
    category = SettingsCategory.TOOLS,
)
class LegacyProjectDictionaryStore : PersistentStateComponent<LegacyProjectDictionaryStore.LegacyState> {

    /** Mirrors the 1.x `CanonicalStore.State` shape field for field. */
    class LegacyState() {
        @JvmField var userEntries: MutableList<StdEntryState> = mutableListOf()
        @JvmField var useCustomOnly: Boolean = false
        @JvmField var completionEnabled: Boolean = true
        @JvmField var completionCount: Int = 40

        /** Set once this project's data has been moved, so the move happens exactly once. */
        @JvmField var migratedToApplication: Boolean = false
    }

    private var myState = LegacyState()

    override fun getState(): LegacyState = myState

    override fun loadState(state: LegacyState) {
        myState = state
    }

    fun pendingEntries(): List<StdEntry> =
        if (myState.migratedToApplication) emptyList()
        else myState.userEntries.map { it.toEntry() }

    fun legacySettings(): Triple<Boolean, Boolean, Int>? =
        if (myState.migratedToApplication) null
        else Triple(myState.useCustomOnly, myState.completionEnabled, myState.completionCount)

    fun markMigrated() {
        myState.userEntries = mutableListOf()
        myState.migratedToApplication = true
    }
}

/**
 * Moves a project's 1.x dictionary and preferences to the application level on first open.
 *
 * Runs after startup on a background dispatcher, so nothing here touches the UI thread. Importing also
 * forces the bundled dataset to load, which is precisely the work that must stay off the EDT.
 */
class EgovLegacyMigrationActivity : ProjectActivity {

    private val log = logger<EgovLegacyMigrationActivity>()

    override suspend fun execute(project: Project) {
        val legacy = project.getService(LegacyProjectDictionaryStore::class.java) ?: return
        val entries = legacy.pendingEntries()
        val settingsToCarry = legacy.legacySettings()
        if (entries.isEmpty() && settingsToCarry == null) return

        try {
            if (entries.isNotEmpty()) {
                EgovDictionaryStore.getInstance().adoptMigrated(entries, System.currentTimeMillis())
                log.info("Migrated ${entries.size} imported eGovConstant entries to application settings")
            }

            // Only adopt old preferences while the application-level ones are untouched, so the first
            // migrated project does not override a choice the user already made globally.
            settingsToCarry?.let { (useCustomOnly, completionEnabled, completionCount) ->
                val settings = EgovSettings.getInstance()
                if (!settings.state.useCustomOnly && useCustomOnly) settings.useCustomOnly = true
                if (settings.state.completionEnabled && !completionEnabled) {
                    settings.completionEnabled = false
                }
                if (settings.completionCount == EgovSettings.DEFAULT_COMPLETION_COUNT &&
                    completionCount != EgovSettings.DEFAULT_COMPLETION_COUNT
                ) {
                    settings.completionCount = completionCount
                }
            }

            legacy.markMigrated()
        } catch (e: Throwable) {
            // Leave the legacy state untouched so the next open retries rather than losing the data.
            log.warn("Failed to migrate legacy eGovConstant project data", e)
        }
    }
}
