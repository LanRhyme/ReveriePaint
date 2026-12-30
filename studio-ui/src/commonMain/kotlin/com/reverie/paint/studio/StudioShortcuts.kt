// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.*
import com.reverie.paint.model.MAX_SHORTCUT_KEYS_PER_ACTION
import com.reverie.paint.model.OPACITY_DECREASE_SHORTCUT
import com.reverie.paint.model.OPACITY_INCREASE_SHORTCUT
import com.reverie.paint.model.TOGGLE_ERASER_SHORTCUT
import com.reverie.paint.model.ShortcutPreset
import com.reverie.paint.model.bindings
import com.reverie.paint.model.mergeShortcutScheme
import com.reverie.paint.model.decodeShortcutScheme
import com.reverie.paint.model.encodeShortcutBindings
import com.reverie.paint.model.normalizeShortcut
import com.reverie.paint.model.toolShortcutDefaults
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

/** IDs are stable across locales and use the Android scheme's IDs for matching actions. */
sealed interface StudioAction {
    val bindingId: String
    val title: StringResource
    val defaults: List<String>
}

internal enum class InkAction(
    override val bindingId: String,
    override val title: StringResource,
    key: String? = null,
) : StudioAction {
    Shapes("tool_shapes", Res.string.tool_shapes),
    Swap("swap_colors", Res.string.shortcut_def_swap_colors, "X"),
    ResetColors("reset_colors", Res.string.shortcut_def_reset_colors, "D"),
    Smaller("brush_size_dec", Res.string.keys_smaller, "["),
    Larger("brush_size_inc", Res.string.keys_larger, "]"),
    DecreaseOpacity("brush_opacity_dec", Res.string.shortcut_def_brush_opacity_dec, OPACITY_DECREASE_SHORTCUT),
    IncreaseOpacity("brush_opacity_inc", Res.string.shortcut_def_brush_opacity_inc, OPACITY_INCREASE_SHORTCUT),
    DecreaseFlow("brush_flow_dec", Res.string.shortcut_def_brush_flow_dec),
    IncreaseFlow("brush_flow_inc", Res.string.shortcut_def_brush_flow_inc),
    PreviousPreset("brush_prev_preset", Res.string.shortcut_def_brush_prev_preset),
    NextPreset("brush_next_preset", Res.string.shortcut_def_brush_next_preset),
    RotateTipLeft("brush_rotate_left", Res.string.shortcut_def_brush_rotate_left),
    RotateTipRight("brush_rotate_right", Res.string.shortcut_def_brush_rotate_right),
    ResetTipAngle("brush_rotate_reset", Res.string.shortcut_def_brush_rotate_reset),
    HalfOpacity("brush_opacity_half", Res.string.shortcut_def_brush_opacity_half),
    FullOpacity("brush_opacity_full", Res.string.shortcut_def_brush_opacity_full),
    ToggleEraser("toggle_eraser", Res.string.shortcut_def_toggle_eraser, TOGGLE_ERASER_SHORTCUT),
    EraserMode("eraser_mode", Res.string.shortcut_def_eraser_mode),
    ToggleLastTool("toggle_last_tool", Res.string.shortcut_def_toggle_last_tool),
    ;

    override val defaults = if (key == null) emptyList() else listOf(desktopShortcut(key))
}

/** The logical keys shared by recording and dispatch. Keep system, navigation and hold keys free. */
private val keyNames = buildMap {
    listOf(
        Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M,
        Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
    ).forEachIndexed { i, key -> put(key, ('A' + i).toString()) }
    listOf(
        Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine,
        Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5,
        Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9,
    ).forEachIndexed { i, key -> put(key, (i % 10).toString()) }
    listOf(
        Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12,
    ).forEachIndexed { i, key -> put(key, "F${i + 1}") }
    put(Key.Tab, "Tab")
    put(Key.PageDown, "PageDown")
    put(Key.LeftBracket, "[")
    put(Key.RightBracket, "]")
    put(Key.Delete, "Delete")
    put(Key.Backspace, "Backspace")
    put(Key.Equals, "=")
    put(Key.Plus, "=")
    put(Key.NumPadAdd, "=")
    put(Key.Minus, "-")
    put(Key.NumPadSubtract, "-")
    put(Key.Comma, ",")
    put(Key.Period, ".")
    put(Key.Slash, "/")
    put(Key.Backslash, "\\")
}

