// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.BrushSliderSlots
import com.reverie.paint.model.brushLibraryEntries
import com.reverie.paint.model.inferBrushGroup

/** Host transfer objects never identify a brush by its local catalog key. */
data class PortableBrush(
    val copy: BrushCopy,
    val settings: StudioPresetSettings?,
    val group: String,
    val icon: String? = null,
    val limits: BrushSizeLimits? = null,
    val slotOverride: BrushSliderSlots? = null,
    /** Imported ABR presets have a reset target distinct from the bundled paintop. */
    val importedDefaults: StudioPresetSettings? = null,
    /** The portable sampler exports its own materialized coverage and editor parameters. */
    val raster: RasterBrushSettings? = null,
)

data class BrushTransfer(
    val brushes: List<PortableBrush>,
    val tips: Map<String, String> = emptyMap(),
    val patterns: Map<String, String> = emptyMap(),
    val approximate: Int = 0,
    val skipped: Int = 0,
)

data class BrushBundleDetails(
    val title: String,
    val author: String = "",
    val description: String = "",
)

/** Only overridden resource names travel with the brush. Factory defaults are resolved by the engine. */
fun PresetDynamics.brushResources(): List<String> {
    val edits = PresetDynamics.restore(encoded)
    val tips = listOfNotNull(edits[PresetField.Tip], edits[PresetField.MaskTip]).filterNot { it == "auto" }
    val pattern = edits[PresetField.Pattern]
    return tips.distinct().map { "brushes/$it" } + listOfNotNull(pattern?.let { "patterns/$it" })
}

internal fun StudioBrushLibrary.exportGroup(group: String, title: String) {
    val catalog = library.catalog
    val members = brushLibraryEntries(
        catalog.entries(library.names), group, library.favorites, library.recent, id = { it }, group = catalog::group,
    )
    export(members, title, single = false)
}

internal fun StudioBrushLibrary.export(ids: Collection<String>, title: String, single: Boolean = true) {
    val catalog = library.catalog
    val records = ids.map { id ->
        val item = catalog.copies[id] ?: BrushCopy(
            catalog.displayName(id), id, credits = factoryBrushCredits,
        )
        val group = catalog.group(id)
        val defaults = library.importedDefaults[id]
        PortableBrush(
            item, state.presetEdits(id) ?: defaults, catalog.folders[group] ?: group, catalog.icons[id],
            catalog.sizeLimits[id], catalog.slotOverrides[id], defaults,
            raster = library.raster.edits[id].takeIf { library.raster.available },
        )
    }
    val transfer = BrushTransfer(records, library.customMaskTips, library.customPatterns)
    prompt = BrushPrompt.Export(title, transfer, single)
}

internal fun StudioBrushLibrary.receive(transfer: BrushTransfer): Boolean =
    receive(transfer, library.names, activate = true)

/** Home can import before the first canvas has populated the engine-backed preset picker. */
fun StudioState.importHomeBrushes(transfer: BrushTransfer, factoryNames: List<String>): Boolean =
    StudioBrushLibrary(this).receive(transfer, factoryNames, activate = false)

/** Reserve all local keys and names first, then publish the batch without replacing any existing preset. */
private fun StudioBrushLibrary.receive(
    transfer: BrushTransfer,
    factoryNames: List<String>,
    activate: Boolean,
): Boolean {
    val catalog = library.catalog
    val count = transfer.brushes.size
    if (count !in 1..(BrushCatalog.MAX_COPIES - catalog.copies.size)) return false
    val entries = catalog.entries(factoryNames)
    val taken = entries.mapTo(mutableSetOf()) { catalog.displayName(it).lowercase() }
    val folders = catalog.folders.toMutableMap()
    val copies = linkedMapOf<String, BrushCopy>()
    val assignments = mutableMapOf<String, String>()
    val edits = mutableMapOf<String, StudioPresetSettings>()
    val imported = mutableMapOf<String, StudioPresetSettings>()
    val icons = mutableMapOf<String, String>()
    val limits = mutableMapOf<String, BrushSizeLimits>()
    val overrides = mutableMapOf<String, BrushSliderSlots>()
    for ((item, settings, group, icon, bounds, slots, defaults) in transfer.brushes) {
        if (item.source !in factoryNames || !BrushCatalog.validName(item.name) || !BrushCatalog.validName(group)) {
            return false
        }
        val label = item.name
        var name = label
        var n = 2
        while (!taken.add(name.lowercase())) {
            val suffix = " (${n++})"
            val base = label.take(BrushCatalog.MAX_NAME - suffix.length).dropLastWhile { it.isHighSurrogate() }
            name = base + suffix
        }
        val destination = when {
            group in BrushGroupIds.CATEGORIES -> group
            group in BrushGroupIds.PINNED -> inferBrushGroup(item.source.substringBeforeLast('.'))
            else -> folders.entries.firstOrNull { it.value.equals(group, true) }?.key ?: run {
                if (folders.size >= BrushCatalog.MAX_FOLDERS) return false
                key("folder_", reserved = folders.keys).also { folders[it] = group }
            }
        }
        val id = key("brush_", ".kpp", copies.keys)
        if (icon != null) {
            if (!BrushCatalog.validIcon(icon)) return false
            icons[id] = icon
        }
        if (bounds != null) limits[id] = bounds
        if (slots != null) overrides[id] = slots
        copies[id] = item.copy(name = name)
        assignments[id] = destination
        if (defaults != null) imported[id] = defaults.forCopy(id)
        settings?.forCopy(id)?.takeUnless { it == imported[id] }?.let { edits[id] = it }
    }
    val next = catalog.copy(
        copies = catalog.copies + copies, folders = folders, assignments = catalog.assignments + assignments,
        order = entries + copies.keys, icons = catalog.icons + icons, sizeLimits = catalog.sizeLimits + limits,
        slotOverrides = catalog.slotOverrides + overrides,
    )
    if (imported.isNotEmpty() && library.acceptsImportedBrushes?.invoke(next, edits, imported) == false) return false
    library.customMaskTips = library.customMaskTips + transfer.tips
    library.customPatterns = library.customPatterns + transfer.patterns
    library.importedDefaults.putAll(imported)
    library.edits.putAll(edits)
    library.catalog = next
    if (activate) {
        val first = copies.keys.first()
        locate(first)
        library.select(first)
    }
    return true
}
