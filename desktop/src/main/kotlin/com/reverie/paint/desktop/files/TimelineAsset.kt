// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtImportException
import com.reverie.paint.model.SrtStoryboard
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Check both the observed version and the bounded read. Never open a directory or follow a replacement link. */
internal fun FileVersion.readTimelineAsset(limit: Int): ByteArray = fileIO(FileError.DAMAGED) {
    val size = sizeBytes ?: fail(FileError.CHANGED)
    if (size > limit) fail(FileError.LIMIT)
    checkCurrent()
    if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) fail(FileError.CHANGED)
    val result = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(size.toInt() + 1) }
    if (result.size.toLong() != size) fail(FileError.CHANGED)
    checkCurrent()
    result
}

internal val storyboardExtensions = listOf("srt", "txt")

internal fun readStoryboard(file: FileVersion?, pasted: String?): List<SrtCue> {
    require((file == null) != (pasted == null))
    val text = if (file == null) checkNotNull(pasted) else {
        if (file.path.toFile().extension.lowercase() !in storyboardExtensions) fail(FileError.EXTENSION)
        if ((file.sizeBytes ?: 0) > SrtStoryboard.MAX_BYTES) {
            throw SrtImportException(SrtImportException.Reason.TOO_LARGE)
        }
        SrtStoryboard.decode(file.readTimelineAsset(SrtStoryboard.MAX_BYTES))
    }
    val cues = SrtStoryboard.parseImport(text)
    if (SrtStoryboard.encode(cues).size > SrtStoryboard.MAX_BYTES) {
        throw SrtImportException(SrtImportException.Reason.TOO_LARGE)
    }
    file?.checkCurrent()
    return cues
}