private fun chord(ctrl: Boolean, shift: Boolean, key: String): String = buildString {
    if (ctrl) append("Ctrl+")
    // Ctrl+= and Ctrl++ are the same zoom shortcut on keyboards with a shifted plus.
    if (shift && !(ctrl && key == "=")) append("Shift+")
    append(key)
}

internal fun KeyEvent.studioChord(): String? {
    if (isAltPressed || isMetaPressed) return null
    if (key == Key.Tab && (isShiftPressed || isCtrlPressed)) return null
    val name = keyNames[key] ?: return null
    return chord(isCtrlPressed, isShiftPressed, name)
}

private val supportedChords = buildMap {
    for (name in keyNames.values) {
        for (modifiers in 0..3) {
            if (name == "Tab" && modifiers != 0) continue
            val key = chord(modifiers and 1 != 0, modifiers and 2 != 0, name)
            put(normalizeShortcut(key), key)
        }
    }
}

internal fun desktopShortcut(key: String) = supportedChords.getValue(normalizeShortcut(key))

internal fun desktopToolKeys(id: String) = toolShortcutDefaults(id).map(::desktopShortcut)

private fun canonicalAction(id: String) = when (id) {
    "tool_linear_gradient" -> "tool_gradient"
    "canvas_crop" -> "tool_crop"
    "resize_image" -> "canvas_resize"
    "resize_canvas" -> "canvas_adjust"
    "lock_view" -> "toggle_view_lock"
    "drawing_guides", "tool_drawing_guide" -> "panel_drawing_guide"
    "flip_canvas_v" -> "flip_canvas_vertical"
    else -> id
}

/**
 * Immutable bindings. All changes are staged in the dialog until Apply.
 * A command may explicitly have no keys. Only changed commands need a persisted entry.
 */
class StudioShortcuts private constructor(private val overrides: Map<String, List<String>>) {
    private val owners = buildMap {
        for (action in actions) for (key in keys(action)) put(key, action)
    }

    fun keys(action: StudioAction): List<String> = overrides[action.bindingId] ?: action.defaults
    fun primary(action: StudioAction): String = keys(action).firstOrNull().orEmpty()
    fun owner(key: String): StudioAction? = owners[key]
    fun encode(): String = encodeShortcutBindings(overrides)

    internal val preset get() = presets.entries.firstOrNull { it.value.overrides == overrides }?.key

    internal fun changedFrom(other: StudioShortcuts) = actions.count { keys(it) != other.keys(it) }

    /** Stage a partial import. Unknown mobile actions stay out of the desktop registry. */
    internal fun merge(text: String): StudioShortcuts? {
        val input = readBindings(text) ?: return null
        return validated(mergeShortcutScheme(overrides, input))
    }

    /** May also free default keys from other actions. Show the preview before committing this. */
    internal fun reset(action: StudioAction): StudioShortcuts {
        var next = this
        while (next.keys(action).isNotEmpty()) next = next.assign(action, 0, null)
        action.defaults.forEachIndexed { slot, key -> next = next.assign(action, slot, key, transfer = true) }
        return next
    }

    /** A transfer is explicit in the editor. Preserve all other keys, including the alternate. */
    fun assign(action: StudioAction, slot: Int, key: String?, transfer: Boolean = false): StudioShortcuts {
        require(slot in 0 until MAX_SHORTCUT_KEYS_PER_ACTION)
        val next = overrides.toMutableMap()
        fun update(target: StudioAction, values: List<String>) {
            if (values == target.defaults) next.remove(target.bindingId)
            else next[target.bindingId] = values
        }
        val values = keys(action).toMutableList()
        if (key == null) {
            if (slot !in values.indices) return this
            values.removeAt(slot)
        } else {
            require(supportedChords[normalizeShortcut(key)] == key)
            val previous = owner(key)
            if (previous == action) return this
            if (previous != null) {
                require(transfer)
                update(previous, keys(previous) - key)
            }
            if (slot in values.indices) values[slot] = key else values.add(key)
        }
        update(action, values)
        return StudioShortcuts(next)
    }

