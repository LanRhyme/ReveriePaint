// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.DesktopTimelapseStore
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.checkDocumentSize
import com.reverie.paint.desktop.files.copyDocumentTo
import com.reverie.paint.studio.home.GalleryFileActions
import com.reverie.paint.studio.home.GalleryFolderError
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_copy_files_failed
import com.reverie.paint.studio.resources.gallery_duplicate_failed
import com.reverie.paint.studio.resources.gallery_duplicate_full
import com.reverie.paint.studio.resources.gallery_files_copied
import com.reverie.paint.studio.resources.gallery_timelapse_warning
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
    onNotice: (StringResource) -> Unit,
) = GalleryFileActions(
    validateRename = { artwork, name ->
        val reserved = (prefs.gallery + prefs.recent).toSet()
        withContext(Dispatchers.IO) { checkGalleryRename(artwork, name, reserved).error }
    },
    rename = { artwork, name, complete ->
        if (state.busy || File(artwork.key) !in prefs.gallery) complete(GalleryFolderError.Failed)
        else {
            val recordings = GalleryRecordings(prefs.recordingDirectory)
            val reserved = (prefs.gallery + prefs.recent).toSet()
            transferAsset(
                { renameGalleryFile(artwork, name, recordings, reserved) },
                failureMessage = Res.string.home_rename_error_failed,
            ) { result ->
                result.file?.let { target ->
                    val old = File(artwork.key)
                    session.references.move(old, target)
                    prefs.renamedGalleryFile(old, target)
                }
                complete(result.error)
                if (recordings.failed) onNotice(Res.string.gallery_timelapse_warning)
            }
        }
    },
    duplicate = duplicate@{ artworks ->
        if (!state.busy && artworks.isNotEmpty()) {
            val indexed = prefs.gallery.toSet()
            val selected = artworks.filter { File(it.key) in indexed }.distinctBy { it.key }
            // Refuse the whole batch before creating a temporary file or moving any recordings.
            if (selected.size > prefs.gallerySpace) {
                onNotice(Res.string.gallery_duplicate_full)
                return@duplicate
            }
            val reserved = indexed + prefs.recent
            val folder = prefs.galleryFolders.current
            val recordings = GalleryRecordings(prefs.recordingDirectory)
            transferAsset({
                selected.mapNotNull { item ->
                    try {
                        duplicateGalleryFile(item, suffix, recordings, reserved)
                    } catch (_: Exception) {
                        null
                    }
                }
            }) { copies ->
                // Preserve the original virtual collection even if the user has since changed tabs.
                if (prefs.rememberCopies(copies, folder).size != artworks.size) {
                    session.error = SessionError(Res.string.gallery_duplicate_failed)
                }
                if (recordings.failed) onNotice(Res.string.gallery_timelapse_warning)
            }
        }
    },
    copyPath = { path ->
        copyPaletteCodes(path)
        if (session.error == null) onNotice(Res.string.gallery_toast_path_copied)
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
            onNotice(Res.string.gallery_files_copied)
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
    checkDocumentSize(file)
    return file
}

private val reservedName = Regex("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])")

/** Read-only preflight for the editor. The destination can exist even when it isn't in the gallery index. */
internal fun checkGalleryRename(
    artwork: HomeArtwork, name: String, reserved: Set<File> = emptySet(),
): GalleryRenameResult {
    if (name.isBlank() || name.trim() != name || name.startsWith('.') || name.endsWith('.') ||
        name.any { it.isISOControl() || it in "/\\:*?\"<>|" } ||
        reservedName.matches(name.substringBefore('.').trimEnd())
    ) return GalleryRenameResult(error = GalleryFolderError.Invalid)
    return try {
        val source = artwork.source()
        val target = source.resolveSibling("$name.${source.extension}")
        if (target.name.toByteArray().size > 255) return GalleryRenameResult(error = GalleryFolderError.Invalid)
        // Also guard against a different directory entry pointing to the same inode.
        if (source.path != target.path && (target in reserved || Files.exists(target.toPath(), NOFOLLOW_LINKS))) {
            return GalleryRenameResult(error = GalleryFolderError.Exists)
        }
        GalleryRenameResult(file = target)
    } catch (_: Exception) {
        GalleryRenameResult(error = GalleryFolderError.Failed)
    }
}

/** One worker operation (possibly several copies) reports at most one recording warning to the gallery. */
internal class GalleryRecordings(private val root: File) {
    var failed = false
        private set

    /** The artwork is already on disk. A sidecar failure must not turn a successful file change into a retry. */
    fun transfer(source: FileVersion, target: File, move: Boolean, expected: FileVersion? = null) {
        try {
            val destination = FileVersion.observe(target, expected)
            DesktopTimelapseStore(root).use { it.transfer(source, destination, move) }
        } catch (_: Exception) {
            failed = true
        } catch (_: OutOfMemoryError) {
            failed = true
        }
    }
}

private fun HomeArtwork.version(file: File) = FileVersion.observe(file).also {
    require(it.sizeBytes == fileSize && it.modifiedMillis == modified)
}

private val File.canHaveRecording get() = extension.lowercase() in DocumentFiles.projectExtensions

internal fun renameGalleryFile(
    artwork: HomeArtwork, name: String, recordings: GalleryRecordings? = null, reserved: Set<File> = emptySet(),
): GalleryRenameResult {
    // Never trust a result from the editor. Either path may have changed since that check.
    val checked = checkGalleryRename(artwork, name, reserved)
    val target = checked.file ?: return checked
    val source = File(artwork.key)
    if (source.path == target.path) return checked
    return try {
        val before = if (recordings != null && source.canHaveRecording) artwork.version(source) else null
        // No REPLACE_EXISTING or ATOMIC_MOVE: a collision must leave both files intact.
        Files.move(source.toPath(), target.toPath())
        if (before != null) recordings?.transfer(before, target, move = true)
        checked
    } catch (_: FileAlreadyExistsException) {
        GalleryRenameResult(error = GalleryFolderError.Exists)
    } catch (_: Exception) {
        GalleryRenameResult(error = GalleryFolderError.Failed)
    }
}

internal fun duplicateGalleryFile(
    artwork: HomeArtwork, suffix: String, recordings: GalleryRecordings? = null, reserved: Set<File> = emptySet(),
): File {
    require(suffix.isNotBlank() && suffix.none { it == '/' || it == '\\' })
    val source = artwork.source()
    val version = artwork.version(source)
    val attach = recordings?.takeIf { source.canHaveRecording }
    val tmp = Files.createTempFile(source.toPath().parent, ".reverie-", ".tmp")
    var moved = false
    try {
        Files.newInputStream(source.toPath(), NOFOLLOW_LINKS).use { input ->
            Files.newOutputStream(tmp).use { out -> input.copyDocumentTo(out, artwork.fileSize) }
        }
        version.checkCurrent()
        for (number in 1..999) {
            val index = if (number == 1) "" else " $number"
            val target = source.resolveSibling("${source.nameWithoutExtension}$suffix$index.${source.extension}")
            // Keep a missing or temporarily offline artwork's path and cover reserved.
            if (target in reserved) continue
            // Bind a recording to this exact copy, even if another writer replaces it with identical data.
            val expected = if (attach != null) FileVersion.absent(target.toPath()).replacement(tmp) else null
            try {
                Files.move(tmp, target.toPath())
            } catch (_: FileAlreadyExistsException) {
                continue
            }
            moved = true
            attach?.transfer(version, target, move = false, expected = expected)
            return target
        }
        error("No free copy name")
    } finally {
        if (!moved) Files.deleteIfExists(tmp)
    }
}
