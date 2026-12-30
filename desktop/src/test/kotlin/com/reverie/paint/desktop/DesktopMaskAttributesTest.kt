// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction.*
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopMaskAttributesTest {
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val gray = 0xff808080.toInt()
    private val name = " 轮廓 🖌 & <\"'> "

    @AfterTest fun close() = Core.closeDocument()

    private fun create() {
        assertTrue(Core.newDocument(2, 1, 0, "Ink"))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.setLayerColorLabel(0, 8))
        assertTrue(Core.editNode(0, AddMask))
        assertTrue(Core.fill(0, 0, gray))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.addLayer("Wash"))
        assertTrue(Core.setLayerColorLabel(1, 3))
        assertEquals(0x80ff0000.toInt(), Core.pick(0, 0))
    }

    private fun layer() = Core.info().layers.first()

    private fun pixels(mask: Boolean) = IntArray(2).also { assertTrue(Core.readLayer(0, it, mask)) }

    @Test fun maskOpacityHasIndependentHistoryWithoutChangingCoverageOrTheHost() {
        create()
        assertTrue(Core.setLayerOpacity(0, 187))
        val before = Core.info()
        val projection = Core.pick(0, 0)
        assertEquals(255, layer().node.maskOpacity)
        assertTrue(Core.editNode(0, SetMaskOpacity, 0))
        val after = Core.info()
        val host = before.layers.first()
        assertEquals(host.copy(node = host.node.copy(maskOpacity = 0)), layer())
        assertEquals(before.active, after.active)
        assertEquals(before.undoCount + 1, after.undoCount)
        assertContentEquals(intArrayOf(gray, gray), pixels(mask = true))
        assertContentEquals(intArrayOf(red, red), pixels(mask = false))
        assertEquals(projection, Core.pick(0, 0))
        assertTrue(Core.editNode(0, SetMaskOpacity, 0))
        assertEquals(after, Core.info())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertTrue(Core.editNode(0, ApplyMask))
        assertEquals(LayerNode(), layer().node)
        assertEquals(projection, Core.pick(0, 0))
    }

    @Test fun editingMaskPixelsRetainsOpacityUntilTheMaskIsRemoved() {
        create()
        assertTrue(Core.editNode(0, SetMaskOpacity, 0))
        assertTrue(Core.editNode(0, InvertMask))
        assertEquals(0, layer().node.maskOpacity)
        assertTrue(Core.editNode(0, ClearMask))
        assertEquals(0, layer().node.maskOpacity)
        assertTrue(Core.editNode(0, RemoveMask))
        assertEquals(LayerNode(), layer().node)
        assertTrue(Core.editNode(0, AddMask))
        assertEquals(255, layer().node.maskOpacity)
    }

    @Test fun maskOpacityRespectsMaskHostAndParentLocksEvenWhenHidden() {
        create()
        assertTrue(Core.editNode(0, Group, name = "Group"))
        assertTrue(Core.editNode(0, EnableMask, 0))
        assertTrue(Core.editNode(0, SetMaskOpacity, 37))
        fun checkLocked() {
            val locked = Core.info()
            assertFalse(Core.editNode(0, SetMaskOpacity, 255))
            assertEquals(locked, Core.info())
        }
        assertTrue(Core.editNode(0, LockMask, 1))
        checkLocked()
        assertTrue(Core.editNode(0, LockMask, 0))
        for (index in 0..1) {
            assertTrue(Core.setLayerLocked(index, true))
            checkLocked()
            assertTrue(Core.setLayerLocked(index, false))
        }
        assertEquals(37, layer().node.maskOpacity)
        assertTrue(Core.editNode(0, SetMaskOpacity, 255))
        assertEquals(255, layer().node.maskOpacity)
        assertEquals(false, layer().node.maskEnabled)
    }

    @Test fun unselectedMaskAttributesHaveIndependentUndoWithoutSelectingOrRenamingTheHost() {
        create()
        assertTrue(Core.setLayerLocked(0, true))
        val before = Core.info()
        assertEquals(1, before.active)
        val host = before.layers.first()
        assertFalse(host.node.maskSelected)
        assertTrue(Core.editNode(0, LockMask, 1))
        val locked = host.copy(node = host.node.copy(maskLocked = true))
        assertEquals(locked, layer())
        assertTrue(Core.editNode(0, RenameMask, name = name))
        val renamed = Core.info()
        assertEquals(locked.copy(node = locked.node.copy(maskName = name)), layer())
        assertEquals(before.layers.last(), renamed.layers.last())
        assertEquals(before.active, renamed.active)
        assertEquals(before.undoCount + 2, renamed.undoCount)
        assertEquals(0x80ff0000.toInt(), Core.pick(0, 0))
        assertTrue(Core.editNode(0, RenameMask, name = name))
        assertTrue(Core.editNode(0, LockMask, 1))
        assertEquals(renamed, Core.info())
        assertTrue(Core.undo())
        assertEquals(locked, layer())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 2), Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.redo())
        assertEquals(renamed, Core.info())
        assertTrue(Core.editNode(0, LockMask, 0))
        assertEquals(host.copy(node = host.node.copy(maskName = name)), layer())
        assertTrue(layer().locked)
    }

    @Test fun lockedMaskProtectsOnlyItsOwnPixelsAndCannotBeAppliedOrDeleted() {
        create()
        assertTrue(Core.editNode(0, RenameMask, name = name))
        assertTrue(Core.editNode(0, LockMask, 1))
        assertTrue(Core.editNode(0, SelectMask))
        val before = Core.info()
        assertTrue(layer().node.maskSelected)
        assertFalse(layer().locked)
        assertFalse(Core.beginStroke(.5f, .5f, 1f, -1, 2f, Core.ROUND))
        assertFalse(Core.fill(0, 0, -1))
        assertFalse(Core.clearLayer())
        for (op in listOf(InvertMask, ClearMask, ApplyMask, RemoveMask)) assertFalse(Core.editNode(0, op))
        assertFalse(Core.removeLayer(0))
        assertEquals(before, Core.info())
        assertContentEquals(intArrayOf(gray, gray), pixels(mask = true))
        assertTrue(Core.editNode(0, EnableMask, 0))
        assertEquals(red, Core.pick(0, 0))
        assertTrue(Core.editNode(0, EnableMask, 1))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.fill(0, 0, blue))
        assertEquals(0x800000ff.toInt(), Core.pick(0, 0))
        assertContentEquals(intArrayOf(gray, gray), pixels(mask = true))
        assertTrue(Core.editNode(0, SelectMask))
        assertTrue(Core.editNode(0, LockMask, 0))
        assertTrue(Core.fill(0, 0, -1))
        assertEquals(blue, Core.pick(0, 0))
        assertTrue(Core.editNode(0, RemoveMask))
        assertEquals(LayerNode(), layer().node)
        assertTrue(Core.undo())
        assertEquals(name, layer().node.maskName)
        assertTrue(Core.editNode(0, ApplyMask))
        assertEquals(LayerNode(), layer().node)
    }

    @Test fun rejectedMetadataAndDetachedMaskOperationsLeaveTheExistingWorkUntouched() {
        create()
        val before = Core.info()
        for (index in listOf(-1, 1, 2)) {
            assertFalse(Core.editNode(index, LockMask, 1))
            assertFalse(Core.editNode(index, SetMaskOpacity, 127))
            assertFalse(Core.editNode(index, RenameMask, name = name))
        }
        for (value in listOf(-1, 256)) {
            assertFalse(Core.editNode(0, SetMaskOpacity, value))
            val invalid = layer().copy(node = layer().node.copy(maskOpacity = value))
            assertFalse(Core.replaceDocument(
                1, 1, listOf(invalid), arrayOf(intArrayOf(red)), 0, arrayOf(intArrayOf(gray)),
            ))
        }
        for (value in listOf(-1, 2, 256)) assertFalse(Core.editNode(0, LockMask, value))
        for (invalid in listOf("", "  ", "a\u0000b", "\ud800", "x".repeat(Core.MAX_NAME_LENGTH + 1))) {
            assertFalse(Core.editNode(0, RenameMask, name = invalid))
        }
        val orphans = listOf(
            LayerNode(maskName = name), LayerNode(maskLocked = true),
            LayerNode(maskDefaultBlack = true), LayerNode(maskOpacity = 0),
        )
        for (node in orphans) {
            val detached = LayerInfo(0, "Orphan", true, 255, node = node)
            assertFalse(Core.replaceDocument(1, 1, listOf(detached), arrayOf(intArrayOf(red)), 0))
        }
        assertEquals(before, Core.info())
        assertContentEquals(intArrayOf(red, red), pixels(mask = false))
        assertContentEquals(intArrayOf(gray, gray), pixels(mask = true))
    }

    @Test fun reopenedInvertedMaskKeepsItsFlipAxisAndBlackCanvasPadding() {
        val black = 0xff000000.toInt()
        val host = LayerInfo(0, "Ink", true, 255, colorLabel = 8, node = LayerNode(maskEnabled = true))
        val original = intArrayOf(black, gray, -1, -1, -1)
        assertTrue(Core.replaceDocument(5, 1, listOf(host), arrayOf(IntArray(5) { red }), 0, arrayOf(original)))
        assertTrue(Core.editNode(0, SelectMask))
        assertTrue(Core.editNode(0, InvertMask))
        assertTrue(Core.editNode(0, SetMaskOpacity, 73))
        assertTrue(Core.setLayerOpacity(0, 182))
        assertTrue(Core.flipLayerAt(0, horizontal = true))
        val directory = createTempDirectory("reverie-inverted-mask-").toFile()
        try {
            val file = directory.resolve("inverted.ora")
            DocumentFiles.save(file)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            assertTrue(layer().node.maskDefaultBlack)
            assertEquals(73, layer().node.maskOpacity)
            assertEquals(182, layer().opacity)
            assertTrue(layer().node.maskSelected)
            assertEquals(8, layer().colorLabel)
            assertTrue(Core.flipLayerAt(0, horizontal = true))
            assertTrue(Core.resizeCanvas(7, 1, 1, 0))
            val result = IntArray(7)
            assertTrue(Core.readLayer(0, result, true))
            assertContentEquals(intArrayOf(black, -1, 0xff7f7f7f.toInt(), black, black, black, black), result)
            assertTrue(Core.editNode(0, InvertMask))
            assertFalse(layer().node.maskDefaultBlack)
            assertTrue(Core.undo())
            assertTrue(layer().node.maskDefaultBlack)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun firstEditAfterOpeningARecoveryCheckpointStillTargetsTheMask() {
        create()
        assertTrue(Core.editNode(0, SelectMask))
        val directory = createTempDirectory("reverie-mask-recovery-").toFile()
        try {
            RecoveryStore(directory).use { recovery ->
                recovery.checkpoint()
                val checkpoint = recovery.snapshots().single()
                assertTrue(Core.newDocument(1, 1))
                DocumentFiles.open(checkpoint.path.toFile())
                assertEquals(0, Core.info().active)
                assertTrue(layer().node.maskSelected)
                assertTrue(Core.fill(0, 0, -1))
                assertContentEquals(intArrayOf(red, red), pixels(mask = false))
                assertContentEquals(intArrayOf(-1, -1), pixels(mask = true))
                assertTrue(Core.undo())
                assertContentEquals(intArrayOf(gray, gray), pixels(mask = true))
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun oraRestoresTheMaskEditTargetAlongWithItsLockNameAndLayerColorLabels() {
        create()
        assertTrue(Core.editNode(0, SelectMask))
        assertTrue(Core.editNode(0, RenameMask, name = name))
        assertTrue(Core.editNode(0, LockMask, 1))
        val directory = createTempDirectory("reverie-mask-").toFile()
        try {
            val file = directory.resolve("paired.ora")
            DocumentFiles.save(file)
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            val reopened = Core.info()
            assertEquals(0, reopened.active)
            assertEquals(listOf("Ink", "Wash"), reopened.layers.map { it.name })
            assertEquals(listOf(8, 3), reopened.layers.map { it.colorLabel })
            val expected = LayerNode(maskEnabled = true, maskSelected = true, maskLocked = true, maskName = name)
            assertEquals(expected, layer().node)
            assertFalse(layer().locked)
            assertEquals(LayerNode(), reopened.layers.last().node)
            assertContentEquals(intArrayOf(red, red), pixels(mask = false))
            assertContentEquals(intArrayOf(gray, gray), pixels(mask = true))
            assertEquals(0x80ff0000.toInt(), Core.pick(0, 0))
            assertFalse(Core.fill(0, 0, -1))
        } finally {
            directory.deleteRecursively()
        }
    }
}
