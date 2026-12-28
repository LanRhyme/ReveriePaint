/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** A regular binding owns the whole key event, even when its drag action is disabled. */
internal fun DragKey.availableAction(
    bindings: Map<String, List<String>>,
    overrides: Map<String, DragAction>,
    tool: String,
): DragAction? = if (findShortcutDefinitionForKey(bindings, key) == null) resolve(overrides, tool) else null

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
