// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DesktopInkLayers
import com.reverie.paint.desktop.core.DesktopInkRenderer
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.StudioVectorInkMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.*

class DesktopVectorStrokeTest {
    private val red = 0xffda1035.toInt()
    private val blue = 0xff1178be.toInt()
    private val width = 270
    private val height = 64
    private val current get() = Core.info().active

    @AfterTest fun close() = Core.closeDocument()

    private fun create() {
        assertTrue(Core.newDocument(width, height))
        assertTrue(Core.editNode(current, NodeAction.AddVector, name = "Lines"))
        assertTrue(Core.info().layers[current].node.vector)
        assertEquals(0, lines().strokes.size)
    }

    private fun blob() = assertNotNull(Core.readVectorInk(current))
    private fun lines() = InkCodec.decode(blob())
    private fun pixels() = IntArray(width * height).also { assertTrue(Core.readLayer(current, it)) }

    private fun runStroke(
        x: Int, y: Int, endX: Int = x, endY: Int = y, color: Int = red, diameter: Float = 9f,
        mode: StudioVectorInkMode = StudioVectorInkMode.Draw, erase: Boolean = false,
    ): Boolean {
        val target = Core.info().layers[current]
        val gesture = DesktopVectorStroke(target.id, color, diameter, diameter / 2f, mode, erase)
        assertTrue(gesture.start(x.toFloat(), y.toFloat(), 1f))
        if (gesture.drawing) {
            assertTrue(Core.setBrushFlow(1f))
            assertTrue(Core.beginStroke(x.toFloat(), y.toFloat(), 1f, color, diameter, Core.ROUND))
        }
        val input = floatArrayOf(endX.toFloat(), endY.toFloat(), .75f)
        assertTrue(gesture.move(input, 1, intArrayOf(23)))
        return gesture.finish()
    }

    @Test fun vectorPointsKeepTheSameTiltAsTheirCapturedDabsThroughUndoAndRedo() {
        create()
        val target = Core.info().layers[current]
        val line = DesktopVectorStroke(target.id, red, 8f, 4f, StudioVectorInkMode.Draw, false)
        assertTrue(line.start(6f, 32f, .6f, PenTilt.of(-5f, 16f, 90f)))
        assertTrue(Core.beginStroke(6f, 32f, .6f, red, 8f, Core.ROUND))
        val path = floatArrayOf(32f, 32f, .7f, 100f, 40f, .8f)
        val tilts = StrokeTilts().apply {
            this[0] = PenTilt.of(-25f, 33f, 139.5f)
            this[1] = PenTilt.of(22f, -54f, -35f)
        }
        assertTrue(line.move(path, 2, intArrayOf(12, 16), tilts.input))
        assertTrue(line.finish())
        val drawing = lines()
        val points = drawing.strokes.single().points
        assertEquals(listOf(-5f, -25f, 22f), points.map { it.tiltX })
        assertEquals(listOf(16f, 33f, -54f), points.map { it.tiltY })
        assertEquals(listOf(90f, 139.5f, -35f), points.map { it.rotation })
        assertEquals(listOf(0f, 12f, 16f), points.map { it.elapsedMs })
        assertTrue(Core.undo())
        assertTrue(Core.redo())
        assertEquals(points, lines().strokes.single().points)
        assertContentEquals(pixels(), DesktopInkRenderer(width, height).render(drawing))
    }

