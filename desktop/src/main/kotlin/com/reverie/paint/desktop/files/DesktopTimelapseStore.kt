// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.withLibraryLock
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.SYNC
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream

/**
 * One serial I/O worker owns an instance. Only a successful project save calls [publish].
 * A recording is an atomic index of immutable JPEGs. Drafts never write the saved index.
 * Opening another window or looking up a gallery badge does not create any recording.
 */
internal class DesktopTimelapseStore(root: File) : AutoCloseable {
    data class Stats(val count: Int = 0, val bytes: Long = 0)

    private val root = root.toPath().toAbsolutePath().normalize()
    private var owner: Folder? = null
    private var draft: Draft? = null
    private var base: Album? = null
    private var frames = ArrayList<Shot>()
    private var bytes = 0L
    private var active = false
    private var closed = false

    fun begin(version: FileVersion? = null): Stats = fileIO(FileError.DAMAGED) {
        discard()
        check(!closed)
        val album = version?.let { load(project(it)) }
        base = album
        setFrames(album?.matching().orEmpty())
        active = true
        stats()
    }

    fun savedStats(version: FileVersion): Stats = fileIO(FileError.DAMAGED) {
        check(!closed)
        val saved = load(project(version)).matching()
        Stats(saved.size, saved.sumOf { it.size.toLong() })
    }

    fun stats() = Stats(frames.size, bytes)

    /**
     * The gallery supplies a pre-operation source and a post-operation destination. Move requires
     * the old path to be absent and the destination to still identify the original artwork. A failed
     * transfer leaves the source recording in place, visible again if the original name is restored.
     * Duplicate never consumes the original or claims an existing destination recording.
     */
    fun transfer(source: FileVersion, target: FileVersion, move: Boolean): Stats = fileIO(FileError.WRITE) {
        if (closed) fail(FileError.CHANGED)
        val destination = project(target)
        if (source.path == target.path) return@fileIO savedStats(source)
        val absent = FileVersion.absent(source.path)
        val origin = if (move) {
            absent.checkCurrent()
            if (!source.sameEntry(target)) fail(FileError.CHANGED)
            val old = source.path.parent.toRealPath().resolve(source.path.fileName)
            // Look up the old name, but validate using the moved artwork throughout the operation.
            Project(target, directory(old), destination.stamp)
        } else project(source)
        val original = load(origin)
        val entries = original.matching()
        if (entries.isEmpty()) return@fileIO Stats()
        if (origin.directory == destination.directory) fail(FileError.CHANGED)
        if (move) {
            // An active, unsaved timeline must never be silently redirected to a gallery item.
            val current = base?.takeIf { it.project.directory == origin.directory }
            if (current != null && (draft != null || frames != current.entries)) fail(FileError.CHANGED)
            writing {
                original.check()
                current?.check()
                val known = entries.mapTo(hashSetOf()) { it.path }
                known.add(original.index.path)
                Files.newDirectoryStream(origin.directory).use { paths ->
                    if (paths.any { it !in known }) fail(FileError.CHANGED)
                }
                entries.forEach { it.check() }
                original.check()
                absent.checkCurrent()
                target.checkCurrent()
                if (!Files.notExists(destination.directory, NOFOLLOW_LINKS)) fail(FileError.CHANGED)
                // Same parent, no replacement. The path key is the directory name, the data is unchanged.
                Files.move(origin.directory, destination.directory)
            }
            if (current != null) begin(target)
        } else {
            if (source.sizeBytes != target.sizeBytes || Files.mismatch(source.path, target.path) != -1L) {
                fail(FileError.CHANGED)
            }
            val previous = load(destination)
            if (previous.index.exists) fail(FileError.CHANGED)
            commit(destination, previous, entries, original)
        }
        Stats(entries.size, entries.sumOf { it.size.toLong() })
    }

    fun append(image: BufferedImage, quality: Int, maxFrames: Int): Stats = fileIO(FileError.WRITE) {
        requireActive()
        if (maxFrames !in 2..MAX_FRAMES || !validSize(image.width, image.height)) fail(FileError.LIMIT)
        // A captured frame must also be decodable within this process's replay budget.
        checkCanvas(image.width, image.height)
        val work = draft ?: newDraft().also { draft = it }
        work.check()
        val next = createShot(work.folder, image.width, image.height) { output ->
            encodeJpeg(output, image, quality.coerceIn(50, 100))
        }
        if (frames.size < maxFrames && bytes + next.size <= MAX_BYTES) {
            frames.add(next)
            bytes += next.size
        } else {
            var keep = frames + next
            while (keep.size > maxFrames || keep.sumOf { it.size.toLong() } > MAX_BYTES) {
                // The budget always has room for two maximum-sized frames.
                keep = thin(keep)
            }
            setFrames(keep)
        }
        stats()
    }

