// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import com.reverie.paint.model.PaintingColorDefaults

/** Matches the Android palette record. IDs identify editable collections, names need not be unique. */
data class StudioPalette(val id: String, val name: String, val colors: List<String>)

private val builtInColors = palette.map(Color::paletteHex)

private fun canonicalHex(value: String): String? {
    val rgb = value.trim().removePrefix("#")
    if (rgb.length != 6 || rgb.any { it !in '0'..'9' && it !in 'A'..'F' && it !in 'a'..'f' }) return null
    return "#" + rgb.uppercase()
}

private fun normalize(colors: List<String>): List<String>? {
    if (colors.size > StudioPalettes.MAX_COLORS) return null
    return colors.map { canonicalHex(it) ?: return null }
}

@Stable
class StudioPalettes {
    companion object {
        const val MAX_PALETTES = 128
        const val MAX_COLORS = 256
        const val MAX_NAME_LENGTH = 80
        const val MAX_ID_LENGTH = 96
        const val MAX_RECENT = 16

        internal fun validName(name: String): Boolean =
            name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name.none { it.isISOControl() }
    }

    private var serial = 0L
    var users by mutableStateOf<List<StudioPalette>>(emptyList())
        private set
    var selectedId by mutableStateOf<String?>(null)
        private set
    var recent by mutableStateOf<List<String>>(emptyList())
        private set
    var showDefaultRecent by mutableStateOf(true)
    val quickRecent: List<String>
        get() = if (showDefaultRecent) (recent + PaintingColorDefaults.recent).distinct().take(MAX_RECENT) else recent
    var managing by mutableStateOf(false)

    /** A null selection always refers to the existing, read-only studio swatches. */
    val current: StudioPalette? get() = users.firstOrNull { it.id == selectedId }
    val colors: List<String> get() = current?.colors ?: builtInColors

    fun restore(users: List<StudioPalette>, selectedId: String?, recent: List<String>) {
        val seen = mutableSetOf<String>()
        this.users = buildList {
            for (saved in users) {
                if (size >= MAX_PALETTES) break
                val id = saved.id
                if (id.isBlank() || id.length > MAX_ID_LENGTH || id.any { it.isISOControl() } || id in seen) continue
                val name = saved.name.trim()
                if (!validName(name)) continue
                val colors = normalize(saved.colors) ?: continue
                add(StudioPalette(id, name, colors))
                seen += id
            }
        }
        this.selectedId = selectedId?.takeIf { it in seen }
        this.recent = recent.asSequence().mapNotNull(::canonicalHex).distinct().take(MAX_RECENT).toList()
    }

    fun select(id: String?): Boolean {
        if (id != null && users.none { it.id == id }) return false
        selectedId = id
        return true
    }

    /** Import is atomic. Reject oversized or malformed input without changing selection. */
    fun create(name: String, colors: List<String> = emptyList(), select: Boolean = true): Boolean {
        val title = name.trim()
        if (users.size >= MAX_PALETTES || !validName(title)) return false
        val entries = normalize(colors) ?: return false
        var id: String
        do {
            id = "palette_${++serial}"
        } while (users.any { it.id == id })
        users = users + StudioPalette(id, title, entries)
        if (select || users.size == 1) selectedId = id
        return true
    }

    fun duplicate(name: String): Boolean = create(name, colors)

    fun rename(name: String, id: String? = selectedId): Boolean {
        val title = name.trim()
        if (!validName(title)) return false
        return update(id) { it.copy(name = title) }
    }

    fun delete(id: String? = selectedId): Boolean {
        if (id == null || users.none { it.id == id }) return false
        users = users.filterNot { it.id == id }
        if (id == selectedId) selectedId = null
        return true
    }

    internal fun addChord(colors: List<String>): Boolean {
        if (colors.isEmpty() || colors.size > MAX_COLORS - this.colors.size) return false
        val chord = normalize(colors) ?: return false
        return update { it.copy(colors = it.colors + chord) }
    }

    fun add(color: Color, id: String? = selectedId): Boolean {
        val target = users.firstOrNull { it.id == id } ?: return false
        if (!color.isSpecified || target.colors.size >= MAX_COLORS) return false
        return update(id) { it.copy(colors = it.colors + color.paletteHex()) }
    }

    /** Identical swatches are allowed. Remove exactly the selected position, including the final one. */
    fun remove(index: Int, id: String? = selectedId): Boolean {
        val target = users.firstOrNull { it.id == id } ?: return false
        if (index !in target.colors.indices) return false
        return update(id) { it.copy(colors = it.colors.filterIndexed { i, _ -> i != index }) }
    }

    private inline fun update(id: String? = selectedId, change: (StudioPalette) -> StudioPalette): Boolean {
        if (id == null || users.none { it.id == id }) return false
        users = users.map { if (it.id == id) change(it) else it }
        return true
    }

    fun addRecent(color: Color) {
        if (!color.isSpecified) return
        val hex = color.paletteHex()
        if (recent.firstOrNull() == hex) return
        recent = (listOf(hex) + recent.filterNot { it == hex }).take(MAX_RECENT)
    }

    fun clearRecent() {
        recent = emptyList()
        showDefaultRecent = false
    }
}
