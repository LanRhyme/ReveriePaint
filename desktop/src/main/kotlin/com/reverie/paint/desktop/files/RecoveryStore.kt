// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.SnapshotLimits
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.ConcurrentHashMap

private fun recoveryDirectory(): File {
    val windows = System.getProperty("os.name").startsWith("Windows")
    val variable = if (windows) "LOCALAPPDATA" else "XDG_STATE_HOME"
    val fallback = if (windows) "AppData/Local" else ".local/state"
    val base = System.getenv(variable)?.let(::File)?.takeIf { it.isAbsolute }
        ?: File(System.getProperty("user.home"), fallback)
    return base.resolve("ReveriePaint/recovery")
}

/**
 * One engine worker owns one store. Each process writes its own atomically published ORA snapshots.
 * The lock is a sibling of the document so a rename never releases it or blocks saving on Windows.
 */
internal class RecoveryStore(private val directory: File = recoveryDirectory()) : AutoCloseable {
    private var current: Lease? = null
    private var closed = false
    private val offered = mutableMapOf<Path, Stamp>()

    private data class Stamp(val modified: FileTime, val size: Long, val key: Any?)

    private fun root(): Path {
        if (closed) fail(FileError.RECOVERY)
        return Files.createDirectories(directory.toPath()).toRealPath()
    }

    /** Never clear an older checkpoint until its replacement is safely on disk. */
    fun checkpoint(
        metadata: RasterMetadata? = null, maxSnapshots: Int = 1,
    ): Unit = fileIO(FileError.RECOVERY) {
        if (current?.ownsSession() == false) {
            val lost = current
            current = null
            lost?.close()
        }
        val lease = current ?: run {
            val session = Files.createTempDirectory(root(), "session-")
            (acquire(session, create = true) ?: fail(FileError.RECOVERY)).also { current = it }
        }
        val keep = maxSnapshots.coerceIn(1, SnapshotLimits.MAX)
        val path = if (keep == 1) lease.work else lease.nextSnapshot()
        // Only overwrite a copy we published ourselves. A newly selected slot must still be absent.
        val expected = lease.published[path]?.takeUnless { Files.notExists(path, NOFOLLOW_LINKS) }
            ?: FileVersion.absent(path)
        val saved = DocumentFiles.saveProject(path.toFile(), null, metadata, expected)
        lease.published.remove(path)
        lease.published[path] = saved
        trim(lease, keep)
    }

    // Evict in publication order, even when the filesystem clock is coarse or changes mid-session.
    private fun trim(lease: Lease, keep: Int) {
        while (lease.published.size > keep) {
            val (path, expected) = lease.published.entries.first()
            if (!lease.ownsSession()) fail(FileError.RECOVERY)
            if (!Files.notExists(path, NOFOLLOW_LINKS)) {
                expected.checkCurrent()
                Files.delete(path)
            }
            lease.published.remove(path)
        }
    }

    fun clear(): Unit = fileIO(FileError.RECOVERY) {
        current?.takeIf { it.ownsSession() }?.let {
            trim(it, 0)
            it.removeTemps()
        }
    }

    /** Version handles expire when the worker replaces, trims or clears the checkpoint. */
    fun snapshots(): List<FileVersion> = current?.published?.values?.reversed().orEmpty()

    /** A history copy is independent of both the live document and the recovery store. */
    fun copySnapshot(snapshot: FileVersion, destination: FileVersion): Unit = fileIO(FileError.RECOVERY) {
        val lease = current ?: fail(FileError.RECOVERY)
        if (!lease.ownsSession() || lease.published[snapshot.path] !== snapshot) fail(FileError.CHANGED)
        val output = destination.path
        if (!output.toFile().extension.equals("ora", true)) fail(FileError.EXTENSION)
        if (destination.exists || output.parent.toRealPath().startsWith(root())) fail(FileError.CHANGED)
        snapshot.checkCurrent()
        atomicWrite(output.toFile(), destination) { stream ->
            Files.newInputStream(snapshot.path, NOFOLLOW_LINKS).use { it.copyTo(stream) }
            snapshot.checkCurrent()
        }
    }

    data class Draft(val file: File, val modifiedMillis: Long, val sizeBytes: Long)

    /** Use the same scan for the prompt metadata and the version checked on restore. */
    fun startupDraft(): Draft? = abandoned().firstNotNullOfOrNull { file ->
        val entry = offered.getValue(file.toPath())
        if (entry.size > 0L) Draft(file, entry.modified.toMillis(), entry.size) else null
    }