    /** Last check before an export publishes. A draft-only recording has no saved artwork dependency. */
    fun checkCurrent(): Unit = fileIO(FileError.CHANGED) {
        requireActive()
        base?.let { album ->
            album.check()
            if (frames.any { it.folder == album.folder }) album.project.version.checkCurrent()
        }
        draft?.check()
    }

    private fun frame(index: Int): Shot {
        requireActive()
        val frame = frames.getOrNull(index) ?: fail(FileError.CHANGED)
        if (frame.folder == draft?.folder) {
            draft?.check()
        } else {
            val album = base ?: fail(FileError.CHANGED)
            album.check()
            album.project.version.checkCurrent()
        }
        return frame
    }

    fun dimensions(index: Int): Pair<Int, Int> = fileIO(FileError.DAMAGED) {
        val frame = frame(index)
        frame.check()
        frame.width to frame.height
    }

    /** The caller can replay or export a variable-size recording one frame at a time. */
    fun read(index: Int): BufferedImage = fileIO(FileError.DAMAGED) {
        val frame = frame(index)
        val data = frame.readBytes()
        MemoryCacheImageInputStream(data.inputStream()).use { input ->
            withImageReader(input, png = false, maxWidth = frame.width, maxHeight = frame.height) { reader, w, h ->
                valid(w == frame.width && h == frame.height)
                reader.read(0)
            }
        }
    }

    /** Reuse committed JPEGs on Save. Save As gets private copies, never aliases to the original. */
    fun publish(version: FileVersion): Stats = fileIO(FileError.WRITE) {
        requireActive()
        val target = project(version)
        val previous = base
        val same = previous?.project?.directory == target.directory
        val album = if (same) checkNotNull(previous) else load(target)
        // A fresh or unrelated session cannot take ownership of a recording for this exact save.
        if (!same && album.matches()) fail(FileError.CHANGED)
        val saved = commit(target, album, frames)
        base = saved
        setFrames(saved.entries)
        releaseDraft()
        stats()
    }

    fun compress(persist: Boolean = false): Stats = manage(persist, clear = false)
    fun clear(persist: Boolean = false): Stats = manage(persist, clear = true)

    private fun manage(persist: Boolean, clear: Boolean): Stats = fileIO(FileError.WRITE) {
        requireActive()
        val keep = if (clear) emptyList() else thin(frames)
        val album = base
        if (persist && album != null && album.matching().isNotEmpty()) {
            // Compact the saved prefix independently. A manual operation cannot publish unsaved shots.
            val saved = if (clear) emptyList() else thin(album.entries)
            if (saved.size != album.entries.size) base = commit(album.project, album, saved)
        }
        setFrames(keep)
        if (clear) releaseDraft()
        stats()
    }

    private fun requireActive() {
        if (!active || closed) fail(FileError.CHANGED)
        owner?.check()
    }

    private fun thin(input: List<Shot>): List<Shot> =
        input.filterIndexed { i, _ -> i % 2 == 0 || i == input.lastIndex }

    private fun setFrames(next: List<Shot>) {
        val work = draft
        if (work != null) {
            val kept = next.mapTo(hashSetOf()) { it.path }
            frames.filter { it.folder == work.folder && it.path !in kept }.forEach { it.remove() }
        }
        frames = ArrayList(next)
        bytes = next.sumOf { it.size.toLong() }
    }

    fun discard() {
        active = false
        base = null
        setFrames(emptyList())
        releaseDraft()
    }

    private fun releaseDraft() {
        val work = draft ?: return
        draft = null
        cleanup { work.close() }
    }

    override fun close() {
        discard()
        closed = true
    }

    private class Project(val version: FileVersion, val directory: Path, val stamp: ByteArray)

    private fun project(version: FileVersion): Project {
        version.checkCurrent()
        if (!version.hasData) fail(FileError.CHANGED)
        val attributes = attributes(version.path)
        if (!attributes.isRegularFile) fail(FileError.CHANGED)
        val directory = directory(version.path.toRealPath())
        version.checkCurrent()
        return Project(version, directory, fingerprint(version.path, attributes))
    }

    private fun directory(path: Path): Path {
        if (path.startsWith(root)) fail(FileError.CHANGED)
        val name = path.toString().let { if (File.separatorChar == '\\') it.lowercase() else it }
        return root.resolve("project-${HexFormat.of().formatHex(digest(name))}")
    }

