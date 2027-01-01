// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Keep pinned sections fixed. Retain empty user folders and append newly discovered preset categories. */
fun brushLibraryGroups(
    presetGroups: Collection<String>,
    custom: Collection<String>,
    order: Collection<String>,
    fallback: Collection<String> = BrushGroupIds.CATEGORIES,
): List<String> {
    val groups = presetGroups.filter { it.isNotBlank() && it !in BrushGroupIds.PINNED }.ifEmpty { fallback }
    val available = (groups + custom).filter { it.isNotBlank() && it !in BrushGroupIds.PINNED }.toSet()
    return (BrushGroupIds.PINNED + order.filter { it in available } + available).distinct()
}

/** Favorites follow the brush order. Recents follow usage, including in a search result. */
fun <T> brushLibraryEntries(
    items: List<T>,
    category: String,
    favorites: Collection<String>,
    recent: List<String>,
    id: (T) -> String,
    group: (T) -> String,
): List<T> = when (category) {
    BrushGroupIds.ALL -> items
    BrushGroupIds.FAVORITE -> items.filter { id(it) in favorites }
    BrushGroupIds.RECENT -> items.associateBy(id).let { byId -> recent.mapNotNull(byId::get) }
    else -> items.filter { group(it) == category }
}

/** A local copy has its own editable settings and a permanent reference to a bundled engine preset. */
data class BrushCopy(
    val name: String,
    val source: String,
    val input: BrushCopyInput? = null,
    val credits: BrushCredits? = null,
)

/** App controls in an Android archive are independent of the factory size and engine settings. */
data class BrushCopyInput(
    val streamline: Float,
    val taper: Float,
    val smoothing: BrushSmoothing?,
    // Original Android controls may be overridden by the desktop catalog.
    val minSizeLimit: Double = 1.0,
    val maxSizeLimit: Double = 500.0,
    val pressureEnabled: Boolean = true,
    val pressureCurve: Int = 0,
    val useLocalSlots: Boolean = false,
    val slots: Map<PresetSlider, List<Double?>> = emptyMap(),
) {
    val limits = BrushSizeLimits(minSizeLimit, maxSizeLimit)
    val sliderSlots = BrushSliderSlots(useLocalSlots, slots)
}

data class BrushSizeLimits(val minimum: Double, val maximum: Double) {
    init {
        require(minimum in 1.0..50.0 && maximum in 50.0..MAXIMUM)
    }

    companion object {
        /** Document pixels, independent of the sampled mask's resolution and the display zoom. */
        const val MAXIMUM = 1000.0
        val DIAMETERS = 1f..MAXIMUM.toFloat()
    }
}

data class BrushCredits(val author: String, val version: String, val description: String, val locked: Boolean) {
    companion object {
        const val AUTHOR_LIMIT = 100
        const val VERSION_LIMIT = 32
        const val DESCRIPTION_LIMIT = 800
    }
}

data class BrushCatalog(
    val folders: Map<String, String> = emptyMap(),
    val copies: Map<String, BrushCopy> = emptyMap(),
    val assignments: Map<String, String> = emptyMap(),
    val folderOrder: List<String> = emptyList(),
    val order: List<String> = emptyList(),
    /** Immutable, normalized PNG thumbnails. Only the digest is stored in the catalog. */
    val icons: Map<String, String> = emptyMap(),
    val sizeLimits: Map<String, BrushSizeLimits> = emptyMap(),
    val slotOverrides: Map<String, BrushSliderSlots> = emptyMap(),
) {
    fun source(id: String): String = copies[id]?.source ?: id

    fun displayName(id: String): String = copies[id]?.name ?: id.substringBeforeLast('.')

    fun group(id: String): String = assignments[id] ?: inferBrushGroup(source(id).substringBeforeLast('.'))

    fun entries(bundled: List<String>): List<String> {
        val available = bundled.toMutableSet()
        val originals = bundled.toSet()
        for ((id, item) in copies) if (item.source in originals) available.add(id)
        return order.filter { available.remove(it) } + available
    }

    fun groups(entries: List<String>): List<String> =
        brushLibraryGroups(entries.map(::group), folders.keys, folderOrder)

    fun supportsGroup(id: String) = id in folders || id in BrushGroupIds.CATEGORIES

    fun assign(ids: Collection<String>, target: String): BrushCatalog {
        if (!supportsGroup(target)) return this
        return copy(assignments = assignments + ids.associateWith { target })
    }

    fun removeFolder(id: String): BrushCatalog {
        if (id !in folders) return this
        return copy(
            folders = folders - id,
            folderOrder = folderOrder - id,
            assignments = assignments.filterValues { it != id },
        )
    }

    fun removeCopies(selected: Collection<String>): BrushCatalog {
        val ids = selected.filterTo(mutableSetOf()) { it in copies }
        return copy(
            copies = copies - ids, assignments = assignments - ids, icons = icons - ids,
            sizeLimits = sizeLimits - ids, slotOverrides = slotOverrides - ids, order = order.filterNot { it in ids },
        )
    }

    fun reorderGroup(groups: List<String>, id: String, target: Int): BrushCatalog {
        if (id in BrushGroupIds.PINNED || target < BrushGroupIds.PINNED.size) return this
        val moved = BrushReorderLogic.moveItem(groups, groups.indexOf(id), target) ?: return this
        return copy(folderOrder = moved.filterNot { it in BrushGroupIds.PINNED })
    }

    fun reorder(entries: List<String>, visible: List<String>, id: String, target: Int): BrushCatalog {
        val moved = BrushReorderLogic.moveItem(visible, visible.indexOf(id), target) ?: return this
        return copy(order = BrushReorderLogic.commitMovedItemByKey(entries, id, moved) { it })
    }

    companion object {
        const val MAX_NAME = 80
        const val MAX_FOLDERS = 256
        const val MAX_COPIES = 1024
        fun validIcon(id: String) = id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }
        fun validName(name: String): Boolean {
            if (name.length !in 1..MAX_NAME || name.isBlank()) return false
            return name.indices.all { i ->
                val ch = name[i]
                when {
                    ch.isHighSurrogate() -> name.getOrNull(i + 1)?.isLowSurrogate() == true
                    ch.isLowSurrogate() -> name.getOrNull(i - 1)?.isHighSurrogate() == true
                    else -> !ch.isISOControl()
                }
            }
        }
    }
}
