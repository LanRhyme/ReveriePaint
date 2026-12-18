/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import android.view.KeyEvent
import androidx.compose.runtime.*
import com.reverie.paint.model.*

internal class ShortcutInput {
    var threshold by mutableIntStateOf(TEMPORARY_TOOL_HOLD_MS.toInt())
    var overrides by mutableStateOf<Map<String, DragAction>>(emptyMap())
    var undo by mutableStateOf<Map<String, List<String>>?>(null)
    var compare: ((Boolean) -> Unit)? = null
    var compareCode = -1
    var key: DragKey? = null
    var code = -1
    var action = DragAction.OFF
    var paletteOpened = false
    var down = false
    var usedTool = false
    var releaseAfterUp = false
    var endDragAfterUp = false
    val pluginKeys = mutableMapOf<Int, String>()
    var pickLayer = false
    var consumingPick = false
    var sizeX = 0f
    var sizeBefore = 0.0
    var resizing = false
}

internal fun PaintViewModel.loadShortcutInput() {
    val settings = prefs()
    shortcutInput.threshold = settings.getInt("shortcut_hold_ms", 280).coerceIn(120, 600)
    shortcutInput.overrides = buildMap {
        settings.getStringSet("shortcut_drag_actions", emptySet()).orEmpty().forEach { item ->
            val action = DragAction.entries.find { it.name == item.substringAfterLast(':') } ?: return@forEach
            put(item.substringBeforeLast(':'), action)
        }
    }
}

internal fun PaintViewModel.saveShortcutInput() {
    val input = shortcutInput
    prefs().edit().putInt("shortcut_hold_ms", input.threshold).putStringSet(
        "shortcut_drag_actions", input.overrides.map { (key, value) -> "$key:${value.name}" }.toSet(),
    ).apply()
}

internal fun PaintViewModel.commitBindings(next: Map<String, List<String>>) {
    if (next == shortcutBindings) return
    shortcutInput.undo = shortcutBindings
    shortcutBindings = next
    saveShortcuts()
}

internal fun PaintViewModel.endShortcutDrag() {
    val input = shortcutInput
    if (input.down) {
        input.endDragAfterUp = true
        return
    }
    when (input.action) {
        DragAction.PAN -> setPanHoldSource(ViewHoldSource.KEYBOARD, false)
        DragAction.ROTATE -> setRotateHoldSource(ViewHoldSource.KEYBOARD, false)
        DragAction.PALETTE -> if (input.paletteOpened && quickColorWindowOpen && quickColorEphemeral) toggleQuickColor()
        else -> Unit
    }
    input.paletteOpened = false
    input.key = null
    input.code = -1
    input.action = DragAction.OFF
    input.endDragAfterUp = false
}

internal fun PaintViewModel.releaseShortcutInput(event: KeyEvent): Boolean {
    val input = shortcutInput
    val code = event.keyCode
    if (input.compareCode == code) {
        input.compareCode = -1
        input.compare?.invoke(false)
        return true
    }
    val key = input.key ?: return false
    val part = when (code) {
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> "CTRL"
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> "ALT"
        else -> null
    }
    if (code != input.code && (part == null || !key.normalized.contains(part))) return false
    endShortcutDrag()
    return true
}

internal fun PaintViewModel.beginShortcutDrag(event: KeyEvent, keyStr: String): Boolean {
    val input = shortcutInput
    val key = when (event.keyCode) {
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT ->
            if (event.isCtrlPressed || event.isMetaPressed) DragKey.SIZE else DragKey.ALT
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT -> if (event.isAltPressed) DragKey.SIZE else null
        else -> DragKey.forKey(keyStr)
    }
    if (input.key == DragKey.ALT && key != DragKey.ALT && !input.down) endShortcutDrag()
    if (key == null || event.isShiftPressed) return false
    if (input.key == key) return true
    if (input.down || input.key != null || event.repeatCount > 0 || shortcutInput.compare != null) return false
    // Explicit bindings (including imported schemes) take precedence over suggested gestures.
    if (findShortcutDefinitionForKey(shortcutBindings, key.key) != null) return false
    val action = key.resolve(input.overrides, currentToolId)
    when (action) {
        DragAction.OFF -> return false
        DragAction.PAN -> setPanHoldSource(ViewHoldSource.KEYBOARD, true)
        DragAction.ROTATE -> setRotateHoldSource(ViewHoldSource.KEYBOARD, true)
        DragAction.PALETTE -> if (!quickColorWindowOpen) {
            toggleQuickColor(atPointer = true, ephemeral = true)
            input.paletteOpened = true
        }
        else -> Unit
    }
    input.action = action
    input.key = key
    input.code = event.keyCode
    return true
}
