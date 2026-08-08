package com.github.yohanki.egovconstant.ui

import com.intellij.openapi.util.IconLoader
import com.intellij.util.ui.EmptyIcon
import javax.swing.Icon

/**
 * Icon constants.
 *
 * Loading is centralized so no caller can end up with a `null` icon. The completion contributor used to
 * call `IconLoader.getIcon` itself inside a `try`/`catch` that returned `null` on failure, and skipped
 * `withIcon` in that case -- which shifts a lookup item's text indentation, so a single failure made
 * some rows in the popup misalign against the others.
 *
 * Light and dark variants are resolved by the platform through the `_dark` suffix; only the light path
 * is named here.
 */
object EgovIcons {

    /** 13x13, for the tool window stripe. */
    @JvmField
    val ToolWindow: Icon = load("/icons/egovToolWindow.svg")

    /** 16x16, for lookup elements and toolbar actions. */
    @JvmField
    val Entry: Icon = load("/icons/egovAction.svg")

    private fun load(path: String): Icon =
        try {
            IconLoader.getIcon(path, EgovIcons::class.java)
        } catch (e: Exception) {
            EmptyIcon.ICON_16
        }
}
