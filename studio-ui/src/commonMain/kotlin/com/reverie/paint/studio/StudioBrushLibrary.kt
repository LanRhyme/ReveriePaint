// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushGroupIds
import kotlin.random.Random

internal sealed interface BrushPrompt {
    data class Folder(val id: String? = null) : BrushPrompt
    data class RemoveFolder(val id: String) : BrushPrompt
    data class Actions(val id: String) : BrushPrompt
    data class Name(val id: String? = null, val duplicate: Boolean = false) : BrushPrompt
    data class Move(val ids: Set<String>) : BrushPrompt
    data class Delete(val ids: Set<String>) : BrushPrompt
    data class Export(val title: String, val transfer: BrushTransfer, val single: Boolean) : BrushPrompt
    data class Reset(val id: String) : BrushPrompt
}

/** Dialogs and multi-select belong to the open library panel. Names, order and settings belong to the session. */
internal class StudioBrushLibrary(val state: StudioState) {
    val library get() = state.presets
    private var catalog: BrushCatalog
        get() = library.catalog
        set(value) { library.catalog = value }
    var batch by mutableStateOf(false)
        private set
    var selection by mutableStateOf<Set<String>>(emptySet())
        private set
    var prompt by mutableStateOf<BrushPrompt?>(null)
    var menu by mutableStateOf<String?>(null)
    var locateRequest by mutableIntStateOf(0)
        private set

    fun setCategory(group: String) {
        library.category = group
        batch = false
        selection = emptySet()
        menu = null
    }

    fun manage(group: String) {
        setCategory(group)
        batch = true
    }

    fun locate(id: String) {
        setCategory(catalog.group(id))
        locateRequest++
    }

    fun toggle(id: String) {
        selection = if (id in selection) selection - id else selection + id
    }

    fun selectAll(ids: List<String>) {
        selection = if (selection.containsAll(ids)) emptySet() else ids.toSet()
    }

    fun favorites(ids: Set<String>) {
        library.favorites = if (library.favorites.containsAll(ids)) library.favorites - ids else library.favorites + ids
        if (batch) setCategory(library.category)
    }

    fun key(prefix: String, suffix: String = "", reserved: Set<String> = emptySet()): String {
        while (true) {
            val random = Random.nextLong().toULong().toString(16).padStart(16, '0')
            val id = prefix + random + suffix
            if (id in reserved) continue
            if (id !in library.names && id !in catalog.copies && id !in catalog.folders && id !in library.edits) {
                return id
            }
        }
    }

    fun folder(name: String, id: String? = null): Boolean {
        if (!BrushCatalog.validName(name) || name in BrushGroupIds.BUILT_IN) return false
        if (catalog.folders.any { (key, value) -> key != id && name.equals(value, true) }) return false
        if (id != null && id !in catalog.folders) return false
        if (id == null && catalog.folders.size >= BrushCatalog.MAX_FOLDERS) return false
        val folder = id ?: key("folder_")
        catalog = catalog.copy(folders = catalog.folders + (folder to name))
        setCategory(folder)
        return true
    }

    fun move(ids: Set<String>, target: String) {
        if (!catalog.supportsGroup(target)) return
        val valid = catalog.entries(library.names).filter { it in ids }
        if (valid.isEmpty()) return
        catalog = catalog.assign(valid, target)
        setCategory(target)
    }

    fun rename(id: String, name: String): Boolean {
        val brush = catalog.copies[id] ?: return false
        if (!validBrushName(name, id)) return false
        catalog = catalog.copy(copies = catalog.copies + (id to brush.copy(name = name)))
        return true
    }

    fun validBrushName(name: String, except: String? = null) = BrushCatalog.validName(name) &&
        catalog.entries(library.names).none { it != except && catalog.displayName(it).equals(name, true) }

    /** Copies always resolve directly to a factory asset, even when duplicating another copy. */
    fun create(name: String, duplicate: String? = null): Boolean {
        if (state.busy || catalog.copies.size >= BrushCatalog.MAX_COPIES || !validBrushName(name)) return false
        val base = duplicate ?: library.names.firstOrNull { it == "b)_Basic-1.kpp" }
            ?: library.names.firstOrNull() ?: return false
        val source = catalog.source(base)
        if (source !in library.names) return false
        val id = key("brush_", ".kpp")
        val group = if (duplicate != null || !catalog.supportsGroup(library.category)) catalog.group(base)
        else library.category
        val order = catalog.entries(library.names).toMutableList()
        order.add(order.indexOf(base) + 1, id)
        val item = catalog.copies[base]?.copy(name = name) ?: BrushCopy(name, source)
        catalog = catalog.copy(
            copies = catalog.copies + (id to item),
            order = order,
        ).assign(listOf(id), group)
        if (duplicate != null) {
            state.presetEdits(duplicate)?.let { settings ->
                library.edits[id] = settings.copy(preset = settings.preset.copy(filename = id))
            }
        }
        locate(id)
        library.select(id)
        return true
    }

    fun delete(ids: Set<String>) {
        if (state.busy) return
        val targets = ids.intersect(catalog.copies.keys)
        if (targets.isEmpty()) return
        val active = library.active?.filename?.takeIf { it in targets }
        val replacement = active?.let(catalog::source)
        if (active != null) state.leavePreset()
        targets.forEach { library.edits.remove(it) }
        library.favorites = library.favorites - targets
        library.recent = library.recent.filterNot { it in targets }
        catalog = catalog.removeCopies(targets)
        setCategory(library.category)
        if (replacement != null && replacement in library.names) library.select(replacement)
    }

    fun deleteFolder(id: String, deleteBrushes: Boolean) {
        if (id !in catalog.folders || state.busy) return
        if (deleteBrushes) delete(catalog.copies.keys.filterTo(mutableSetOf()) { catalog.group(it) == id })
        catalog = catalog.removeFolder(id)
        if (library.category == id) setCategory(BrushGroupIds.ALL)
    }

    fun reset(id: String) {
        if (state.busy) return
        if (state.activePreset?.filename == id) {
            val defaults = library.defaults?.takeIf { it.filename == id } ?: return
            defaults.applyTo(state)
        }
        library.edits.remove(id)
    }
}
