// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class PsdTreeImportTest {
    private val directory = createTempDirectory("psd-tree").toFile()
    private val file = directory.resolve("Group.psd")
    private val black = 0xff000000.toInt()
    private val gray = 0xff808080.toInt()
    private val red = 0xffff0000.toInt()
    private val mask = intArrayOf(black, gray, -1)

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun install(enabled: Boolean, defaultBlack: Boolean) {
        val layers = listOf(
            LayerInfo(0, "Ink", true, 255, colorLabel = 8, node = LayerNode(
                depth = 1, maskEnabled = enabled, maskDefaultBlack = defaultBlack, maskSelected = true,
            )),
            LayerInfo(0, "Folder", true, 255, colorLabel = 1, node = LayerNode(LayerKind.Group)),
        )
        assertTrue(Core.replaceDocument(
            3, 1, layers, arrayOf(IntArray(3) { red }, intArrayOf()), 0, arrayOf(mask, null),
        ))
    }

    @Test fun userMaskIsIndependentFromHostWithBothPaddingValuesAcrossResizeAndUndo() {
        for (enabled in listOf(true, false)) for (defaultBlack in listOf(false, true)) {
            install(enabled, defaultBlack)
            val exported = directory.resolve("$enabled-$defaultBlack.psd")
            DocumentFiles.export(exported)
            val original = exported.readBytes()
            assertTrue(Core.info().layers.first().node.maskSelected)
            assertTrue(Core.newDocument(1, 1))
            checkGalleryDocument(exported)
            assertEquals(1, Core.info().width)
            assertFalse(DocumentFiles.open(exported))
            val doc = Core.info()
            assertEquals(0, doc.active)
            assertEquals(listOf("Ink", "Folder"), doc.layers.map { it.name })
            assertEquals(listOf(8, 1), doc.layers.map { it.colorLabel })
            assertTrue(doc.layers.last().node.group)
            assertEquals(LayerNode(depth = 1, maskEnabled = enabled, maskDefaultBlack = defaultBlack), doc.layers[0].node)
            assertEquals(if (enabled) 0x80ff0000.toInt() else red, Core.pick(1, 0))
            assertTrue(Core.editNode(0, NodeAction.SelectMask))
            assertTrue(Core.resizeCanvas(5, 1, 1, 0))
            val pad = if (defaultBlack) black else -1
            val expanded = IntArray(5).also { assertTrue(Core.readLayer(0, it, mask = true)) }
            assertContentEquals(intArrayOf(pad, black, gray, -1, pad), expanded)
            assertTrue(Core.undo())
            assertContentEquals(mask, IntArray(3).also { assertTrue(Core.readLayer(0, it, mask = true)) })
            assertContentEquals(IntArray(3) { red }, IntArray(3).also { assertTrue(Core.readLayer(0, it)) })
            assertFailsWith<IOException> { DocumentFiles.export(exported) }
            assertContentEquals(original, exported.readBytes())
        }
    }

    @Test fun damagedFoldersAndUnsupportedMaskPropertiesLeaveDocumentAndOutputAlone() {
        install(true, false)
        DocumentFiles.export(file)
        val bytes = file.readBytes()
        val before = Core.info()
        val start = bytes.toString(Charsets.ISO_8859_1).indexOf("8BIMlsct")
        assertTrue(start > 0)
        file.writeBytes(bytes.copyOf().apply { this[start + 15] = 2 })
        assertFailsWith<IOException> { DocumentFiles.open(file) }
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(0, NodeAction.LockMask, 1))
        val target = directory.resolve("locked.psd")
        assertEquals(FileError.PSD_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(target) }.issue)
        assertFalse(target.exists())
    }
}
