package com.github.yohanki.egovconstant.data

import com.intellij.openapi.diagnostic.logger

/**
 * The dictionary shipped inside the plugin: 5,395 terms, 1,699 words and 106 domains.
 *
 * Loading is intentionally not tied to object construction. The store used to parse all three files
 * from its `init` block, and because the store was created on the first `getStatus()` call from the
 * tool window's constructor, opening the tool window parsed ~3.7MB of JSON on the event dispatch
 * thread. `PersistentStateComponent` constructors also run before `loadState`, so doing I/O there is
 * against the platform's contract regardless of cost.
 */
object BundledDictionary {

    private val log = logger<BundledDictionary>()

    private const val BASE = "/egovconstant/default"

    private val RESOURCES = listOf("$BASE/terms.json", "$BASE/words.json", "$BASE/domains.json")

    /** Parses every bundled resource. Call from a background thread. */
    fun load(): List<StdEntry> {
        val all = ArrayList<StdEntry>(8192)
        for (path in RESOURCES) {
            all += loadResource(path)
        }
        return all
    }

    private fun loadResource(path: String): List<StdEntry> = try {
        val stream = BundledDictionary::class.java.getResourceAsStream(path)
        if (stream == null) {
            log.warn("Bundled dictionary resource is missing: $path")
            emptyList()
        } else {
            val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
            val result = DictionaryJson.parse(text)
            if (result.rejected.isNotEmpty()) {
                log.warn("Skipped ${result.rejected.size} malformed entries in $path")
            }
            result.entries.map { it.copy(source = EntrySource.BUNDLED) }
        }
    } catch (e: Exception) {
        // Deliberately warn, not error. `log.error` raises an IDE "Report a Problem" notification and
        // fails tests outright; a missing or corrupt bundled resource should degrade to an empty
        // dictionary, not present itself to the user as a crash.
        log.warn("Failed to read bundled dictionary from $path", e)
        emptyList()
    }
}