    private class Album(
        val project: Project, val folder: Folder?, val index: FileVersion,
        val stamp: ByteArray?, val entries: List<Shot>,
    ) {
        fun matches() = stamp != null && stamp.contentEquals(project.stamp)
        fun matching(): List<Shot> = if (matches()) entries else emptyList()

        fun check() {
            folder?.check()
            index.checkCurrent()
        }
    }

    private fun load(project: Project): Album {
        val path = project.directory.resolve(INDEX)
        val empty = Album(project, null, FileVersion.absent(path), null, emptyList())
        if (!ready(create = false) || Files.notExists(project.directory, NOFOLLOW_LINKS)) return empty
        val folder = Folder(project.directory)
        if (Files.notExists(path, NOFOLLOW_LINKS)) return empty
        val index = FileVersion.observe(path.toFile())
        valid(Files.isRegularFile(path, NOFOLLOW_LINKS) && (index.sizeBytes ?: 0L) in 1L..MAX_INDEX_BYTES)
        val album = Files.newInputStream(path, NOFOLLOW_LINKS).buffered().use { input ->
            val crc = CRC32()
            val data = DataInputStream(CheckedInputStream(input, crc))
            valid(data.readInt() == MAGIC)
            val stamp = ByteArray(32).also(data::readFully)
            val count = data.readInt()
            valid(count in 0..MAX_FRAMES && index.sizeBytes == HEADER_BYTES + ENTRY_BYTES * count)
            val ids = hashSetOf<UUID>()
            var total = 0L
            val entries = List(count) {
                val id = UUID(data.readLong(), data.readLong())
                val width = data.readInt()
                val height = data.readInt()
                val size = data.readInt()
                val checksum = data.readInt()
                val token = ByteArray(32).also(data::readFully)
                valid(ids.add(id) && validSize(width, height) && size in 1..MAX_JPEG_BYTES)
                total += size
                valid(total <= MAX_BYTES)
                Shot(folder, id, width, height, size, checksum, token)
            }
            val expected = crc.value.toInt()
            valid(data.readInt() == expected && data.read() == -1)
            Album(project, folder, index, stamp, entries)
        }
        album.check()
        project.version.checkCurrent()
        return album
    }

    private fun encodeIndex(output: OutputStream, project: Project, entries: List<Shot>) {
        val crc = CRC32()
        with(DataOutputStream(CheckedOutputStream(output, crc))) {
            writeInt(MAGIC)
            write(project.stamp)
            writeInt(entries.size)
            for (shot in entries) {
                writeLong(shot.id.mostSignificantBits)
                writeLong(shot.id.leastSignificantBits)
                writeInt(shot.width)
                writeInt(shot.height)
                writeInt(shot.size)
                writeInt(shot.checksum)
                write(shot.token)
            }
            writeInt(crc.value.toInt())
        }
    }

    /**
     * The project may already have been atomically replaced by Save. Compare the old *index*
     * and the new artwork version, never the obsolete artwork version. A changed index is a
     * concurrent writer. New JPEGs stay unlisted until the single atomic index replacement.
     */
    private fun commit(
        target: Project, previous: Album, entries: List<Shot>, duplicate: Album? = null,
    ): Album {
        fun checkSource() {
            if (duplicate != null) {
                duplicate.check()
                duplicate.project.version.checkCurrent()
            } else {
                base?.check()
                draft?.check()
            }
        }

        if (entries.isEmpty() && !previous.index.exists) {
            previous.check()
            target.version.checkCurrent()
            return Album(target, null, previous.index, null, emptyList())
        }
        return writing {
            previous.check()
            checkSource()
            target.version.checkCurrent()
            val folder = previous.folder ?: Folder(createDirectory(target.directory))
            val added = mutableListOf<Shot>()
            var published = false
            try {
                val saved = entries.map { source ->
                    if (source.folder == folder) {
                        source.check()
                        source
                    } else {
                        val data = source.readBytes()
                        createShot(folder, source.width, source.height) { it.write(data) }.also(added::add)
                    }
                }
                val keep = saved.mapTo(hashSetOf()) { it.id }
                val retired = previous.entries.filter { it.id !in keep }
                retired.forEach { it.check() }
                atomicWrite(previous.index.path.toFile(), previous.index) { output ->
                    encodeIndex(output, target, saved)
                    folder.check()
                    checkSource()
                    target.version.checkCurrent()
                }
                published = true
                retired.forEach { it.remove() }
                Album(target, folder, FileVersion.observe(previous.index.path.toFile()), target.stamp, saved)
            } finally {
                if (!published) added.forEach { it.remove() }
            }
        }
    }

