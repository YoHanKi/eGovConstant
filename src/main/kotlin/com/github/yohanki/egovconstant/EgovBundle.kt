package com.github.yohanki.egovconstant

import com.intellij.DynamicBundle
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.NonNls
import org.jetbrains.annotations.PropertyKey

@NonNls
private const val BUNDLE = "messages.EgovBundle"

/**
 * Message bundle for every user-visible string.
 *
 * The project shipped with the template's `MyBundle` and never called it once: its three keys were
 * `projectService`, `randomLabel` and `shuffle`, while some forty UI strings were hardcoded Korean
 * spread across the panels, the service layer and the rename intention -- with a handful left in
 * English, so the plugin was bilingual by accident and unusable in either language.
 *
 * English is the default bundle and Korean is the `_ko` override, matching how the IDE itself ships.
 */
object EgovBundle : DynamicBundle(BUNDLE) {

    @Nls
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String =
        getMessage(key, *params)

    /**
     * Whether the resolved bundle is the English one.
     *
     * Used to pick between an entry's Korean and English description. Read from the bundle itself
     * rather than from the JVM locale, so it always agrees with the language the rest of the UI is
     * actually rendering in.
     */
    fun isEnglish(): Boolean = message("locale.tag") == "en"
}
