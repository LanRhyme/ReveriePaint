// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.backup.ArtworkArchive
import com.reverie.paint.model.backup.BackupFileEntry
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes

/** A private staging tree in the chosen directory. Nothing is merged into an existing project tree. */
internal class ArtworkRestoreTree private constructor(
    private val parent: Directory,
    private val root: Path,
) : AutoCloseable {
    private class Directory(val path: Path) {
        private val identity = key()

        private fun key(): Any {
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            if (!attributes.isDirectory || attributes.isSymbolicLink || attributes.isOther) fail(FileError.CHANGED)
            return attributes.entryKey(path) ?: attributes.creationTime()
        }

        fun check() {
            if (key() != identity) fail(FileError.CHANGED)
        }

        fun allowOnly(child: Path?) {
            check()
            Files.newDirectoryStream(path).use { entries ->
                val iterator = entries.iterator()
                if (child != null && (!iterator.hasNext() || iterator.next() != child)) fail(FileError.CHANGED)
                if (iterator.hasNext()) fail(FileError.CHANGED)
            }
        }
    }

    companion object {
        fun open(directory: File, bytes: Long): ArtworkRestoreTree {
            val folder = Directory(directory.absoluteFile.normalize().toPath())
            folder.allowOnly(null)
            val available = Files.getFileStore(folder.path).usableSpace
            if (available in 1L until bytes) fail(FileError.WRITE)
            val root = Files.createTempDirectory(folder.path, ".reverie-artwork-")
            return try {
                ArtworkRestoreTree(folder, root)
            } catch (failure: Exception) {
                Files.deleteIfExists(root)
                throw failure
            }
        }
    }

    private val directories = linkedMapOf(root to Directory(root))
    private val files = linkedMapOf<Path, FileVersion>()
    private var published = false

    private fun checkParents(path: Path, create: Boolean = false) {
        parent.check()
        directories.getValue(root).check()
        var folder = root
        for (part in root.relativize(path)) {
            folder = folder.resolve(part)
            directories.getOrPut(folder) {
                if (!create) fail(FileError.CHANGED)
                Directory(Files.createDirectory(folder))
            }.check()
        }
    }

    fun copy(category: String, entry: BackupFileEntry, input: InputStream): Unit = fileIO(FileError.WRITE) {
        if (published || category !in setOf("projects", "autosave")) fail(FileError.DAMAGED)
        ArtworkArchive.pathKey(entry.relativePath)
        val output = root.resolve(category).resolve(entry.relativePath).normalize()
        if (!output.startsWith(root.resolve(category))) fail(FileError.DAMAGED)
        checkParents(output.parent, create = true)
        val stream = FileChannel.open(output, WRITE, CREATE_NEW, NOFOLLOW_LINKS)
        val key = try {
            fileKey(output)
        } catch (failure: Exception) {
            stream.close()
            throw failure
        }
        try {
            stream.use {
                input.copyDocumentTo(Channels.newOutputStream(it), entry.size)
                it.force(true)
            }
        } finally {
            // Keep even a partially copied entry in the cleanup list.
            checkParents(output.parent)
            if (fileKey(output) != key) fail(FileError.CHANGED)
            files[output] = FileVersion.observe(output.toFile())
        }
    }

    private fun fileKey(path: Path): Any {
        val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!attributes.isRegularFile) fail(FileError.CHANGED)
        return attributes.entryKey(path) ?: attributes.creationTime()
    }

    fun publish(task: TimelineTask, checkSource: () -> Unit, verify: (File) -> Unit): File {
        if (published || files.isEmpty()) fail(FileError.CHANGED)
        // The archive reader has verified every byte before we invoke any REVP decoders.
        for ((path, version) in files) {
            task.checkActive()
            checkParents(path.parent)
            version.checkCurrent()
            verify(path.toFile())
        }
        parent.allowOnly(root)
        // Reject additions, missing files and swapped directories, including newly inserted links.
        var visited = 0
        Files.walk(root).use { entries ->
            for (path in entries) {
                task.checkActive()
                val folder = directories[path]
                if (folder != null) folder.check() else (files[path] ?: fail(FileError.CHANGED)).checkCurrent()
                visited++
            }
        }
        if (visited != files.size + directories.size) fail(FileError.CHANGED)
        val target = parent.path.resolve("ReveriePaint")
        task.checkActive()
        checkSource()
        // ATOMIC_MOVE may replace an existing destination. Do not grant that permission.
        Files.move(root, target)
        published = true
        return target.toFile()
    }

    override fun close() {
        if (published) return
        // Do not walk an untrusted replacement, or delete anything we did not create.
        fun remove(path: Path, check: () -> Unit) {
            try {
                if (path != root) checkParents(path.parent) else parent.check()
                check()
                Files.deleteIfExists(path)
            } catch (_: IOException) {
                // A changed entry stays put. Never mask the original read, write or cancellation error.
            }
        }
        files.forEach { (path, version) -> remove(path, version::checkCurrent) }
        directories.values.toList().asReversed().forEach { folder -> remove(folder.path, folder::check) }
    }
}
