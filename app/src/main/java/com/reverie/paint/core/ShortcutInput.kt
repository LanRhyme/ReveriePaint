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
    val drag = ShortcutDragState()
    // Last action applied to the view hold sources and the ephemeral palette.
    var action = DragAction.OFF
    var paletteOpened = false
    var down by drag::inContact
    var toolHold: ShortcutToolHold? = null
    val pluginKeys = mutableMapOf<Int, String>()
    var pickLayer = false
    var consumingPick = false
    var sizeX = 0f
    var sizeBefore = 0.0
    var resizing = false

    fun holdsToolKey(code: Int) = toolHold?.keyCode == code

    /** Record the first key-up immediately. A stroke can finish much later. */
    fun releaseTool(now: Long, nativeTime: Long?, force: Boolean): ShortcutToolHold? {
        val hold = toolHold ?: return null
        hold.press.release(now, nativeTime)
        if (down && !force) return null
        toolHold = null
        return hold.takeIf { it.press.shouldRestore(threshold, force) }
    }
}

/** A plugin selection needs both the common tool ID and the specific plugin's key. */
internal class ShortcutToolHold(
    val keyCode: Int,
    val toolId: String,
    val pluginKey: String?,
    val baseToolId: String,
    val basePluginKey: String?,
    val press: TemporaryToolPress,
) {
    fun matches(currentId: String, activePluginKey: String?) =
        toolId == currentId && (pluginKey == null || pluginKey == activePluginKey)
}

internal fun PaintViewModel.loadShortcutInput() {
    val settings = prefs()
    shortcutInput.threshold = settings.getInt("shortcut_hold_ms", TEMPORARY_TOOL_HOLD_MS.toInt())
        .coerceIn(ShortcutBehavior.holdRange)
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

private fun KeyEvent.dragButton(): DragButton? = when (keyCode) {
    KeyEvent.KEYCODE_CTRL_LEFT -> DragButton.CTRL_LEFT
    KeyEvent.KEYCODE_CTRL_RIGHT -> DragButton.CTRL_RIGHT
    KeyEvent.KEYCODE_META_LEFT -> DragButton.META_LEFT
    KeyEvent.KEYCODE_META_RIGHT -> DragButton.META_RIGHT
    KeyEvent.KEYCODE_ALT_LEFT -> DragButton.ALT_LEFT
    KeyEvent.KEYCODE_ALT_RIGHT -> DragButton.ALT_RIGHT
    KeyEvent.KEYCODE_SPACE -> DragButton.SPACE
    KeyEvent.KEYCODE_R -> DragButton.R
    KeyEvent.KEYCODE_Q -> DragButton.Q
    else -> null
}

private fun PaintViewModel.resolveDragAction(key: DragKey): DragAction? {
    if (shortcutInput.compare != null || isCanvasAdjustActive) return null
    return key.availableAction(shortcutBindings, shortcutInput.overrides, currentToolId)
}

internal fun PaintViewModel.syncShortcutDrag() {
    val input = shortcutInput
    val action = input.drag.action
    if (action == input.action) return
    when (input.action) {
        DragAction.PAN -> setPanHoldSource(ViewHoldSource.KEYBOARD, false)
        DragAction.ROTATE -> setRotateHoldSource(ViewHoldSource.KEYBOARD, false)
        DragAction.PALETTE -> if (input.paletteOpened && quickColorWindowOpen && quickColorEphemeral) toggleQuickColor()
        else -> Unit
    }
    input.paletteOpened = false
    input.action = action
    when (action) {
        DragAction.PAN -> setPanHoldSource(ViewHoldSource.KEYBOARD, true)
        DragAction.ROTATE -> setRotateHoldSource(ViewHoldSource.KEYBOARD, true)
        DragAction.PALETTE -> if (!quickColorWindowOpen) {
            toggleQuickColor(atPointer = true, ephemeral = true)
            input.paletteOpened = true
        }
        else -> Unit
    }
}

internal fun PaintViewModel.releaseShortcutInput(event: KeyEvent): Boolean {
    val input = shortcutInput
    if (input.compareCode == event.keyCode) {
        input.compareCode = -1
        input.compare?.invoke(false)
        return true
    }
    val button = event.dragButton() ?: return false
    val handled = input.drag.release(button, alt = event.isAltPressed, resolve = ::resolveDragAction)
    syncShortcutDrag()
    return handled
}

internal fun PaintViewModel.beginShortcutDrag(event: KeyEvent): Boolean {
    val button = event.dragButton() ?: return false
    if (shortcutInput.compare != null) return false
    val handled = shortcutInput.drag.press(
        button, ctrl = event.isCtrlPressed || event.isMetaPressed, alt = event.isAltPressed,
        shift = event.isShiftPressed, repeat = event.repeatCount > 0, resolve = ::resolveDragAction,
    )
    syncShortcutDrag()
    return handled
}