    companion object {
        val actions: List<StudioAction> = StudioTool.entries + InkAction.entries + Command.entries
        private val catalog = actions.associateBy { it.bindingId }
        val Default = StudioShortcuts(emptyMap())
        private val withoutDeleteLayer = StudioShortcuts(mapOf(Command.DeleteLayer.bindingId to emptyList()))

        private val presets by lazy {
            val defaults = actions.associate { it.bindingId to it.defaults }
            ShortcutPreset.entries.associateWith { preset ->
                val selected = supported(preset.bindings(defaults)).toMutableMap()
                // A preset can claim a desktop default, e.g. Photoshop uses frame keys for brushes.
                releaseDefaults(selected, actions)
                checkNotNull(validated(selected))
            }
        }

        internal fun preset(preset: ShortcutPreset) = presets.getValue(preset)

        private fun readBindings(text: String): Map<String, List<String>>? {
            val raw = decodeShortcutScheme(text) { canonicalAction(it) in catalog }
            val bindings = supported(raw)
            if (bindings.values.any { it.size > MAX_SHORTCUT_KEYS_PER_ACTION }) return null
            // Dropping an unsupported delete binding would reactivate Delete and Backspace.
            if (Command.DeleteLayer.bindingId in raw && Command.DeleteLayer.bindingId !in bindings) return null
            return bindings.takeIf { it.isNotEmpty() }
        }

        private fun supported(raw: Map<String, List<String>>): Map<String, List<String>> = buildMap {
            for ((id, keys) in raw) {
                val target = canonicalAction(id)
                if (target !in catalog) continue
                val valid = keys.mapNotNull { supportedChords[normalizeShortcut(it)] }
                // Android lists the same guide panel as a tool and a panel. Keep both keys.
                if (keys.isEmpty() || valid.isNotEmpty()) put(target, (get(target).orEmpty() + valid).distinct())
            }
        }

        private fun validated(overrides: Map<String, List<String>>): StudioShortcuts? {
            val result = StudioShortcuts(overrides.filter { (id, keys) -> keys != catalog.getValue(id).defaults })
            return result.takeIf { actions.sumOf { result.keys(it).size } == result.owners.size }
        }

        fun decode(
            text: String?,
            legacyDesktop: Boolean = false,
            legacyLayerKeys: Boolean = false,
        ): StudioShortcuts = decodeOrNull(text, legacyDesktop, legacyLayerKeys)
            ?: withoutDeleteLayer

        /** A damaged or mobile-only backup must leave the existing desktop shortcuts intact. */
        fun decodeOrNull(
            text: String?,
            legacyDesktop: Boolean = false,
            legacyLayerKeys: Boolean = false,
        ): StudioShortcuts? {
            if (text.isNullOrBlank()) return if (legacyLayerKeys) withoutDeleteLayer else Default
            val overrides = readBindings(text)?.toMutableMap() ?: return null
            // Older desktop installs used Delete for a selection-aware clear. Neither deleting the
            // layer nor clearing the whole plane is a safe implicit replacement for that binding.
            if (legacyLayerKeys && Command.DeleteLayer.bindingId !in overrides) {
                overrides[Command.DeleteLayer.bindingId] = emptyList()
            }
            // Only local settings from older desktop builds used the quarter-turn IDs for 15°.
            // Portable schemes and backups use Android's IDs, including explicit unbindings.
            if (legacyDesktop) {
                overrides.remove(Command.RotateQuarterLeft.bindingId)?.let {
                    overrides[Command.RotateLeft.bindingId] = it
                }
                overrides.remove(Command.RotateQuarterRight.bindingId)?.let {
                    overrides[Command.RotateRight.bindingId] = it
                }
            }
            // A user binding saved by an older desktop build wins over newly assigned defaults.
            // Keep the other key of a two-key action (e.g. Ctrl+T) if only its new key is taken.
            releaseDefaults(overrides, listOf(
                InkAction.DecreaseOpacity, InkAction.IncreaseOpacity, InkAction.ToggleEraser, InkAction.ResetColors,
                Command.PreviousFrame, Command.NextFrame, Command.Mirror, Command.RotateQuarterLeft,
                Command.Transform, Command.Crop, Command.DeleteLayer, Command.ToggleLayerVisibility,
                StudioTool.Select, StudioTool.MagicWand, StudioTool.Lasso, StudioTool.Fill, StudioTool.LinearGradient,
                StudioTool.Zoom, StudioTool.Smudge, StudioTool.Text, Command.FilterHsv,
            ))
            // A damaged settings file must never route a key to an ambiguous action.
            return validated(overrides)
        }

        private fun releaseDefaults(overrides: MutableMap<String, List<String>>, candidates: List<StudioAction>) {
            val claimed = overrides.values.flatten().toSet()
            for (action in candidates) {
                if (action.bindingId in overrides) continue
                val remaining = action.defaults - claimed
                if (remaining != action.defaults) overrides[action.bindingId] = remaining
            }
        }
    }
}
