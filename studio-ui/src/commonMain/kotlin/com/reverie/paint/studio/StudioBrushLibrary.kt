// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.model.BrushGroupIds
import kotlin.random.Random

internal val factoryBrushCredits = BrushCredits("Krita", "1.0", "", true)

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

    fun setCategory(group: String) {
        state.activeCategory = group
        batch = false
        selection = emptySet()
        menu = null
    }

    fun manage(group: String) {
        setCategory(group)
        batch = true
    }

    fun locate(id: String) {
        val group = catalog.group(id)
        val position = catalog.entries(library.names).filter { catalog.group(it) == group }.indexOf(id)
        if (position < 0) return
        setCategory(group)
        library.positions.locate(group, library.mode, position)
    }

    fun toggle(id: String) {
        selection = if (id in selection) selection - id else selection + id
    }

    fun selectAll(ids: List<String>) {
        selection = if (selection.containsAll(ids)) emptySet() else ids.toSet()
    }

    fun favorites(ids: Set<String>) {
        library.favorites = if (library.favorites.containsAll(ids)) library.favorites - ids else library.favorites + ids
        if (batch) setCategory(state.activeCategory)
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
        library.raster.rename(id, name)
        return true
    }

    fun saveCredits(id: String, credits: BrushCredits): Boolean {
        val brush = catalog.copies[id] ?: return false
        if (state.busy || state.libraryBrushId != id) return false
        val prior = brush.credits
        if (credits.locked != (prior?.locked == true)) return false
        if (credits.locked && credits.author != prior?.author) return false
        if (credits.author.length > BrushCredits.AUTHOR_LIMIT || (!credits.locked && credits.author.isBlank())) {
            return false
        }
        if (credits.version.isBlank() || credits.version.length > BrushCredits.VERSION_LIMIT) return false
        if (credits.description.length > BrushCredits.DESCRIPTION_LIMIT) return false
        catalog = catalog.copy(copies = catalog.copies + (id to brush.copy(credits = credits)))
        return true
    }

    fun setSizeLimits(id: String, minimum: Double? = null, maximum: Double? = null) {
        val custom = state.stamps.customId == id && state.libraryBrushId == null
        if (state.busy || !custom && state.libraryBrushId != id) return
        if (minimum != null && minimum !in 1.0..50.0) return
        if (maximum != null && (state.brushSizeScalesWithCanvas || maximum !in 50.0..MAX_PRESET_DIAMETER)) return
        val old = state.brushLimits
        val next = old.copy(minimum = minimum ?: old.minimum, maximum = maximum ?: old.maximum)
        if (old == next) return
        if (custom) {
            val edited = state.editStampInput(id) {
                it.copy(minSizeLimit = next.minimum, maxSizeLimit = next.maximum)
            }
            if (!edited) return
        } else {
            val edits = if (next == catalog.baseLimits(id)) catalog.sizeLimits - id
            else catalog.sizeLimits + (id to next)
            catalog = catalog.copy(sizeLimits = edits)
        }
        val ceiling = if (state.brushSizeScalesWithCanvas) MAX_PRESET_DIAMETER else next.maximum
        state.restoreActiveDiameter(state.requestedDiameter.coerceIn(next.minimum.toFloat(), ceiling.toFloat()))
    }

    fun setIcon(id: String, digest: String) {
        if (state.libraryBrushId != id || !BrushCatalog.validIcon(digest)) return
        catalog = catalog.copy(icons = catalog.icons + (id to digest))
    }

    fun validBrushName(name: String, except: String? = null) = BrushCatalog.validName(name) &&
        catalog.entries(library.names).none { it != except && catalog.displayName(it).equals(name, true) }

    /** The workbench duplicates immediately. The library keeps its explicit naming dialog. */
    fun duplicateCurrent(id: String, copySuffix: String, creator: String): Boolean {
        if (state.busy || state.libraryBrushId != id || catalog.copies.size >= BrushCatalog.MAX_COPIES) {
            return false
        }
        val source = catalog.displayName(id)
        val taken = (library.names + catalog.copies.keys).mapTo(mutableSetOf()) { catalog.displayName(it).lowercase() }
        // Match BrushImportPipeline.uniqueCopyName, retaining the localized suffix even at the name limit.
        var number = 1
        while (true) {
            val suffix = if (number == 1) copySuffix else "$copySuffix $number"
            if (suffix.length >= BrushCatalog.MAX_NAME) return false
            val name = source.take(BrushCatalog.MAX_NAME - suffix.length).dropLastWhile { it.isHighSurrogate() } + suffix
            if (name.lowercase() !in taken) return create(name, id, creator.takeUnless { id in catalog.copies })
            number++
        }
    }

    /** Copies always resolve directly to a factory asset, even when duplicating another copy. */
    fun create(name: String, duplicate: String? = null, creator: String? = null): Boolean {
        if (state.busy || catalog.copies.size >= BrushCatalog.MAX_COPIES || !validBrushName(name)) return false
        val base = duplicate ?: library.names.firstOrNull { it == "b)_Basic-1.kpp" }
            ?: library.names.firstOrNull() ?: return false
        val source = catalog.source(base)
        if (source !in library.names) return false
        val id = key("brush_", ".kpp")
        val group = if (duplicate != null || !catalog.supportsGroup(state.activeCategory)) catalog.group(base)
        else state.activeCategory
        val order = catalog.entries(library.names).toMutableList()
        order.add(order.indexOf(base) + 1, id)
        val original = catalog.copies[base]
        val credits = original?.credits?.copy(locked = false)
            ?: creator?.let { BrushCredits(it, "1.0", "", false) }
        val item = BrushCopy(name, source, original?.input, credits)
        val icon = duplicate?.let { catalog.icons[it] }
        val limits = duplicate?.let { catalog.sizeLimits[it] }
        val slots = duplicate?.let { catalog.slotOverrides[it] }
        catalog = catalog.copy(
            copies = catalog.copies + (id to item),
            icons = if (icon == null) catalog.icons else catalog.icons + (id to icon),
            sizeLimits = if (limits == null) catalog.sizeLimits else catalog.sizeLimits + (id to limits),
            slotOverrides = if (slots == null) catalog.slotOverrides else catalog.slotOverrides + (id to slots),
            order = order,
        ).assign(listOf(id), group)
        if (duplicate != null) {
            library.raster.edits[duplicate]?.let { library.raster.edits[id] = it }
            val effective = state.presetEdits(duplicate) ?: library.importedDefaults[duplicate]
            if (effective != null) library.edits[id] = effective.forCopy(id)
        }
        locate(id)
        library.select(id)
        return true
    }

    fun delete(ids: Set<String>) {
        if (state.busy) return
        val targets = ids.intersect(catalog.copies.keys)
        if (targets.isEmpty()) return
        val active = state.libraryBrushId?.takeIf { it in targets }
        val replacement = active?.let(catalog::source)
        if (library.active?.filename in targets) state.leavePreset()
        if (library.raster.selectedId in targets) library.raster.deselect()
        if (state.smudgePresetId in targets) state.smudgeUseBuiltin()
        if (state.eraser.presetId in targets) state.eraserUseBuiltin()
        // Leaving each tool snapshots its live values. Clear deleted records only after all tools have left.
        targets.forEach { id ->
            library.edits.remove(id)
            library.raster.edits.remove(id)
            library.importedDefaults.remove(id)
            library.clearPresetParameters(id)
        }
        library.favorites = library.favorites - targets
        library.recent = library.recent.filterNot { it in targets }
        catalog = catalog.removeCopies(targets)
        setCategory(state.activeCategory)
        if (replacement != null && replacement in library.names) library.select(replacement)
    }

    fun deleteFolder(id: String, deleteBrushes: Boolean) {
        if (id !in catalog.folders || state.busy) return
        if (deleteBrushes) delete(catalog.copies.keys.filterTo(mutableSetOf()) { catalog.group(it) == id })
        catalog = catalog.removeFolder(id)
        library.positions.forget(id)
        if (state.activeCategory == id) setCategory(BrushGroupIds.ALL)
    }

    fun reset(id: String) {
        if (state.busy) return
        // Factory reset affects every tool using this preset. Workbench revert only restores its own tool.
        val defaults = if (library.active?.filename == id) {
            library.defaults?.takeIf { it.filename == id } ?: return
        } else null
        if (id in catalog.sizeLimits) catalog = catalog.copy(sizeLimits = catalog.sizeLimits - id)
        library.edits.remove(id)
        library.clearPresetParameters(id)
        library.raster.reset(id)?.let(state::applyRasterParameters)
        defaults?.applyTo(state)
        if (state.smudgePreset?.filename == id) state.resetSmudgePreset()
        if (state.eraser.preset?.filename == id) state.resetEraserPreset()
    }
}
