// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.checkFileSize
import com.reverie.paint.studio.home.GalleryFileActions
import com.reverie.paint.studio.home.GalleryFolderError
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_duplicate_failed
import com.reverie.paint.studio.resources.home_rename_error_failed
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

internal fun DesktopController.galleryFileActions(suffix: String, onCopied: () -> Unit) = GalleryFileActions(
    rename = { artwork, name, complete ->
        if (state.busy || File(artwork.key) !in prefs.gallery) complete(GalleryFolderError.Failed)
        else transferAsset({ renameGalleryFile(artwork, name) }, failureMessage = Res.string.home_rename_error_failed) {
            it.file?.let { target -> prefs.renamedGalleryFile(File(artwork.key), target) }
            complete(it.error)
        }
    },
    duplicate = { artworks ->
        if (!state.busy && artworks.isNotEmpty()) {
            val selected = artworks.filter { File(it.key) in prefs.gallery }.distinctBy { it.key }
            val folder = prefs.galleryFolders.current
            transferAsset({
                selected.mapNotNull { item ->
                    try {
                        duplicateGalleryFile(item, suffix)
                    } catch (_: Exception) {
                        null
                    }
                }
            }) { copies ->
                // Preserve the original virtual collection even if the user has since changed tabs.
                for (copy in copies.asReversed()) prefs.rememberProject(copy, folder)
                if (copies.size != artworks.size) session.error = SessionError(Res.string.gallery_duplicate_failed)
            }
        }
    },
    copyPath = { path ->
        copyPaletteCodes(path)
        if (session.error == null) onCopied()
    },
)

internal data class GalleryRenameResult(val file: File? = null, val error: GalleryFolderError? = null)

/** On disk only explicitly opened regular files may be changed. Reject stale gallery thumbnails. */
private fun HomeArtwork.source(): File {
    val file = File(key)
    require(file.isAbsolute && file.extension.lowercase() in DocumentFiles.openExtensions)
    val info = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    require(info.isRegularFile && info.size() == fileSize && info.lastModifiedTime().toMillis() == modified)
    checkFileSize(file)
    return file
}

private val reservedName = Regex("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])")

internal fun renameGalleryFile(artwork: HomeArtwork, name: String): GalleryRenameResult {
    if (name.isBlank() || name.trim() != name || name.startsWith('.') || name.endsWith('.') ||
        name.any { it.isISOControl() || it in "/\\:*?\"<>|" } ||
        reservedName.matches(name.substringBefore('.').trimEnd())
    ) return GalleryRenameResult(error = GalleryFolderError.Invalid)
    return try {
        val source = artwork.source()
        val target = source.resolveSibling("$name.${source.extension}")
        if (target.name.toByteArray().size > 255) return GalleryRenameResult(error = GalleryFolderError.Invalid)
        if (source.path != target.path) {
            // Also guard against a different directory entry pointing to the same inode.
            if (Files.exists(target.toPath(), NOFOLLOW_LINKS)) {
                return GalleryRenameResult(error = GalleryFolderError.Exists)
            }
            // No REPLACE_EXISTING or ATOMIC_MOVE: a collision must leave both files intact.
            Files.move(source.toPath(), target.toPath())
        }
        GalleryRenameResult(file = target)
    } catch (_: FileAlreadyExistsException) {
        GalleryRenameResult(error = GalleryFolderError.Exists)
    } catch (_: Exception) {
        GalleryRenameResult(error = GalleryFolderError.Failed)
    }
}

internal fun duplicateGalleryFile(artwork: HomeArtwork, suffix: String): File {
    require(suffix.isNotBlank() && suffix.none { it == '/' || it == '\\' })
    val source = artwork.source()
    val version = FileVersion.observe(source)
    val tmp = Files.createTempFile(source.toPath().parent, ".reverie-", ".tmp")
    try {
        Files.newInputStream(source.toPath(), NOFOLLOW_LINKS).use { input ->
            Files.newOutputStream(tmp).use { out ->
                val buffer = ByteArray(64 * 1024)
                var remaining = artwork.fileSize
                while (remaining > 0L) {
                    val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    check(count > 0)
                    out.write(buffer, 0, count)
                    remaining -= count
                }
                check(input.read() == -1)
            }
        }
        version.checkCurrent()
        for (number in 1..999) {
            val index = if (number == 1) "" else " $number"
            val target = source.resolveSibling("${source.nameWithoutExtension}$suffix$index.${source.extension}")
            try {
                Files.move(tmp, target.toPath())
                return target
            } catch (_: FileAlreadyExistsException) {
                continue
            }
        }
        error("No free copy name")
    } finally {
        Files.deleteIfExists(tmp)
    }
}
