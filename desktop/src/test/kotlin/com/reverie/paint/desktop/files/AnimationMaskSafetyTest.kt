// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.maskCoverage
import com.reverie.paint.studio.TimelineAction
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class AnimationMaskSafetyTest {
    private val directory = createTempDirectory("animation-mask").toFile()
    private val width = 131
    private val height = 70
    private val red = 0xffff0000.toInt()

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun mask() = IntArray(width * height).also { assertTrue(Core.readLayer(1, it, mask = true)) }

    private fun paint(animated: Boolean): IntArray {
        assertTrue(Core.newDocument(width, height, 0))
        if (animated) {
            val info = Core.info()
            assertTrue(Core.editTimeline(info.revision, info.layers[0].id, TimelineAction.Enable.code, 0, 0))
        }
        assertTrue(Core.addLayer("Top"))
        assertTrue(Core.editNode(1, NodeAction.AddMask))
        fun dab(x: Int, y: Int, color: Int, brush: Int = Core.ROUND) {
            assertTrue(Core.beginStroke(x + .5f, y + .5f, 1f, color, 10f, brush))
            assertTrue(Core.endStroke())
        }
        dab(12, 12, 0xff888888.toInt())
        dab(64, 12, red)
        dab(81, 12, 0x4000ff00)
        dab(129, 66, red, Core.ERASER)
        return mask()
    }

    @Test fun animatedEditsKeepCoverageWhileStaticOraUndoAndRedoKeepTheUnderlyingPixels() {
        val original = paint(animated = false)
        assertEquals(red, original[12 * width + 64])
        assertEquals(0, original[66 * width + 129])
        val ora = directory.resolve("Colors.ora")
        DocumentFiles.save(ora)
        Core.closeDocument()
        assertTrue(DocumentFiles.open(ora))
        assertContentEquals(original, mask())
        assertEquals(FileError.ANIMATION_MASK, assertFailsWith<FileFailure> { checkAnimationAssets() }.issue)
        assertContentEquals(original, mask())

        val actual = paint(animated = true)
        val expected = IntArray(original.size) { i ->
            val p = original[i]
            val gray = maskCoverage(p ushr 16 and 255, p ushr 8 and 255, p and 255, p ushr 24)
            0xff000000.toInt() or (gray * 0x010101)
        }
        assertContentEquals(expected, actual)
        assertEquals(0xff4d4d4d.toInt(), actual[12 * width + 64])
        assertTrue((actual[12 * width + 81] and 255) in 1..254)
        assertTrue(Core.undo())
        assertEquals(-1, mask()[66 * width + 129])
        assertTrue(Core.redo())
        assertContentEquals(expected, mask())
        val timeline = assertNotNull(Core.timeline())
        val saved = DocumentFiles.saveProject(directory.resolve("Drawing.revp"), null)
        RecoveryStore(directory.resolve("autosave")).use { store ->
            store.checkpoint()
            for (version in listOf(saved, store.snapshots().single())) {
                Core.closeDocument()
                assertIs<OpenedDocument>(openForDisplay(version, recovery = version != saved))
                assertEquals(timeline, Core.timeline())
                assertContentEquals(expected, mask())
            }
        }
    }
}
