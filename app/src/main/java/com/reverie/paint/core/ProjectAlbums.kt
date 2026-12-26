/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.core.sync.SyncEngine
import com.reverie.paint.model.PROJECT_ARTWORK_EXTENSIONS
import com.reverie.paint.model.Project
import com.reverie.paint.model.ProjectRenameError
import com.reverie.paint.model.resolveUniqueMoveDestination
import com.reverie.paint.model.validateProjectName
import java.io.File
import java.util.UUID

/** A gallery page contains direct children. A folder card contains artwork only, including descendants. */
internal class ProjectAlbums(val root: File) {
    fun directory(path: String?): File? {
        val dir = path?.let(::File) ?: root
        if (!dir.isDirectory || !dir.startsWith(root) || dir.normalize() != dir) return null
        return runCatching {
            dir.takeIf { it.canonicalFile == root.canonicalFile.resolve(it.relativeTo(root)) }
        }.getOrNull()
    }

    fun parent(path: String): File = directory(path)?.parentFile?.takeIf { it.startsWith(root) } ?: root

    fun folder(dir: File, items: List<Project> = emptyList()) = Project(
        name = dir.name,
        filePath = dir.absolutePath,
        folderPath = dir.absolutePath,
        isFolder = true,
        items = items,
        previewPath = items.firstOrNull()?.previewPath.orEmpty(),
        lastModified = maxOf(dir.lastModified(), items.maxOfOrNull { it.lastModified } ?: 0L),
    )

    fun nameError(parent: File, name: String): ProjectRenameError? {
        validateProjectName(name)?.let { return it }
        val child = parent.resolve(name.trim())
        if (!SyncEngine.isAlbumPath(child.relativeTo(root).invariantSeparatorsPath)) {
            return ProjectRenameError.INVALID_CHARS
        }
        return null
    }

    fun create(parent: File, name: String): ProjectRenameError? {
        if (directory(parent.path) == null) return ProjectRenameError.SOURCE_MISSING
        nameError(parent, name)?.let { return it }
        val dir = parent.resolve(name.trim())
        if (dir.exists()) return ProjectRenameError.ALREADY_EXISTS
        return if (dir.mkdir()) null else ProjectRenameError.IO_FAILED
    }

    fun move(source: File, destination: File): File? {
        val dir = directory(destination.path) ?: return null
        val target = if (source.isDirectory) {
            if (source == root || directory(source.path) == null || dir.startsWith(source)) return null
            if (nameError(dir, source.name) != null) return null
            dir.resolve(source.name)
        } else {
            resolveUniqueMoveDestination(source, dir) ?: return null
        }
        if (target.exists() || !source.renameTo(target)) return null
        return target
    }

    fun choices(current: String?, selected: List<Project>): List<Pair<String, Int>> {
        val excluded = selected.filter { it.isFolder }.map { File(it.filePath) }
        val counts = linkedMapOf<File, Int>()
        root.walkTopDown().onEnter { dir ->
            (dir !in excluded && directory(dir.path) != null).also { if (it) counts[dir] = 0 }
        }.forEach { file ->
            if (file.isArtwork()) {
                val parent = file.parentFile ?: return@forEach
                counts[parent] = counts.getValue(parent) + 1
            }
        }
        for ((dir, count) in counts.entries.toList().asReversed()) {
            val parent = dir.parentFile ?: continue
            if (dir != root) counts[parent] = counts.getValue(parent) + count
        }
        return counts.filterKeys { it != root && it.path != current }
            .map { (dir, count) -> dir.relativeTo(root).invariantSeparatorsPath to count }
            .sortedBy { it.first.lowercase() }
    }

    private fun File.isArtwork() = isFile && extension.lowercase() in PROJECT_ARTWORK_EXTENSIONS

    private fun cover(dir: File): String? = runCatching {
        dir.resolve(".cover").takeIf { it.isFile && it.length() <= 4096 }?.readText()?.trim()
    }.getOrNull()

    fun updateCovers(old: File, target: File?) {
        var ancestor = old.parentFile
        while (ancestor != null && ancestor != root && directory(ancestor.path) != null) {
            val dir = ancestor
            val path = cover(dir)
            if (path != null) {
                val selected = dir.resolve(path)
                if (selected.startsWith(old)) {
                    val moved = target?.resolve(selected.relativeTo(old))
                    val marker = dir.resolve(".cover")
                    if (moved == null || !moved.startsWith(dir)) marker.delete()
                    else runCatching { marker.writeText(moved.relativeTo(dir).invariantSeparatorsPath) }
                }
            }
            ancestor = dir.parentFile
        }
    }

    fun page(dir: File, parse: (File) -> Project): List<Project> {
        val chosen = cover(dir)
        return dir.listFiles()?.newestProjectsFirst().orEmpty().mapNotNull { entry ->
            when {
                entry.isDirectory && directory(entry.path) != null -> {
                    val pinned = cover(entry)
                    val artworks = entry.walkTopDown().onEnter { directory(it.path) != null }
                        .filter { it.isArtwork() }
                        .map { file ->
                            val artwork = parse(file)
                            if (pinned != null && file.relativeTo(entry).invariantSeparatorsPath == pinned) {
                                artwork.copy(isFolderCover = true)
                            } else artwork
                        }
                        .sortedWith(
                            compareByDescending<Project> { it.isFolderCover }
                                .thenByDescending { it.previewPath.isNotEmpty() }
                                .thenByDescending { it.lastModified },
                        ).toList()
                    folder(entry, artworks)
                }
                entry.isArtwork() -> parse(entry).let { if (entry.name == chosen) it.copy(isFolderCover = true) else it }
                else -> null
            }
        }
    }
}

internal fun projectThumbnail(cacheDir: File, file: File): File {
    val key = UUID.nameUUIDFromBytes(file.absolutePath.toByteArray())
    return File(cacheDir, "${key}_thumb.png")
}
