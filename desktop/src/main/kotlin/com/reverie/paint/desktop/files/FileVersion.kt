// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/**
 * A version of the target directory entry, including its absence. Compare before encoding and
 * again just before the atomic rename. A filesystem may not expose a file key, so retain size
 * and modification time as well. This is a conflict check, not a lock on external applications.
 */
internal class FileVersion private constructor(
    val path: Path,
    private val stamp: Stamp?,
) {
    private data class Stamp(val key: Any?, val size: Long, val modified: FileTime, val regular: Boolean)

    val exists: Boolean get() = stamp != null
    val modifiedTime: FileTime? get() = stamp?.modified
    val modifiedMillis: Long? get() = modifiedTime?.toMillis()
    val sizeBytes: Long? get() = stamp?.size
    val hasData: Boolean get() = stamp != null && stamp.size > 0L

    fun checkCurrent() {
        if (stamp != read(path)) fail(FileError.CHANGED)
    }

    /** Capture the new version before rename. A failed stat must never turn a completed save into a failure. */
    fun replacement(temp: Path): FileVersion = FileVersion(path, checkNotNull(read(temp)))

    companion object {
        fun absent(path: Path) = FileVersion(path.toAbsolutePath(), null)

        fun observe(file: File): FileVersion = observe(file, null)

        fun recoveryFile(path: Path): FileVersion {
            val entry = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            if (!entry.isRegularFile) fail(FileError.RECOVERY)
            return FileVersion(path, entry.stamp())
        }

        private fun BasicFileAttributes.stamp() = Stamp(fileKey(), size(), lastModifiedTime(), isRegularFile)

        fun observe(file: File, expected: FileVersion?): FileVersion {
            val path = file.toPath().toAbsolutePath()
            if (expected != null) {
                if (expected.path != path) fail(FileError.CHANGED)
                expected.checkCurrent()
                return expected
            }
            return FileVersion(path, read(path))
        }

        private fun read(path: Path): Stamp? = try {
            val entry = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            entry.stamp()
        } catch (_: NoSuchFileException) {
            null
        }
    }
}
