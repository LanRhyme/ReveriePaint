// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.*
import com.reverie.paint.model.MAX_SHORTCUT_KEYS_PER_ACTION
import com.reverie.paint.model.decodeShortcutScheme
import com.reverie.paint.model.encodeShortcutBindings
import com.reverie.paint.model.normalizeShortcut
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
    key: String,
) : StudioAction {
    Swap("swap_colors", Res.string.palette_swap, "X"),
    Smaller("brush_size_dec", Res.string.keys_smaller, "["),
    Larger("brush_size_inc", Res.string.keys_larger, "]"),
    ;

    override val defaults = listOf(key)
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
    val name = keyNames[key] ?: return null
    return chord(isCtrlPressed, isShiftPressed, name)
}

private val supportedChords = buildMap {
    for (name in keyNames.values) {
        for (modifiers in 0..3) {
            val key = chord(modifiers and 1 != 0, modifiers and 2 != 0, name)
            put(normalizeShortcut(key), key)
        }
    }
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

        fun decode(text: String?): StudioShortcuts {
            if (text.isNullOrBlank()) return Default
            val raw = decodeShortcutScheme(text, catalog::containsKey)
            val overrides = buildMap<String, List<String>> {
                for ((id, keys) in raw) {
                    val valid = keys.mapNotNull { supportedChords[normalizeShortcut(it)] }.distinct()
                    if (keys.isEmpty() || valid.isNotEmpty()) put(id, valid)
                }
                // Older schemes could freely use comma and period. Preserve those assignments.
                for (action in listOf(Command.PreviousFrame, Command.NextFrame)) {
                    if (action.bindingId !in this && values.any { action.defaults.single() in it }) {
                        put(action.bindingId, emptyList())
                    }
                }
            }
            val result = StudioShortcuts(overrides)
            // A damaged settings file must never route a key to an ambiguous action.
            return if (actions.sumOf { result.keys(it).size } == result.owners.size) result else Default
        }
    }
}