    private class Shot(
        val folder: Folder, val id: UUID, val width: Int, val height: Int,
        val size: Int, val checksum: Int, val token: ByteArray,
    ) {
        val path: Path get() = folder.path.resolve("frame-$id.jpg")

        fun check() {
            folder.check()
            val attrs = attributes(path)
            if (!attrs.isRegularFile || attrs.size() != size.toLong() ||
                !token.contentEquals(fingerprint(path, attrs))
            ) {
                fail(FileError.CHANGED)
            }
        }

        fun readBytes(): ByteArray {
            check()
            val data = ByteArray(size)
            DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { input ->
                input.readFully(data)
                valid(input.read() == -1)
            }
            valid(CRC32().apply { update(data) }.value.toInt() == checksum)
            check()
            return data
        }

        /** Never unlink a replacement, even during best-effort cleanup after a successful save. */
        fun remove() = cleanup {
            check()
            Files.delete(path)
        }
    }

    private fun createShot(folder: Folder, width: Int, height: Int, write: (OutputStream) -> Unit): Shot {
        folder.check()
        val id = UUID.randomUUID()
        val path = folder.path.resolve("frame-$id.jpg")
        val output = Files.newOutputStream(path, CREATE_NEW, WRITE, NOFOLLOW_LINKS)
        var done = false
        try {
            val crc = CRC32()
            CheckedOutputStream(output.buffered(), crc).use(write)
            folder.check()
            val attrs = attributes(path)
            if (!attrs.isRegularFile || attrs.size() !in 1L..MAX_JPEG_BYTES.toLong()) fail(FileError.LIMIT)
            return Shot(folder, id, width, height, attrs.size().toInt(), crc.value.toInt(), fingerprint(path, attrs))
                .also { done = true }
        } finally {
            if (!done) cleanup {
                folder.check()
                if (Files.isRegularFile(path, NOFOLLOW_LINKS)) Files.delete(path)
            }
        }
    }

