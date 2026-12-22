/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import com.reverie.paint.R

internal enum class DragAction(val label: Int) {
    PAN(R.string.tool_pan),
    ROTATE(R.string.shortcut_drag_rotate),
    PICK(R.string.tool_picker),
    SIZE(R.string.shortcut_drag_size),
    ZOOM(R.string.tool_zoom),
    PALETTE(R.string.shortcut_drag_palette),
    ERASE(R.string.tool_eraser),
    OFF(R.string.shortcut_drag_off),
}

internal enum class DragKey(val key: String, val default: DragAction) {
    SPACE("Space", DragAction.PAN),
    R("R", DragAction.ROTATE),
    ALT("Alt", DragAction.PICK),
    SIZE("Ctrl + Alt", DragAction.SIZE),
    ZOOM("Ctrl + Space", DragAction.ZOOM),
    Q("Q", DragAction.PALETTE),
    ;

    val normalized = normalizeShortcut(key)
    fun slot(scope: String) = "$scope:$name"

    fun resolve(overrides: Map<String, DragAction>, tool: String): DragAction =
        overrides[slot(tool)] ?: overrides[slot("global")] ?: default

    /** A regular binding owns the whole key event, even when its drag action is disabled. */
    fun availableAction(
        bindings: Map<String, List<String>>,
        overrides: Map<String, DragAction>,
        tool: String,
    ): DragAction? = if (findShortcutDefinitionForKey(bindings, key) == null) resolve(overrides, tool) else null

    companion object {
        fun forKey(key: String): DragKey? {
            val normalized = normalizeShortcut(key)
            return entries.firstOrNull { it.normalized == normalized }
        }
    }
}

/** Keep all alternative keys, including plugin keys, except the exact combinations being transferred. */
internal fun replaceShortcutKeys(
    bindings: Map<String, List<String>>,
    target: ShortcutDefinition,
    keys: List<String>,
): Map<String, List<String>> {
    val updated = bindings.toMutableMap()
    val clean = keys.map { it.trim() }.filter { normalizeShortcut(it).isNotEmpty() }
        .distinctBy(::normalizeShortcut).take(MAX_SHORTCUT_KEYS_PER_ACTION)
    for (other in findShortcutConflicts(bindings, target.id, clean)) {
        updated[other.id] = resolveShortcutKeys(bindings, other).filterNot { k ->
            clean.any { shortcutKeysOverlap(it, k) }
        }
    }
    if (clean.map(::normalizeShortcut) == target.defaultKeys.map(::normalizeShortcut)) updated.remove(target.id)
    else updated[target.id] = clean
    return updated
}