    @Test fun splitTilesStoreOnlyTheCurrentStrokeAndHistoryRestoresBothPlanes() {
        create()
        val blank = blob()
        assertTrue(runStroke(7, 26, 266, 26))
        val firstInk = blob()
        val first = lines().strokes.single()
        assertEquals(red, first.color)
        assertEquals(listOf(7f, 266f), first.points.map { it.x })
        assertEquals(23f, first.points.last().elapsedMs)
        assertEquals(.75f, first.points.last().pressure)
        assertTrue(first.patches.size >= 3)
        assertTrue(first.patches.all { it.height < 16 && it.width <= 128 })
        val firstPixels = pixels()
        assertContentEquals(firstPixels, DesktopInkRenderer(width, height).render(lines()))
        assertTrue(runStroke(130, 4, 130, 60, color = blue))
        val both = blob()
        val drawing = lines()
        assertEquals(2, drawing.strokes.size)
        val crossed = pixels()
        // Pressure makes the top stroke translucent. Its intersection must retain some red.
        val mix = crossed[26 * width + 130]
        assertTrue(mix ushr 24 > 230 && mix shr 16 and 255 in 18..100 && mix and 255 > 130)
        assertContentEquals(crossed, DesktopInkRenderer(width, height).render(drawing))
        val vertical = DesktopInkRenderer(width, height).render(drawing.withStrokes(drawing.strokes.takeLast(1)))
        assertEquals(0, vertical[26 * width + 88])
        assertTrue(Core.undo())
        assertContentEquals(firstInk, blob())
        assertContentEquals(firstPixels, pixels())
        assertTrue(Core.undo())
        assertContentEquals(blank, blob())
        assertTrue(Core.redo())
        assertTrue(Core.redo())
        assertContentEquals(both, blob())
        val previous = Core.info().undoCount
        assertTrue(runStroke(130, 26, color = blue, diameter = 1f))
        assertEquals(previous + 1, Core.info().undoCount)
        assertEquals(3, lines().strokes.size)
    }

