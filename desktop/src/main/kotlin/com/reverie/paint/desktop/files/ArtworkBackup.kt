// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.backup.ArtworkArchive
import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.BackupFileEntry
import com.reverie.paint.model.backup.BackupManifest
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.HexFormat

/** Only from an explicit file selection. Never consult the current document, gallery or recovery sessions. */
internal class ArtworkBackupPlan(
    internal val manifest: BackupManifest,
    internal val sources: Map<String, FileVersion> = emptyMap(),
    internal val archive: FileVersion? = null,
) {
    val autosaves = manifest.autosaves.size
    val files = manifest.projects.size + autosaves
    val bytes = manifest.projects.sumOf { it.size } + manifest.autosaves.sumOf { it.size }
}

private fun <T> artworkIO(error: FileError, action: () -> T): T = try {
    fileIO(error, action)
} catch (e: FileFailure) {
    // File readers and the no-replace publisher wrap exceptions at their own boundaries.
    val cancel = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<TimelineCancelled>().firstOrNull()
    throw cancel ?: e
}

private fun File.artworkVersion(extension: String): FileVersion {
    if (!this.extension.equals(extension, true)) fail(FileError.EXTENSION)
    val version = FileVersion.observe(absoluteFile.normalize())
    if (!Files.isRegularFile(version.path, NOFOLLOW_LINKS)) fail(FileError.CHANGED)
    if (!version.hasData) fail(FileError.DAMAGED)
    return version
}

private fun FileVersion.openOriginal(): InputStream {
    checkCurrent()
    return Files.newInputStream(path, NOFOLLOW_LINKS)
}

private fun FileVersion.digest(size: Long, task: TimelineTask): String {
    val digest = MessageDigest.getInstance("SHA-256")
    openOriginal().use { input ->
        val buffer = ByteArray(64 * 1024)
        var left = size
        while (left > 0L) {
            task.checkActive()
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (count <= 0) fail(FileError.CHANGED)
            digest.update(buffer, 0, count)
            left -= count
        }
        if (input.read() != -1) fail(FileError.CHANGED)
    }
    checkCurrent()
    return HexFormat.of().formatHex(digest.digest())
}

// Decoding may report progress for individual frames. Only whole artworks advance the backup progress bar.
private fun TimelineTask.verifier() = TimelineTask(stopRequested = { checkActive(); false })

/** Engine thread. Validate without installing, importing or re-encoding any of the selected files. */
internal fun planArtworkBackup(sources: List<File>, task: TimelineTask): ArtworkBackupPlan =
    artworkIO(FileError.DAMAGED) {
        task.checkActive()
        if (sources.size !in 1..ArtworkArchive.MAX_ARTWORKS) fail(FileError.LIMIT)
        val versions = linkedMapOf<String, FileVersion>()
        val counts = mutableMapOf<String, Int>()
        var total = 0L
        // Resolve collisions without embedding parents or absolute paths from this computer.
        for (file in sources.distinctBy { it.absoluteFile.normalize() }) {
            task.checkActive()
            val version = file.artworkVersion("revp")
            val size = checkNotNull(version.sizeBytes)
            if (size > ArtworkArchive.MAX_FILE_BYTES || size > ArtworkArchive.MAX_TOTAL_BYTES - total) {
                fail(FileError.LIMIT)
            }
            total += size
            val key = ArtworkArchive.pathKey(file.name)
            val ordinal = counts.getOrDefault(key, 0) + 1
            counts[key] = ordinal
            versions[if (ordinal == 1) file.name else "$ordinal/${file.name}"] = version
        }
        task.report(0, versions.size)
        val entries = versions.entries.mapIndexed { index, (path, version) ->
            val size = checkNotNull(version.sizeBytes)
            version.checkCurrent()
            checkGalleryDocument(version.path.toFile(), task.verifier())
            val entry = BackupFileEntry(path, size, version.digest(size, task))
            task.report(index + 1, versions.size)
            entry
        }
        val manifest = BackupManifest(
            categories = listOf(BackupCategory.PROJECTS.id), projects = entries, totalFilesBytes = total,
        )
        ArtworkArchive.validate(manifest)
        ArtworkBackupPlan(manifest, versions)
    }

internal fun inspectArtworkBackup(archive: File, task: TimelineTask): ArtworkBackupPlan =
    artworkIO(FileError.DAMAGED) {
        task.checkActive()
        val version = archive.artworkVersion("revpbak")
        val manifest = ArtworkArchive.inspect(version.path.toFile(), task::checkActive)
        version.checkCurrent()
        task.checkActive()
        ArtworkBackupPlan(manifest, archive = version)
    }

internal fun writeArtworkBackup(plan: ArtworkBackupPlan, archive: File, task: TimelineTask): Unit =
    artworkIO(FileError.WRITE) {
        if (plan.archive != null || plan.sources.isEmpty()) fail(FileError.CHANGED)
        if (!archive.extension.equals("revpbak", true)) fail(FileError.EXTENSION)
        val target = FileVersion.absent(archive.absoluteFile.normalize().toPath())
        task.report(0, plan.files)
        writeNewCopy(target) { output ->
            var index = 0
            ArtworkArchive.write(output, plan.manifest, open = { entry ->
                task.report(index++, plan.files)
                plan.sources.getValue(entry.relativePath).openOriginal()
            }, checkActive = task::checkActive)
            task.report(plan.files, plan.files)
            plan.sources.values.forEach { it.checkCurrent() }
            task.checkActive()
        }
    }

/** Publish a new subdirectory only after every file, checksum and layer tree has been verified. */
internal fun restoreArtworkBackup(plan: ArtworkBackupPlan, directory: File, task: TimelineTask): File =
    artworkIO(FileError.WRITE) {
        val source = plan.archive ?: fail(FileError.CHANGED)
        val steps = plan.files * 2
        task.report(0, steps)
        source.checkCurrent()
        ArtworkRestoreTree.open(directory, plan.bytes).use { tree ->
            var count = 0
            artworkIO(FileError.DAMAGED) {
                ArtworkArchive.extract(source.path.toFile(), plan.manifest, consume = { category, entry, input ->
                    task.checkActive()
                    tree.copy(category, entry, input)
                    task.report(++count, steps)
                }, checkActive = task::checkActive)
            }
            if (count != plan.files) fail(FileError.DAMAGED)
            tree.publish(task, source::checkCurrent) { item ->
                checkGalleryDocument(item, task.verifier())
                task.report(++count, steps)
            }
        }
    }
