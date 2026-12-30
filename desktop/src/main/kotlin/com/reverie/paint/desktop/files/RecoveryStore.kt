// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterFormat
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
 * One engine worker owns one store. Static ORA and animated REVP snapshots share its retention order.
 * The lock is a sibling of the document so a rename never releases it or blocks saving on Windows.
 */
internal class RecoveryStore(private val directory: File = recoveryDirectory()) : AutoCloseable {
    private var current: Lease? = null
    private var closed = false
    private val offered = mutableMapOf<Path, FileVersion>()
    // The restored copy stays pinned for discard, but is not a selectable history row.
    private var pinnedCopy: FileVersion? = null

    private fun root(): Path {
        if (closed) fail(FileError.RECOVERY)
        return Files.createDirectories(directory.toPath()).toRealPath()
    }

    /** Never clear an older checkpoint until its replacement is safely on disk. */
    fun checkpoint(
        metadata: RasterMetadata? = null, maxSnapshots: Int = 1, animated: Boolean = Core.timeline() != null,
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
        // Changing format publishes a new file first. Only a successful save can retire the old format.
        val format = if (animated) RasterFormat.REVP else RasterFormat.ORA
        val path = if (keep == 1) lease.work(format) else lease.nextSnapshot(format)
        // Only overwrite a copy we published ourselves. A newly selected slot must still be absent.
        val expected = lease.published[path]?.takeUnless { Files.notExists(path, NOFOLLOW_LINKS) }
            ?: FileVersion.absent(path)
        val saved = DocumentFiles.saveProject(path.toFile(), expected.takeIf { it.hasData }, metadata, expected)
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

    /** A retention change affects this writer only, never another session's recovery drafts. */
    fun retainSnapshots(limit: Int): Unit = fileIO(FileError.RECOVERY) {
        require(limit in SnapshotLimits.choices)
        current?.let { trim(it, limit) }
    }

    fun clear(): Unit = fileIO(FileError.RECOVERY) {
        current?.takeIf { it.ownsSession() }?.let {
            trim(it, 0)
            it.removeTemps()
        }
    }

    /** Version handles expire when the worker replaces, trims or clears the checkpoint. */
    fun snapshots(): List<FileVersion> = current?.published?.values?.reversed().orEmpty()

    private fun activeLease(snapshot: FileVersion): Lease {
        val lease = current ?: fail(FileError.RECOVERY)
        if (lease.published[snapshot.path] !== snapshot) fail(FileError.CHANGED)
        return lease
    }

    private fun offeredLease(snapshot: FileVersion): Lease {
        if (offered[snapshot.path] !== snapshot) fail(FileError.CHANGED)
        val session = snapshot.path.parent
        val marker = session.resolve(LOCK)
        if (session.parent != root() || !Files.isDirectory(session, NOFOLLOW_LINKS) ||
            !Files.isRegularFile(marker, NOFOLLOW_LINKS) || Files.size(marker) != 1L
        ) fail(FileError.CHANGED)
        return acquire(session) ?: fail(FileError.RECOVERY)
    }

    private fun Lease.checkVersion(snapshot: FileVersion) {
        if (!ownsSession() || snapshot.path.parent.parent != root()) fail(FileError.CHANGED)
        snapshot.checkCurrent()
    }

    fun requireSnapshot(snapshot: FileVersion): Unit = fileIO(FileError.RECOVERY) {
        activeLease(snapshot).checkVersion(snapshot)
    }

    fun requireOffered(snapshot: FileVersion): Unit = fileIO(FileError.RECOVERY) {
        offeredLease(snapshot).use { it.checkVersion(snapshot) }
    }

    /** A history copy is independent of both the live document and the recovery store. */
    fun copySnapshot(snapshot: FileVersion, destination: FileVersion): FileVersion = fileIO(FileError.RECOVERY) {
        val output = destination.path
        if (!output.toFile().extension.equals(snapshot.path.toFile().extension, true)) fail(FileError.EXTENSION)
        if (destination.exists || output.normalize().startsWith(directory.toPath().toAbsolutePath().normalize()) ||
            output.parent.toRealPath().startsWith(root())
        ) fail(FileError.CHANGED)

        fun copy(lease: Lease): FileVersion {
            lease.checkVersion(snapshot)
            val length = checkProjectSize(snapshot.path.toFile())
            return writeNewCopy(destination) { stream ->
                Files.newInputStream(snapshot.path, NOFOLLOW_LINKS).use { it.copyDocumentTo(stream, length) }
                lease.checkVersion(snapshot)
            }
        }
        if (offered[snapshot.path] === snapshot) offeredLease(snapshot).use(::copy)
        else copy(activeLease(snapshot))
    }

    data class Draft(val file: File, val modifiedMillis: Long, val sizeBytes: Long)

    /** Use the same scan for the prompt metadata and the version checked on restore. */
    fun startupDraft(): Draft? = history().firstOrNull { it.hasData }?.let {
        Draft(it.path.toFile(), checkNotNull(it.modifiedMillis), checkNotNull(it.sizeBytes))
    }

    fun abandoned(restored: File? = null): List<File> = history(restored).map { it.path.toFile() }

    private fun knownCopy(path: Path) = offered[path] ?: pinnedCopy?.takeIf { it.path == path }

    fun history(restored: File? = null): List<FileVersion> = fileIO(FileError.RECOVERY) {
        // Reopening history must not authorize deletion of a replacement for the copy we restored.
        val pinned = restored?.toPath()?.toAbsolutePath()?.normalize()
        pinnedCopy = pinned?.let(::knownCopy)
        offered.clear()
        Files.newDirectoryStream(root(), "session-*").use { sessions ->
            for (session in sessions) {
                try {
                    if (!Files.isDirectory(session, NOFOLLOW_LINKS)) continue
                    val marker = session.resolve(LOCK)
                    // Only published sessions are eligible. The owner marks it after taking the lock.
                    if (!Files.isRegularFile(marker, NOFOLLOW_LINKS) || Files.size(marker) != 1L) continue
                    acquire(session)?.use { lease ->
                        lease.removeTemps()
                        Files.newDirectoryStream(session, "work*").use { files ->
                            for (path in files) {
                                if (!SNAPSHOT.matches(path.fileName.toString())) continue
                                if (path != pinned && Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                                    offered[path] = FileVersion.recoveryFile(path)
                                }
                            }
                        }
                    }
                } catch (_: NoSuchFileException) {
                    // Another instance cleared or discarded its copy during this scan.
                }
            }
        }
        offered.values.sortedWith(
            // On coarse clocks numbered copies follow a previous single slot, regardless of extension.
            compareByDescending<FileVersion> { it.modifiedTime }
                .thenByDescending { it.path.toFile().nameWithoutExtension },
        )
    }

    fun requireOffered(file: File): Unit = fileIO(FileError.RECOVERY) {
        val path = file.toPath().toAbsolutePath().normalize()
        val previous = knownCopy(path) ?: fail(FileError.RECOVERY)
        if (!Files.isDirectory(path.parent, NOFOLLOW_LINKS)) fail(FileError.CHANGED)
        previous.checkCurrent()
    }

    /** Preflight the displayed batch. Never rescan for additional files to delete. */
    fun clearHistory(files: List<FileVersion>, snapshots: List<FileVersion>, restored: File? = null): Unit =
        fileIO(FileError.RECOVERY) {
            val pinned = restored?.toPath()?.toAbsolutePath()?.normalize()
            if (snapshots != this.snapshots() || files.distinctBy { it.path }.size != files.size) {
                fail(FileError.CHANGED)
            }
            val directory = root()
            val leases = mutableMapOf<Path, Lease>()
            try {
                for (version in files) {
                    val path = version.path
                    if (path == pinned || offered[path] !== version) fail(FileError.CHANGED)
                    val session = path.parent
                    if (session.parent != directory || !Files.isDirectory(session, NOFOLLOW_LINKS)) fail(FileError.CHANGED)
                    leases.getOrPut(session) { acquire(session) ?: fail(FileError.RECOVERY) }
                    version.checkCurrent()
                }
                if (leases.values.any { !it.ownsSession() }) fail(FileError.CHANGED)
                if (snapshots.isNotEmpty() && current?.ownsSession() != true) fail(FileError.RECOVERY)
                snapshots.forEach { it.checkCurrent() }

                for (version in files) {
                    val path = version.path
                    if (!leases.getValue(path.parent).ownsSession()) fail(FileError.CHANGED)
                    version.checkCurrent()
                    Files.delete(path)
                    offered.remove(path)
                }
                if (snapshots.isNotEmpty()) trim(checkNotNull(current), 0)
            } finally {
                // A failed directory cleanup must not strand the other sessions' locks.
                var failure: Exception? = null
                for (lease in leases.values) {
                    try {
                        lease.close()
                    } catch (cause: Exception) {
                        failure = failure ?: cause
                    }
                }
                failure?.let { throw it }
            }
        }

    /** Only delete a copy returned by this store's scan, provided it is still that same file. */
    fun discard(file: File): Unit = fileIO(FileError.RECOVERY) {
        val path = file.toPath().toAbsolutePath().normalize()
        val previous = knownCopy(path) ?: fail(FileError.RECOVERY)
        if (path.parent.parent != root() || !Files.isDirectory(path.parent, NOFOLLOW_LINKS)) fail(FileError.RECOVERY)
        val lease = acquire(path.parent) ?: fail(FileError.RECOVERY)
        lease.use {
            previous.checkCurrent()
            Files.delete(path)
            offered.remove(path)
            if (pinnedCopy === previous) pinnedCopy = null
            lease.removeTemps()
        }
    }

    override fun close(): Unit = fileIO(FileError.RECOVERY) {
        closed = true
        pinnedCopy = null
        offered.clear()
        val lease = current
        current = null
        lease?.use { it.removeTemps() }
    }

    private class Lease(private val session: Path, private val lock: FileLock) : AutoCloseable {
        fun work(format: RasterFormat): Path = session.resolve("work.${format.extension}")
        val published = linkedMapOf<Path, FileVersion>()
        private var serial = 0L

        fun nextSnapshot(format: RasterFormat): Path {
            val number = (++serial).toString().padStart(12, '0')
            val path = session.resolve("work-$number.${format.extension}")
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
                    ownsSession() && RasterFormat.entries.all { Files.notExists(work(it), NOFOLLOW_LINKS) }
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
        val SNAPSHOT = Regex("work(?:-[0-9]{12})?[.](?:ora|revp)")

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
