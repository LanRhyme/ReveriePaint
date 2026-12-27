// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.home.GalleryFolders
import java.io.File
import java.util.Properties

/** Parent indices keep the settings bounded even when many stacks share a long path. */
internal fun Properties.storeGalleryFolders(folders: GalleryFolders, gallery: List<File>) {
    val paths = folders.folders.sorted()
    val indices = paths.withIndex().associate { it.value to it.index }
    val files = gallery.withIndex().associate { it.value.path to it.index }
    paths.forEachIndexed { index, path ->
        folders.covers[path]?.let(files::get)?.let { setProperty("gallery_cover_$index", it.toString()) }
        setProperty("gallery_folder_$index", path.substringAfterLast('/'))
        val parent = indices[path.substringBeforeLast('/', "")]
        if (parent != null) setProperty("gallery_parent_$index", parent.toString())
    }
    gallery.forEachIndexed { index, file ->
        val folder = folders.membership[file.path] ?: return@forEachIndexed
        indices[folder]?.let { setProperty("gallery_member_$index", it.toString()) }
    }
}

internal fun Properties.restoreGalleryFolders(folders: GalleryFolders, gallery: List<File>) {
    val paths = mutableMapOf<Int, String>()
    for (index in 0 until GalleryFolders.MAX_FOLDERS) {
        val name = getProperty("gallery_folder_$index") ?: continue
        if (name.length !in 1..GalleryFolders.MAX_NAME || '/' in name) continue
        val parent = getProperty("gallery_parent_$index")
        if (parent == null) {
            paths[index] = name
        } else {
            // Sorted parents must precede their children. Ignore missing parents and cycles.
            val owner = parent.toIntOrNull()?.let(paths::get) ?: continue
            if (owner.count { it == '/' } >= GalleryFolders.MAX_DEPTH - 1) continue
            paths[index] = "$owner/$name"
        }
    }
    val known = gallery.mapTo(mutableSetOf()) { it.path }
    val membership = mutableMapOf<String, String>()
    // A damaged gallery entry can have been skipped during restore. Match by its original path.
    for (key in stringPropertyNames()) {
        if (!key.startsWith("gallery_member_")) continue
        val index = key.removePrefix("gallery_member_").toIntOrNull() ?: continue
        val path = getProperty("gallery_$index") ?: continue
        val target = getProperty(key).toIntOrNull()?.let(paths::get) ?: continue
        if (path in known) membership[path] = target
    }
    val covers = buildMap {
        for ((index, folder) in paths) {
            val member = getProperty("gallery_cover_$index")?.toIntOrNull() ?: continue
            val key = getProperty("gallery_$member") ?: continue
            if (key in known) put(folder, key)
        }
    }
    folders.restore(paths.values.toList(), membership, covers)
}