    fun abandoned(restored: File? = null): List<File> = fileIO(FileError.RECOVERY) {
        // Reopening history must not authorize deletion of a replacement for the copy we restored.
        val pinned = restored?.toPath()?.toAbsolutePath()?.normalize()
        val original = pinned?.let { offered[it] }
        offered.clear()
        if (pinned != null && original != null) offered[pinned] = original
        Files.newDirectoryStream(root(), "session-*").use { sessions ->
            for (session in sessions) {
                try {
                    if (!Files.isDirectory(session, NOFOLLOW_LINKS)) continue
                    val marker = session.resolve(LOCK)
                    // Only published sessions are eligible. The owner marks it after taking the lock.
                    if (!Files.isRegularFile(marker, NOFOLLOW_LINKS) || Files.size(marker) != 1L) continue
                    acquire(session)?.use { lease ->
                        lease.removeTemps()
                        Files.newDirectoryStream(session, "work*.ora").use { files ->
                            for (path in files) {
                                if (path != lease.work && !SNAPSHOT.matches(path.fileName.toString())) continue
                                if (path != pinned && Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                                    offered[path] = stamp(path)
                                }
                            }
                        }
                    }
                } catch (_: NoSuchFileException) {
                    // Another instance cleared or discarded its copy during this scan.
                }
            }
        }
        offered.entries.filterNot { it.key == pinned }.sortedWith(
            compareByDescending<Map.Entry<Path, Stamp>> { it.value.modified }
                .thenByDescending { it.key.fileName.toString() },
        ).map { it.key.toFile() }
    }

    fun requireOffered(file: File): Unit = fileIO(FileError.RECOVERY) {
        val path = file.toPath().toAbsolutePath().normalize()
        val previous = offered[path] ?: fail(FileError.RECOVERY)
        if (!Files.isDirectory(path.parent, NOFOLLOW_LINKS) || stamp(path) != previous) fail(FileError.CHANGED)
    }

    /** Only delete a copy returned by this store's scan, provided it is still that same file. */
    fun discard(file: File): Unit = fileIO(FileError.RECOVERY) {
        val path = file.toPath().toAbsolutePath().normalize()
        val previous = offered[path] ?: fail(FileError.RECOVERY)
        if (path.parent.parent != root() || !Files.isDirectory(path.parent, NOFOLLOW_LINKS)) fail(FileError.RECOVERY)
        val lease = acquire(path.parent) ?: fail(FileError.RECOVERY)
        lease.use {
            if (stamp(path) != previous) fail(FileError.RECOVERY)
            Files.delete(path)
            offered.remove(path)
            lease.removeTemps()
        }
    }

    private fun stamp(path: Path): Stamp {
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!attrs.isRegularFile) fail(FileError.RECOVERY)
        return Stamp(attrs.lastModifiedTime(), attrs.size(), attrs.fileKey())
    }

    override fun close(): Unit = fileIO(FileError.RECOVERY) {
        closed = true
        offered.clear()
        val lease = current
        current = null
        lease?.use { it.removeTemps() }
    }

    private class Lease(private val session: Path, private val lock: FileLock) : AutoCloseable {
        val work: Path = session.resolve("work.ora")
        val published = linkedMapOf<Path, FileVersion>()
        private var serial = 0L

        fun nextSnapshot(): Path {
            val path = session.resolve("work-${(++serial).toString().padStart(12, '0')}.ora")
            if (!Files.notExists(path, NOFOLLOW_LINKS)) fail(FileError.RECOVERY)
            return path
        }

        private val marker = session.resolve(LOCK)
        private val key = Files.readAttributes(marker, BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey()

        fun ownsSession(): Boolean = lock.isValid && Files.isDirectory(session, NOFOLLOW_LINKS) &&
            Files.isRegularFile(marker, NOFOLLOW_LINKS) &&
            Files.readAttributes(marker, BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey() == key

        fun removeTemps() {
            if (!ownsSession()) return
            Files.newDirectoryStream(session, ".reverie-*.tmp").use { files ->
                for (path in files) {
                    if (Files.isRegularFile(path, NOFOLLOW_LINKS)) Files.deleteIfExists(path)
                }
            }
        }

        override fun close() {
            try {
                val clean = try {
                    ownsSession() && Files.notExists(work, NOFOLLOW_LINKS)
                } finally {
                    lock.channel().close()
                }
                if (clean) {
                    if (Files.newDirectoryStream(session).use { it.all { item -> item == marker } }) {
                        Files.deleteIfExists(marker)
                        Files.deleteIfExists(session)
                    }
                }
            } finally {
                held.remove(session)
            }
        }
    }

    private companion object {
        const val LOCK = "session.lock"
        val SNAPSHOT = Regex("work-[0-9]{12}[.]ora")

        // Closing even a second descriptor for a file can release this JVM's POSIX lock.
        // Keep concurrent windows and probes in this process from opening it twice.
        val held = ConcurrentHashMap.newKeySet<Path>()

        fun acquire(session: Path, create: Boolean = false): Lease? {
            if (!held.add(session)) return null
            var channel: FileChannel? = null
            var leased = false
            try {
                val marker = session.resolve(LOCK)
                channel = if (create) FileChannel.open(marker, CREATE_NEW, WRITE, NOFOLLOW_LINKS)
                else FileChannel.open(marker, WRITE, NOFOLLOW_LINKS)
                val lock = channel.tryLock() ?: return null
                if (create) {
                    channel.write(ByteBuffer.wrap(byteArrayOf(1)))
                    channel.force(true)
                }
                return Lease(session, lock).also { leased = true }
            } catch (_: OverlappingFileLockException) {
                return null
            } finally {
                if (!leased) {
                    try {
                        channel?.close()
                    } finally {
                        held.remove(session)
                    }
                }
            }
        }
    }
}
