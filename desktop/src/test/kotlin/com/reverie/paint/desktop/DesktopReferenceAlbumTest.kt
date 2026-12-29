// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readReference
import com.reverie.paint.model.ProjectReferences
import com.reverie.paint.studio.ReferenceImage
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopReferenceAlbumTest {
    private val root = createTempDirectory("ref-album-").toFile()

    @AfterTest fun cleanUp() {
        root.deleteRecursively()
    }

    private fun image(name: String, width: Int = 7, height: Int = 4): File {
        val file = root.resolve(name)
        file.parentFile.mkdirs()
        val source = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        source.setRGB(0, 0, 0xff123456.toInt())
        assertTrue(ImageIO.write(source, "png", file))
        return file
    }

    @Test fun normalizedPathsDeduplicateWithinADraftWithoutConflatingIdenticalLabels() {
        val one = image("a/参考.PNG")
        val two = image("b/参考.PNG", 9)
        val draft = DesktopReferenceAlbum(emptyList()).append(listOf(one, root.resolve("a/../a/参考.PNG"), two))
        assertEquals(listOf(7, 9), draft.selected.map { it.bitmap.width })
        val next = draft.selecting(draft.selected.drop(1)).append(listOf(two, one))
        assertEquals(draft.selected.reversed(), next.selected)
        assertSame(draft.selected.first(), next.selected.last())
        assertEquals(next.selected, next.images)
    }

    @Test fun aBrokenFileDoesNotReplaceThePreviousSelectionOrItsOrder() {
        val draft = DesktopReferenceAlbum(emptyList()).append(listOf(image("one.png")))
        val bad = root.resolve("bad.png").apply { writeText("not an image") }
        assertFailsWith<FileFailure> { draft.append(listOf(image("two.png"), bad)) }
        assertEquals(listOf("one.png"), draft.selected.map { it.name })
        assertEquals(draft.selected, draft.images)
    }

    @Test fun theLimitAppliesAcrossPickerVisitsAndDoesNotDecodeOverflowFiles() {
        val retained = List(49) { ReferenceImage("$it.png", ImageBitmap(1, 2)) }
        val draft = DesktopReferenceAlbum(retained).append(listOf(image("last.png"), root.resolve("missing.png")))
        assertEquals(50, draft.selected.size)
        assertEquals("last.png", draft.selected.last().name)
        assertTrue(draft.canApply(draft.selected))
        assertFalse(draft.canApply(draft.selected + retained.first()))
        val partial = draft.selecting(retained).append(listOf(image("replacement.png")))
        assertEquals(50, partial.selected.size)
        assertTrue(draft.selected.last() in partial.images)
        assertFalse(draft.selected.last() in partial.selected)
    }

    @Test fun previewScalesToRemainingBytesAndOversizeInputFailsBeforeDecode() {
        val file = image("poster.png", 240, 120)
        val sample = readReference(file, budget = 100 * 50 * 4L)
        assertEquals(100, sample.width)
        assertEquals(50, sample.height)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readReference(file, 3) }.issue)
        RandomAccessFile(file, "rw").use { it.setLength(ProjectReferences.MAX_BYTES + 1L) }
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { readReference(file) }.issue)
    }

    @Test fun retainedImagesCountAgainstTheTotalDecodedBudget() {
        val tile = ImageBitmap(2048, 2048)
        val four = List(4) { ReferenceImage("$it.png", tile) }
        val draft = DesktopReferenceAlbum(four)
        assertTrue(draft.canApply(four))
        assertFalse(draft.canApply(four + ReferenceImage("fifth.png", ImageBitmap(1, 1))))
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { draft.append(listOf(image("fifth.png"))) }.issue)
    }
}
