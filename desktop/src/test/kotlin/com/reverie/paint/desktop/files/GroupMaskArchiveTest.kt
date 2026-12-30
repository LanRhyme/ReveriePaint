// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.oraMaskPath
import com.reverie.paint.document.readEntry
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class GroupMaskArchiveTest {
    private val dir = createTempDirectory("group-mask-").toFile()
    private val red = 0xffff0000.toInt()
    private val black = 0xff000000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val mask = intArrayOf(black, -1, -1)

    @AfterTest fun cleanup() {
        Core.closeDocument()
        dir.deleteRecursively()
    }

    private fun scene(defaultBlack: Boolean, pass: Boolean = false, named: Boolean = true) {
        val group = LayerNode(
            LayerKind.Group, maskEnabled = true, maskSelected = true,
            maskDefaultBlack = defaultBlack, maskName = if (named) "Cut" else "", passThrough = pass,
        )
        val ink = LayerNode(depth = 1, maskEnabled = true, maskDefaultBlack = defaultBlack, maskName = if (named) "Ink mask" else "")
        val layers = listOf(
            LayerInfo(0, "Outside", true, 255),
            LayerInfo(0, "Ink", true, 255, node = ink),
            LayerInfo(0, "Folder", true, 255, node = group),
        )
        assertTrue(Core.replaceDocument(
            3, 1, layers, arrayOf(IntArray(3) { blue }, IntArray(3) { red }, intArrayOf()),
            2, arrayOf(null, intArrayOf(-1, black, -1), mask),
        ))
        checkImage()
    }

    private fun checkImage() {
        assertContentEquals(intArrayOf(blue, blue, red), IntArray(3).also { assertTrue(Core.render(it)) })
        assertContentEquals(mask, IntArray(3).also { assertTrue(Core.readLayer(2, it, mask = true)) })
        assertContentEquals(intArrayOf(-1, black, -1), IntArray(3).also { assertTrue(Core.readLayer(1, it, mask = true)) })
    }

    @Test fun saveAndOverwriteKeepTheGroupAndChildPlanesDistinct() {
        for (ext in listOf("revp", "ora")) {
            scene(defaultBlack = true, pass = true)
            Core.ensureLayerUuids()
            val file = dir.resolve("Mix.$ext")
            val original = Core.info().layers.map { it.node }
            assertNotNull(original.last().maskUuid)
            DocumentFiles.save(file)
            Core.closeDocument()
            assertTrue(DocumentFiles.open(file))
            checkImage()
            assertEquals(2, Core.info().active)
            assertEquals(original, Core.info().layers.map { it.node })
            assertTrue(Core.editNode(2, NodeAction.EnableMask, 0))
            DocumentFiles.save(file)
            Core.closeDocument()
            assertTrue(DocumentFiles.open(file))
            assertEquals(original.last().copy(maskEnabled = false), Core.info().layers.last().node)
            assertContentEquals(intArrayOf(red, blue, red), IntArray(3).also { assertTrue(Core.render(it)) })
            assertTrue(Core.editNode(2, NodeAction.EnableMask, 1))
            checkImage()
        }
    }

    @Test fun kraKeepsAnIsolatedGroupMaskAndRejectsAmbiguousExports() {
        scene(defaultBlack = false)
        val kra = dir.resolve("Mix.kra")
        DocumentFiles.export(kra)
        // Krita 5.2 ignores a group mask outside the child stack, even if our reader accepts it.
        ZipFile(kra).use { zip ->
            val xml = zip.readEntry("maindoc.xml").decodeToString()
            val start = xml.indexOf("nodetype=\"grouplayer\"")
            val children = xml.indexOf("<layers>", start)
            val device = xml.indexOf("<mask ", children)
            val ink = xml.indexOf("<layer ", children)
            assertTrue(start >= 0 && children > start && device > children && ink > device)
        }
        Core.closeDocument()
        assertFalse(DocumentFiles.open(kra))
        checkImage()
        val restored = Core.info()
        assertEquals(2, restored.active)
        assertTrue(restored.layers.last().node.maskSelected)
        assertEquals("Cut", restored.layers.last().node.maskName)
        val psd = dir.resolve("Mix.psd")
        assertEquals(FileError.PSD_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(psd) }.issue)
        assertFalse(psd.exists())
        assertTrue(Core.editNode(2, NodeAction.SetPassThrough, 1))
        val other = dir.resolve("Pass.kra")
        assertEquals(FileError.KRA_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(other) }.issue)
        assertFalse(other.exists())
        checkImage()
    }

    @Test fun psdExchangesSeparateAnonymousMasksOnBothFolderAndPaint() {
        scene(defaultBlack = true, named = false)
        val psd = dir.resolve("Masked.psd")
        DocumentFiles.export(psd)
        Core.closeDocument()
        assertFalse(DocumentFiles.open(psd))
        checkImage()
        assertTrue(Core.info().layers.last().node.maskDefaultBlack)
        assertTrue(Core.editNode(2, NodeAction.EnableMask, 0))
        assertContentEquals(intArrayOf(red, blue, red), IntArray(3).also { assertTrue(Core.render(it)) })
    }

    @Test fun invalidGroupMaskCannotReplaceAnOpenDocumentOrAnExistingFile() {
        for (ext in listOf("revp", "ora")) {
            scene(defaultBlack = true)
            val valid = dir.resolve("Mix.$ext")
            DocumentFiles.save(valid)
            val invalid = dir.resolve("Broken.$ext")
            // REVP slots are reserved paper, outside, group, group mask, ink, ink mask.
            val device = if (ext == "revp") "layer_003.png" else oraMaskPath(2)
            ZipFile(valid).use { source ->
                assertNotNull(source.getEntry(device))
                ZipOutputStream(invalid.outputStream()).use { output ->
                    for (entry in source.entries()) {
                        output.putNextEntry(ZipEntry(entry.name))
                        if (entry.name == device) output.write(byteArrayOf(1, 2, 3))
                        else source.getInputStream(entry).use { it.copyTo(output) }
                        output.closeEntry()
                    }
                }
            }
            val original = invalid.readBytes()
            val before = Core.info()
            assertFailsWith<IOException> { DocumentFiles.open(invalid) }
            assertEquals(before, Core.info())
            checkImage()
            assertFailsWith<IOException> { DocumentFiles.save(invalid) }
            assertContentEquals(original, invalid.readBytes())
        }
    }
}