    private fun encodeJpeg(output: OutputStream, image: BufferedImage, quality: Int) {
        val rgb = if (image.type == BufferedImage.TYPE_INT_RGB) image else {
            val opaque = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
            val graphics = opaque.createGraphics()
            try {
                graphics.drawImage(image, 0, 0, Color.WHITE, null)
            } finally {
                graphics.dispose()
            }
            opaque
        }
        val writer = ImageIO.getImageWritersByFormatName("jpeg").asSequence().firstOrNull() ?: fail(FileError.WRITE)
        try {
            val params = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = quality / 100f
            }
            MemoryCacheImageOutputStream(output).use {
                writer.output = it
                writer.write(null, IIOImage(rgb, null, null), params)
            }
        } finally {
            writer.dispose()
        }
    }

    private data class Folder(val path: Path, private val identity: Any = folderIdentity(path)) {
        fun check() {
            if (folderIdentity(path) != identity) fail(FileError.CHANGED)
        }
    }

    private fun ready(create: Boolean): Boolean {
        val previous = owner
        if (previous != null) {
            previous.check()
            return true
        }
        if (Files.notExists(root, NOFOLLOW_LINKS)) {
            if (!create) return false
            createDirectory(root)
        }
        owner = Folder(root)
        return true
    }

    /** Serialize local writers before taking the process lock. Opening it twice could drop a POSIX lock. */
    private fun <T : Any> writing(block: () -> T): T = synchronized(writers) {
        ready(create = true)
        var result: T? = null
        withLibraryLock(root.resolve("store.lock").toFile()) {
            owner?.check()
            result = block()
        }
        checkNotNull(result)
    }

    private fun newDraft(): Draft = writing {
        // A crashed process releases its marker lock. Ordinary readers never run this cleanup.
        Files.newDirectoryStream(root, "draft-*").use { paths ->
            for (path in paths) {
                if (path in live || !DRAFT.matches(path.fileName.toString())) continue
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) cleanup { recoverDraft(path) }
            }
        }
        val folder = Folder(Files.createTempDirectory(root, "draft-"))
        val marker = folder.path.resolve(LEASE)
        // The surrounding store lock prevents collection until the lease is acquired.
        // Windows can finalize lastModified only after closing the last handle that wrote the marker.
        Files.write(marker, MARKER, CREATE_NEW, WRITE, SYNC, NOFOLLOW_LINKS)
        val channel = FileChannel.open(marker, WRITE, NOFOLLOW_LINKS)
        var leased = false
        try {
            if (channel.tryLock() == null) fail(FileError.WRITE)
            val draft = Draft(folder, FileVersion.observe(marker.toFile()), channel)
            live.add(folder.path)
            leased = true
            draft
        } finally {
            if (!leased) channel.close()
        }
    }

    private class Draft(val folder: Folder, val marker: FileVersion, val channel: FileChannel) : AutoCloseable {
        fun check() {
            folder.check()
            marker.checkCurrent()
            if (!channel.isOpen) fail(FileError.CHANGED)
        }

        override fun close() = synchronized(writers) {
            try {
                channel.close()
                cleanup { retireDraft(folder, marker) }
            } finally {
                live.remove(folder.path)
            }
        }
    }

    private fun recoverDraft(path: Path) {
        val folder = Folder(path)
        val marker = path.resolve(LEASE)
        if (!Files.isRegularFile(marker, NOFOLLOW_LINKS)) return
        val version = FileVersion.observe(marker.toFile())
        if (version.sizeBytes != MARKER.size.toLong()) return
        FileChannel.open(marker, READ, WRITE, NOFOLLOW_LINKS).use { channel ->
            val lock = try {
                channel.tryLock() ?: return
            } catch (_: OverlappingFileLockException) {
                return
            }
            lock.use {
                val bytes = ByteArray(MARKER.size)
                if (channel.read(ByteBuffer.wrap(bytes)) != bytes.size || !bytes.contentEquals(MARKER)) return
                Files.newDirectoryStream(path).use { paths ->
                    for (entry in paths) {
                        if (FRAME.matches(entry.fileName.toString()) && Files.isRegularFile(entry, NOFOLLOW_LINKS)) {
                            folder.check()
                            version.checkCurrent()
                            Files.delete(entry)
                        }
                    }
                }
            }
        }
        retireDraft(folder, version)
    }

    companion object {
        const val MAX_BYTES = 4L * 1024 * 1024 * 1024
        private const val MAX_FRAMES = 20_000
        private const val MAX_JPEG_BYTES = 64 * 1024 * 1024
        private const val MAGIC = 0x52544c31 // RTL1
        private const val INDEX = "record.rtl"
        private const val HEADER_BYTES = 44L // magic, project identity, count, checksum
        private const val ENTRY_BYTES = 64L // UUID, dimensions, length, checksum, identity
        private const val MAX_INDEX_BYTES = HEADER_BYTES + ENTRY_BYTES * MAX_FRAMES
        private const val LEASE = "draft.lock"
        private val MARKER = "ReveriePaint timelapse draft 1".encodeToByteArray()
        private val DRAFT = Regex("draft-[0-9]{1,20}")
        private val FRAME = Regex("frame-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}[.]jpg")
        private val writers = Any()
        private val live = mutableSetOf<Path>()

        private fun validSize(width: Int, height: Int) = width in 1..3840 && height in 1..3840

        private fun attributes(path: Path) = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

        private fun digest(value: String) =
            MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray(throwOnInvalidSequence = true))

        private fun fingerprint(path: Path, attrs: BasicFileAttributes): ByteArray {
            val key = attrs.entryKey(path)
            val identity = if (File.separatorChar == '\\' && key != null) key else "$key|${attrs.creationTime()}"
            return digest("$identity|${attrs.lastModifiedTime()}|${attrs.size()}")
        }

        private fun folderIdentity(path: Path): Any {
            val attrs = attributes(path)
            if (!attrs.isDirectory || path.toRealPath() != path) fail(FileError.CHANGED)
            return attrs.entryKey(path) ?: fail(FileError.CHANGED)
        }

        private fun createDirectory(path: Path): Path {
            if (Files.notExists(path, NOFOLLOW_LINKS)) {
                val parent = path.parent ?: fail(FileError.WRITE)
                if (Files.notExists(parent, NOFOLLOW_LINKS)) createDirectory(parent)
                folderIdentity(parent)
                if ("posix" in path.fileSystem.supportedFileAttributeViews()) {
                    val permissions = PosixFilePermissions.fromString("rwx------")
                    Files.createDirectory(path, PosixFilePermissions.asFileAttribute(permissions))
                } else {
                    Files.createDirectory(path)
                }
            }
            folderIdentity(path)
            return path
        }

        private fun retireDraft(folder: Folder, marker: FileVersion) {
            folder.check()
            marker.checkCurrent()
            // Even if a replaced frame remains, retire this lease so crash recovery cannot delete it later.
            Files.delete(marker.path)
            folder.check()
            Files.delete(folder.path) // Only an empty directory can be removed.
        }

        private inline fun cleanup(block: () -> Unit) {
            try {
                block()
            } catch (_: IOException) {
                // Cleanup must not make a published recording appear to have failed.
            } catch (_: SecurityException) {
                // A private file could have been replaced or made inaccessible.
            }
        }
    }
}