    @Test fun selectionRestrictsDrawAndEraseWithoutDestroyingUnselectedEditableInk() {
        create()
        assertTrue(Core.setSelection(15, 6, 200, 50))
        assertTrue(runStroke(4, 22, 264, 22))
        val before = pixels()
        for (x in listOf(11, 14, 215, 240)) assertEquals(0, before[22 * width + x])
        val mid = before[22 * width + 20]
        assertTrue(mid ushr 24 in 220..255)
        assertEquals(red and 0xffffff, mid and 0xffffff)
        assertContentEquals(before, DesktopInkRenderer(width, height).render(lines()))
        val orig = blob()
        assertTrue(Core.setSelection(105, 10, 30, 30))
        assertTrue(runStroke(14, 22, 205, 22, erase = true, diameter = 22f))
        val cut = pixels()
        assertEquals(0, cut[22 * width + 112])
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            if (x !in 105..134 || y !in 10..39) assertEquals(before[i], cut[i])
        }
        assertNotEquals(0, lines().strokes.size)
        assertTrue(Core.undo())
        assertContentEquals(orig, blob())
        assertTrue(Core.deselect())
        assertFalse(runStroke(0, 1, erase = true, diameter = 2f))
        // The pointer reached x=264, but the editable path ends at the selection edge, x=215.
        assertFalse(runStroke(245, 22, mode = StudioVectorInkMode.Trim))
        assertContentEquals(orig, blob())
    }

    @Test fun oneSelectedGestureAppendsTwoIndependentStrokesInOneUndoStep() {
        create()
        assertTrue(runStroke(12, 50, 250, 50, color = blue))
        val base = blob()
        assertTrue(Core.setSelection(20, 12, 20, 20))
        assertTrue(Core.setSelection(150, 12, 20, 20, 1))
        val undo = Core.info().undoCount
        assertTrue(runStroke(4, 22, 264, 22))
        val both = blob()
        val projected = pixels()
        assertEquals(undo + 1, Core.info().undoCount)
        val paths = lines()
        assertEquals(3, paths.strokes.size)
        assertContentEquals(projected, DesktopInkRenderer(width, height).render(paths))
        for ((i, x) in listOf(20, 150).withIndex()) {
            val line = paths.strokes[i + 1]
            assertEquals(x.toFloat(), line.points.first().x, .01f)
            assertEquals(x + 20f, line.points.last().x, .01f)
            assertNotEquals(0, projected[22 * width + x + 10])
        }
        assertTrue(Core.undo())
        assertContentEquals(base, blob())
        assertTrue(Core.redo())
        assertContentEquals(both, blob())
        assertTrue(Core.deselect())
        assertFalse(runStroke(93, 22, mode = StudioVectorInkMode.Trim))
        assertTrue(runStroke(30, 22, diameter = 28f, erase = true))
        val erased = pixels()
        assertEquals(2, lines().strokes.size)
        assertEquals(0, erased[22 * width + 30])
        assertEquals(projected[22 * width + 160], erased[22 * width + 160])
        assertTrue(Core.undo())
        assertTrue(runStroke(160, 22, mode = StudioVectorInkMode.Trim))
        assertEquals(2, lines().strokes.size)
        assertEquals(0, pixels()[22 * width + 160])
        assertEquals(projected[22 * width + 30], pixels()[22 * width + 30])
    }

    @Test fun theLastStrokeSlotCannotPartiallyAcceptTwoIslandsOrChangeTheLegacyBase() {
        val count = InkCodec.MAX_STROKES - 1
        val bytes = ByteBuffer.allocate(8 + 20 * count).apply {
            putInt(1).putInt(count)
            repeat(count) { putInt(0).putInt(1).putFloat(1f).putFloat(2f).putFloat(1f) }
        }.array()
        val layer = LayerInfo(0, "v1", true, 255, node = LayerNode(LayerKind.Vector))
        val original = IntArray(width * height)
        val inputs = DesktopInkLayers(1).apply { accept(0, bytes, true) }
        assertTrue(Core.replaceDocument(width, height, listOf(layer), arrayOf(original), 0, vector = inputs))
        assertTrue(Core.setSelection(20, 12, 20, 20))
        assertTrue(Core.setSelection(150, 12, 20, 20, 1))
        val before = Core.info()
        assertFailsWith<IllegalStateException> { runStroke(4, 22, 264, 22) }
        assertEquals(before, Core.info())
        assertContentEquals(original, pixels())
        assertContentEquals(bytes, blob())
        assertTrue(Core.setSelection(20, 12, 20, 20))
        assertTrue(runStroke(4, 22, 264, 22))
        assertEquals(InkCodec.MAX_STROKES, InkCodec.inspect(blob()).strokes)
        assertTrue(Core.undo())
        assertContentEquals(bytes, blob())
    }

    @Test fun faintAndOffsetIslandsStayIndependentWithNoInkBetweenThem() {
        assertTrue(Core.newDocument(width, height))
        val mask = current
        assertTrue(Core.stampShape(20, 11, 80, 6) { first, rows ->
            IntArray(rows * 80) { i ->
                val y = first + i / 80
                when {
                    i % 80 < 15 && y < 2 -> -1
                    i % 80 >= 65 && y >= 4 -> 0x08000000
                    else -> 0x01000000
                }
            }
        })
        assertTrue(Core.editNode(mask, NodeAction.AddVector, name = "Islands"))
        assertTrue(Core.selectFromLayer(mask))
        assertTrue(runStroke(2, 12, 115, 12, color = 0x40ff0000, diameter = 12f))
        val projected = pixels()
        assertEquals(2, lines().strokes.size)
        assertContentEquals(projected, DesktopInkRenderer(width, height).render(lines()))
        assertEquals(0, projected[12 * width + 60])
        assertTrue(projected[16 * width + 90] ushr 24 in 1..2)
        assertTrue(Core.deselect())
        assertFalse(runStroke(60, 12, mode = StudioVectorInkMode.Trim))
        assertTrue(runStroke(26, 12, mode = StudioVectorInkMode.Trim))
        assertEquals(1, lines().strokes.size)
        assertEquals(projected[16 * width + 90], pixels()[16 * width + 90])
    }

    @Test fun onlyTheBrushRimTouchesTheSelectionAndEmptyDabsLeaveNoEditableAxis() {
        create()
        assertTrue(Core.setSelection(52, 16, 32, 2))
        val undo = Core.info().undoCount
        assertTrue(runStroke(4, 37, 265, 37))
        assertEquals(undo, Core.info().undoCount)
        assertTrue(lines().strokes.isEmpty())
        assertTrue(runStroke(4, 22, 265, 22, diameter = 18f))
        val stroke = lines().strokes.single()
        assertTrue(stroke.points.all { it.x in 52f..84f && it.y in 16f..18f })
        assertNotEquals(0, pixels()[17 * width + 65])
        assertTrue(Core.deselect())
        assertFalse(runStroke(143, 22, mode = StudioVectorInkMode.Trim))
        assertTrue(runStroke(65, 17, mode = StudioVectorInkMode.Trim))
        assertTrue(lines().strokes.isEmpty())
        assertTrue(pixels().all { it == 0 })
    }

    @Test fun staleAndRasterOnlyActionsCannotChangeAPathAndRasterizationIsReversible() {
        create()
        assertTrue(runStroke(7, 20, 256, 20))
        val before = blob()
        val image = pixels()
        val info = Core.info()
        val index = info.active
        val id = info.layers[index].id
        assertFalse(Core.fill(20, 10, blue))
        assertFalse(Core.stampShape(16, 24, 1, 1) { _, _ -> fail("Should reject before reading shape pixels") })
        assertFalse(Core.beginStroke(11f, 18f, 1f, blue, 10f, Core.RECT))
        assertFalse(Core.beginStroke(11f, 18f, 1f, blue, 10f, Core.SMUDGE))
        assertEquals(info, Core.info())
        assertContentEquals(image, pixels())
        assertTrue(Core.beginStroke(11f, 18f, 1f, blue, 10f, Core.ROUND))
        assertFalse(Core.endStroke())
        Core.cancelStroke()
        assertContentEquals(before, blob())
        assertContentEquals(image, pixels())
        assertTrue(Core.renameLayer(index, "Line art"))
        assertFalse(Core.replaceVectorDrawing(info.revision, id, IntArray(image.size), lines()))
        assertTrue(Core.editNode(index, NodeAction.Rasterize))
        assertNull(Core.readVectorInk(index))
        assertTrue(Core.info().layers[index].node.paint)
        assertContentEquals(image, pixels())
        assertTrue(Core.undo())
        assertContentEquals(before, blob())
        assertTrue(Core.duplicateLayer(index, "Copy"))
        assertContentEquals(before, blob())
        assertTrue(runStroke(40, 10, 40, 42, color = blue))
        assertEquals(2, lines().strokes.size)
        assertContentEquals(before, Core.readVectorInk(index))
    }

    @Test fun trimAtIntersectionsWidenAndRejoinActOnTheSameEditableLayer() {
        create()
        assertTrue(runStroke(5, 26, 264, 26))
        for (x in listOf(76, 175)) assertTrue(runStroke(x, 6, x, 54, color = blue))
        val original = blob()
        val intersections = pixels()
        assertTrue(runStroke(116, 26, mode = StudioVectorInkMode.Trim))
        val trimmed = pixels()
        assertEquals(0, trimmed[26 * width + 118])
        for (x in listOf(30, 211)) assertEquals(intersections[26 * width + x], trimmed[26 * width + x])
        // The lower red is cut back to the crossing, the blue stroke itself remains intact.
        for (x in listOf(76, 175)) {
            assertEquals(intersections[20 * width + x], trimmed[20 * width + x])
            assertTrue(trimmed[26 * width + x] and 255 > 160)
        }
        assertEquals(InkCodec.decode(original).strokes.takeLast(2), lines().strokes.takeLast(2))
        assertTrue(Core.undo())
        assertContentEquals(original, blob())
        assertTrue(runStroke(5, 26, diameter = 32f, mode = StudioVectorInkMode.Widen))
        val widened = lines().strokes.first().points.first().width
        assertTrue(widened > 9f)
        assertTrue(runStroke(5, 26, diameter = 32f, mode = StudioVectorInkMode.Narrow))
        assertTrue(lines().strokes.first().points.first().width < widened)
        assertTrue(runStroke(15, 53, 44, 53))
        assertTrue(runStroke(60, 53, 109, 53))
        assertTrue(runStroke(44, 53, 60, 53, mode = StudioVectorInkMode.Join))
        assertEquals(4, lines().strokes.size)
        assertNotEquals(0, pixels()[53 * width + 52])
    }

    @Test fun modernAndLegacyDocumentsKeepInkAcrossAndroidAndOpenRasterRoundTrips() {
        val dir = Files.createTempDirectory("vector-reopen").toFile()
        try {
            create()
            assertTrue(runStroke(6, 9, 256, 48))
            assertTrue(Core.editNode(current, NodeAction.AddMask))
            assertTrue(Core.info().layers[current].node.hasMask)
            assertTrue(Core.info().layers[current].node.maskSelected)
            assertTrue(Core.selectLayer(current))
            assertFalse(Core.info().layers[current].node.maskSelected)
            assertFalse(Core.editNode(current, NodeAction.ApplyMask))
            val ink = blob()
            val image = pixels()
            for (format in listOf("revp", "ora", "revp")) {
                val target = dir.resolve("drawing.$format")
                DocumentFiles.save(target)
                val entry = vectorEntry(target)
                ZipFile(target).use { zip -> assertContentEquals(ink, zip.getInputStream(zip.getEntry(entry)).readBytes()) }
                Core.closeDocument()
                assertTrue(DocumentFiles.open(target))
                assertTrue(Core.info().layers[current].node.hasMask)
                assertContentEquals(ink, blob())
                assertContentEquals(image, pixels())
            }
            assertTrue(runStroke(80, 2, 80, 54, color = blue))
            assertEquals(2, lines().strokes.size)
            val v1 = ByteBuffer.allocate(28).putInt(1).putInt(1).putInt(red).putInt(1)
                .putFloat(25f).putFloat(20f).putFloat(4f).array()
            val legacy = LayerInfo(0, "v1", true, 255, node = LayerNode(LayerKind.Vector))
            val inputs = DesktopInkLayers(1).apply { accept(0, v1, true) }
            val original = DesktopInkRenderer(width, height).render(InkCodec.decode(v1))
            assertTrue(Core.replaceDocument(width, height, listOf(legacy), arrayOf(original), 0, vector = inputs))
            assertContentEquals(v1, blob())
            val target = dir.resolve("old.revp")
            DocumentFiles.save(target)
            assertTrue(DocumentFiles.open(target))
            assertContentEquals(v1, blob())
            assertTrue(runStroke(55, 9, 120, 9))
            assertEquals(2, lines().strokes.size)
            assertEquals(25f, lines().strokes.first().points.single().x)
            assertTrue(Core.undo())
            assertContentEquals(v1, blob())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun damagedInkNeitherInstallsAPreviewNorAllowsOverwritingItsOriginal() {
        val dir = Files.createTempDirectory("vector-damaged").toFile()
        try {
            create()
            assertTrue(runStroke(40, 21, 259, 21))
            val intact = dir.resolve("intact.revp")
            DocumentFiles.save(intact)
            val ink = vectorEntry(intact)
            val damaged = dir.resolve("damaged.revp")
            ZipFile(intact).use { input ->
                ZipOutputStream(damaged.outputStream()).use { out ->
                    for (item in input.entries()) {
                        val data = input.getInputStream(item).readBytes()
                        if (item.name == ink) data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
                        out.putNextEntry(ZipEntry(item.name))
                        out.write(data)
                        out.closeEntry()
                    }
                }
            }
            val fingerprint = damaged.readBytes()
            val original = blob()
            val state = Core.info()
            assertFailsWith<FileFailure> { DocumentFiles.open(damaged) }
            assertFailsWith<FileFailure> { DocumentFiles.save(damaged) }
            assertContentEquals(fingerprint, damaged.readBytes())
            assertEquals(state, Core.info())
            assertContentEquals(original, blob())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun vectorEntry(file: File) = ZipFile(file).use { zip ->
        zip.entries().asSequence().single { it.name.endsWith(".bin") &&
            (it.name.startsWith("ink/") || it.name.startsWith("data/ink")) }.name
    }
}
