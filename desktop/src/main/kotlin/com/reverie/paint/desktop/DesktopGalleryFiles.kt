// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.checkFileSize
import com.reverie.paint.studio.home.GalleryFileActions
import com.reverie.paint.studio.home.GalleryFolderError
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_copy_files_failed
import com.reverie.paint.studio.resources.gallery_duplicate_failed
import com.reverie.paint.studio.resources.gallery_files_copied
import com.reverie.paint.studio.resources.gallery_toast_path_copied
import com.reverie.paint.studio.resources.home_rename_error_failed
import com.reverie.paint.studio.resources.shortcut_clipboard_unavailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

internal fun DesktopController.galleryFileActions(
    suffix: String,
    clipboard: () -> Clipboard = { Toolkit.getDefaultToolkit().systemClipboard },
    onCopied: (StringResource) -> Unit,
) = GalleryFileActions(
    validateRename = { artwork, name ->
        withContext(Dispatchers.IO) { checkGalleryRename(artwork, name).error }
    },
    rename = { artwork, name, complete ->
        if (state.busy || File(artwork.key) !in prefs.gallery) complete(GalleryFolderError.Failed)
        else transferAsset({ renameGalleryFile(artwork, name) }, failureMessage = Res.string.home_rename_error_failed) {
            it.file?.let { target ->
                val old = File(artwork.key)
                session.references.move(old, target)
                prefs.renamedGalleryFile(old, target)
            }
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
        if (session.error == null) onCopied(Res.string.gallery_toast_path_copied)
    },
    copyFiles = { artworks ->
        val indexed = prefs.gallery.toSet()
        transferAsset(
            { galleryFileTransfer(artworks, indexed) }, failureMessage = Res.string.gallery_copy_files_failed,
        ) { transfer ->
            try {
                clipboard().setContents(transfer, null)
            } catch (_: Exception) {
                session.error = SessionError(Res.string.shortcut_clipboard_unavailable)
                return@transferAsset
            }
            onCopied(Res.string.gallery_files_copied)
        }
    },
)

/** Publish only a complete, validated selection. Never fall back to plain text paths. */
internal fun galleryFileTransfer(artworks: List<HomeArtwork>, indexed: Set<File>): Transferable {
    require(artworks.isNotEmpty())
    val files = artworks.map { item ->
        require(File(item.key) in indexed)
        item.source()
    }
    require(files.distinct().size == files.size)
    return object : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
        override fun getTransferData(flavor: DataFlavor): Any {
            if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
            return ArrayList(files)
        }
    }
}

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

/** Read-only preflight for the editor. The destination can exist even when it isn't in the gallery index. */
internal fun checkGalleryRename(artwork: HomeArtwork, name: String): GalleryRenameResult {
    if (name.isBlank() || name.trim() != name || name.startsWith('.') || name.endsWith('.') ||
        name.any { it.isISOControl() || it in "/\\:*?\"<>|" } ||
        reservedName.matches(name.substringBefore('.').trimEnd())
    ) return GalleryRenameResult(error = GalleryFolderError.Invalid)
    return try {
        val source = artwork.source()
        val target = source.resolveSibling("$name.${source.extension}")
        if (target.name.toByteArray().size > 255) return GalleryRenameResult(error = GalleryFolderError.Invalid)
        // Also guard against a different directory entry pointing to the same inode.
        if (source.path != target.path && Files.exists(target.toPath(), NOFOLLOW_LINKS)) {
            return GalleryRenameResult(error = GalleryFolderError.Exists)
        }
        GalleryRenameResult(file = target)
    } catch (_: Exception) {
        GalleryRenameResult(error = GalleryFolderError.Failed)
    }
}

internal fun renameGalleryFile(artwork: HomeArtwork, name: String): GalleryRenameResult {
    // Never trust a result from the editor. Either path may have changed since that check.
    val checked = checkGalleryRename(artwork, name)
    val target = checked.file ?: return checked
    val source = File(artwork.key)
    if (source.path == target.path) return checked
    return try {
        // No REPLACE_EXISTING or ATOMIC_MOVE: a collision must leave both files intact.
        Files.move(source.toPath(), target.toPath())
        checked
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
