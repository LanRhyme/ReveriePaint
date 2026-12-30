// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class GalleryFolderError { Exists, Invalid, Failed }

/** Names in this tree are labels in an index. They never resolve to filesystem locations. */
@Stable
class GalleryFolders {
    var folders by mutableStateOf(emptySet<String>())
        private set
    var membership by mutableStateOf(emptyMap<String, String>())
        private set
    /** A cover is an artwork key, not its current position in the sorted gallery. */
    var covers by mutableStateOf(emptyMap<String, String>())
        private set
    var current by mutableStateOf("")
        private set

    fun enter(folder: String) {
        if (folder.isEmpty() || folder in folders) current = folder
    }

    fun up() = enter(parent(current))

    fun add(key: String, folder: String = current) {
        if (folder in folders && key !in membership) membership = membership + (key to folder)
    }

    /** Import a batch in one snapshot without moving existing members or rewriting their covers. */
    fun addAll(keys: List<String>, folder: String = current) {
        if (keys.isEmpty() || folder !in folders) return
        val next = membership.toMutableMap()
        for (key in keys) if (key !in next) next[key] = folder
        membership = next
    }

    internal fun hasName(name: String) = join(current, name) in folders

    fun create(input: String, moveSelection: Set<String> = emptySet()): GalleryFolderError? {
        val name = input.trim()
        if (!validName(name) || depth(current) >= MAX_DEPTH) return GalleryFolderError.Invalid
        val path = join(current, name)
        if (path in folders) return GalleryFolderError.Exists
        if (folders.size >= MAX_FOLDERS) return GalleryFolderError.Failed
        val before = folders
        folders = folders + path
        if (moveSelection.isNotEmpty() && !move(moveSelection, path)) {
            folders = before
            return GalleryFolderError.Failed
        }
        return null
    }

    fun retain(keys: Set<String>) {
        membership = membership.filterKeys { it in keys }
        covers = validCovers(covers)
    }

    fun replaceArtwork(old: String, new: String) {
        if (old == new) return
        val folder = membership[old]
        membership = (membership - old - new).let { if (folder == null) it else it + (new to folder) }
        covers = validCovers(covers.filterValues { it != new }.mapValues { if (it.value == old) new else it.value })
    }

    internal fun setCover(folder: String, artwork: String?): Boolean {
        if (folder !in folders || (artwork != null && !inside(membership[artwork].orEmpty(), folder))) return false
        covers = if (artwork == null) covers - folder else covers + (folder to artwork)
        return true
    }

    private fun validCovers(items: Map<String, String>) = items.filter { (path, key) ->
        path in folders && inside(membership[key].orEmpty(), path)
    }

    internal fun renameError(folder: String, input: String): GalleryFolderError? {
        val name = input.trim()
        val path = join(current, name)
        return when {
            folder !in folders || parent(folder) != current -> GalleryFolderError.Failed
            !validName(name) -> GalleryFolderError.Invalid
            path != folder && path in folders -> GalleryFolderError.Exists
            else -> null
        }
    }

    internal fun rename(folder: String, input: String): Boolean {
        if (renameError(folder, input) != null) return false
        val target = join(current, input.trim())
        fun renamed(path: String) = if (inside(path, folder)) target + path.removePrefix(folder) else path
        folders = folders.mapTo(mutableSetOf(), ::renamed)
        membership = membership.mapValues { renamed(it.value) }
        covers = covers.mapKeys { renamed(it.key) }
        return true
    }

    fun restore(paths: List<String>, files: Map<String, String>, savedCovers: Map<String, String> = emptyMap()) {
        val accepted = mutableSetOf<String>()
        for (path in paths.take(MAX_FOLDERS).sortedBy(::depth)) {
            if (depth(path) > MAX_DEPTH || path.split('/').any { !validName(it) }) continue
            if (parent(path).isEmpty() || parent(path) in accepted) accepted.add(path)
        }
        folders = accepted
        membership = files.filterValues { it in accepted }
        covers = validCovers(savedCovers)
        current = ""
    }

    internal fun choices(selection: Set<String>): List<String> =
        (listOf("") + folders.sorted()).filter { canMove(selection, it) }

    private fun canMove(selection: Set<String>, destination: String): Boolean {
        if (destination == current || (destination.isNotEmpty() && destination !in folders)) return false
        val moving = selectedFolders(selection)
        if (selection.any { key ->
                if (key.startsWith(PREFIX)) key.removePrefix(PREFIX) !in moving
                else membership[key].orEmpty() != current
            }
        ) return false
        if (selection.isEmpty() || moving.any { inside(destination, it) }) return false
        return moving.all { from ->
            val target = join(destination, from.substringAfterLast('/'))
            target !in folders && folders.none {
                inside(it, from) && depth(it) + depth(target) - depth(from) > MAX_DEPTH
            }
        }
    }

    internal fun move(selection: Set<String>, destination: String): Boolean {
        if (!canMove(selection, destination)) return false
        val moving = selectedFolders(selection)
        fun relocated(path: String): String {
            val from = moving.firstOrNull { inside(path, it) } ?: return path
            return join(destination, from.substringAfterLast('/')) + path.removePrefix(from)
        }
        val next = membership.mapValues { relocated(it.value) }.toMutableMap()
        for (key in selection) {
            if (key.startsWith(PREFIX)) continue
            if (destination.isEmpty()) next.remove(key) else next[key] = destination
        }
        folders = folders.mapTo(mutableSetOf(), ::relocated)
        membership = next
        covers = validCovers(covers.mapKeys { relocated(it.key) })
        return true
    }

    /** Returns only artwork keys to forget. Folder keys never reach the platform file handler. */
    internal fun forget(selection: Set<String>): Set<String> {
        val removing = selectedFolders(selection)
        val files = selection.filterNotTo(mutableSetOf()) { it.startsWith(PREFIX) }
        if (removing.isNotEmpty()) {
            val removed = folders.filterTo(mutableSetOf()) { path -> removing.any { inside(path, it) } }
            membership.filterValues { it in removed }.keys.forEach { files.add(it) }
            folders = folders - removed
        }
        membership = membership - files
        covers = validCovers(covers)
        return files
    }

    internal fun selectedFolders(selection: Set<String>): Set<String> =
        folders.filterTo(mutableSetOf()) { parent(it) == current && PREFIX + it in selection }

    internal fun entries(artworks: List<HomeArtwork>, query: String, sort: String): List<GalleryEntry> {
        val children = artworks.groupBy { membership[it.key].orEmpty() }
        val stacks = folders.asSequence().filter { parent(it) == current }.map { path ->
            val contents = artworks.filter { inside(membership[it.key].orEmpty(), path) }
                .distinctBy { it.key }.sortedByDescending { it.modified }
            val name = path.substringAfterLast('/')
            val modified = contents.firstOrNull()?.modified ?: 0L
            val cover = covers[path]?.let { key -> contents.find { it.key == key } }
            val ordered = if (cover == null) contents else listOf(cover) + (contents - cover)
            GalleryEntry(HomeArtwork(PREFIX + path, name, modified), path, ordered)
        }.filter { it.artwork.name.contains(query.trim(), ignoreCase = true) }.toList()
        val files = galleryEntries(children[current].orEmpty(), query, sort).map { GalleryEntry(it) }
        return when (sort) {
            "NAME" -> stacks.sortedBy { it.artwork.name.lowercase() } + files
            "STROKES" -> files + stacks.sortedByDescending { it.artwork.modified }
            else -> (stacks + files).sortedByDescending { it.artwork.modified }
        }
    }

    companion object {
        const val MAX_FOLDERS = 128
        const val MAX_DEPTH = 8
        const val MAX_NAME = 80
        private const val PREFIX = "\u0000folder:"
        private fun depth(path: String) = if (path.isEmpty()) 0 else path.count { it == '/' } + 1
        private fun inside(path: String, folder: String) = path == folder || path.startsWith("$folder/")
        private fun parent(path: String) = path.substringBeforeLast('/', "")
        private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
        private fun validName(name: String) = name.length in 1..MAX_NAME && name == name.trim() &&
            !name.startsWith('.') && name.none { it.isISOControl() || it == '/' || it == '\\' }
    }
}

internal data class GalleryEntry(
    val artwork: HomeArtwork,
    val folder: String? = null,
    val children: List<HomeArtwork> = emptyList(),
)
