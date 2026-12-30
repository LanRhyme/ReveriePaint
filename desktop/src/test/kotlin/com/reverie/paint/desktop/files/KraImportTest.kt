// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopTemplateStore
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class KraImportTest {
    private val folder = createTempDirectory("kra-import").toFile()
    private val file = folder.resolve("Layers.KrA")
    private val shortHeader = "VERSION 2\nTILEWIDTH 64\nTILEHEIGHT 64\nPIXELSIZE 4\nDATA "
    private val empty = (shortHeader + "0\n").encodeToByteArray()
    private val manifest = """
        <?xml version="1.0" standalone="yes"?>
        <!DOCTYPE DOC PUBLIC '-//KDE//DTD krita 2.0//EN' 'http://www.calligra.org/DTD/krita-2.0.dtd'>
        <DOC xmlns="http://www.calligra.org/DTD/krita" syntaxVersion="2.0" editor="Krita" kritaVersion="5.0.0">
         <IMAGE name="Study" mime="application/x-kra" width="5" height="4" colorspacename="RGBA"
                profile="sRGB built-in" x-res="360" y-res="360">
          <layers>
           <layer name="Ink" nodetype="paintlayer" filename="layer2" x="1" y="2" opacity="183"
                  channelflags="" channellockflags="1110" colorlabel="2" compositeop="normal"/>
           <layer name="Base" nodetype="paintlayer" filename="layer1" locked="1" selected="true"/>
          </layers>
         </IMAGE>
        </DOC>
    """.trimIndent()

    @AfterTest fun cleanup() {
        Core.closeDocument()
        folder.deleteRecursively()
    }

    private fun write(edit: MutableMap<String, ByteArray>.() -> Unit = {}) {
        val layer = (shortHeader + "1\n0,0,LZF,16385\n").encodeToByteArray() +
            byteArrayOf(0, 0x33, 0x22, 0x11, 1) + ByteArray(16384 - 4)
        val parts = mutableMapOf(
            "mimetype" to "application/x-krita".encodeToByteArray(),
            "maindoc.xml" to manifest.encodeToByteArray(),
            "Study/layers/layer2" to layer,
            "Study/layers/layer2.defaultpixel" to ByteArray(4),
            "Study/layers/layer1" to empty,
            "Study/layers/layer1.defaultpixel" to byteArrayOf(3, 2, 1, -1),
            // Never substitute the preview for the editable layers.
            "mergedimage.png" to byteArrayOf(0),
        ).apply(edit)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun checkLayers() {
        val info = Core.info()
        assertEquals(5 to 4, info.width to info.height)
        assertEquals(listOf("Base", "Ink"), info.layers.map { it.name })
        assertEquals(0, info.active)
        assertTrue(info.layers.first().locked)
        val ink = info.layers.last()
        assertTrue(ink.alphaLocked)
        assertEquals(183, ink.opacity)
        assertEquals(2, ink.colorLabel)
        val pixels = IntArray(20)
        assertTrue(Core.readLayer(0, pixels))
        assertTrue(pixels.all { it == 0xff010203.toInt() })
        assertTrue(Core.readLayer(1, pixels))
        assertContentEquals(IntArray(20).apply { this[11] = 0x01112233 }, pixels)
    }

    @Test fun opensIndependentLayersChecksPreviewsAndRoundTripsAsOraWithoutChangingKritaFile() {
        write()
        val source = file.readBytes()
        assertTrue("kra" in DocumentFiles.openExtensions)
        assertFalse("kra" in DocumentFiles.projectExtensions || "kra" in DocumentFiles.exportExtensions)
        checkGalleryDocument(file)
        val preview = RecentPreview(null, 5, 4, 2, dpi = 360)
        assertEquals(preview, readRecentPreview(file))
        assertEquals(preview, readRecentPreview(file, metadataOnly = true))
        val store = DesktopTemplateStore(folder)
        val template = store.importFile(file, "Sketch").templates.single()
        assertEquals(2, template.layerCount)
        assertEquals(360, template.dpi)
        val opened = DocumentFiles.load(file)
        assertFalse(opened.writable)
        assertEquals(360, opened.metadata.dpi)
        checkLayers()
        assertFailsWith<FileFailure> { DocumentFiles.save(file) }
        val copy = folder.resolve("copy.ora")
        DocumentFiles.saveProject(copy, null, opened.metadata)
        Core.closeDocument()
        assertEquals(360, DocumentFiles.load(copy).metadata.dpi)
        checkLayers()
        assertContentEquals(source, file.readBytes())
    }

    @Test fun selectedIsolatedGroupAndEmptySiblingSurviveInstallationAndOraReopen() {
        val grouped = manifest.replace(" selected=\"true\"", "").replace("<layers>", """
            <layers>
             <layer name="Study" nodetype="grouplayer" filename="layer3" selected="true" opacity="128">
              <layers>
        """).replace("</layers>", """
              </layers>
             </layer>
             <layer name="Empty" nodetype="grouplayer"><layers/></layer>
            </layers>
        """)
        write { this["maindoc.xml"] = grouped.encodeToByteArray() }
        val source = file.readBytes()
        fun checkTree() {
            val info = Core.info()
            assertEquals(listOf("Empty", "Base", "Ink", "Study"), info.layers.map { it.name })
            assertEquals(listOf(0, 1, 1, 0), info.layers.map { it.node.depth })
            assertEquals(3, info.active)
            assertTrue(info.layers[3].node.group)
            assertEquals(128, info.layers[3].opacity)
            val pixels = IntArray(20)
            assertTrue(Core.readLayer(2, pixels))
            assertContentEquals(IntArray(20).apply { this[11] = 0x01112233 }, pixels)
        }
        checkGalleryDocument(file)
        val opened = DocumentFiles.load(file)
        checkTree()
        val copy = folder.resolve("grouped.ora")
        DocumentFiles.saveProject(copy, null, opened.metadata)
        Core.closeDocument()
        DocumentFiles.load(copy)
        checkTree()
        assertContentEquals(source, file.readBytes())
    }

    @Test fun layerChecksumIsCheckedEvenWhenPixelBytesStillDecode() {
        write()
        val original = file.readBytes()
        val bytes = ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN)
        val name = "Study/layers/layer2".encodeToByteArray()
        val central = (0..original.size - 46 - name.size).single { offset ->
            bytes.getInt(offset) == 0x02014b50 && bytes.getShort(offset + 28).toInt() == name.size &&
                original.copyOfRange(offset + 46, offset + 46 + name.size).contentEquals(name)
        }
        bytes.putInt(central + 16, bytes.getInt(central + 16) xor 1)
        file.writeBytes(original)
        assertNotNull(readRecentPreview(file, metadataOnly = true))
        assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { DocumentFiles.open(file) }.issue)
        assertFailsWith<FileFailure> { DesktopTemplateStore(folder).importFile(file, "Corrupt") }
    }

    @Test fun missingOrDamagedTopLayerAndExtraChannelsDoNotReplaceOpenDocumentOrPublishTemplate() {
        write()
        DocumentFiles.open(file)
        val store = DesktopTemplateStore(folder)
        fun reject(error: FileError, change: MutableMap<String, ByteArray>.() -> Unit) {
            write(change)
            val bytes = file.readBytes()
            assertEquals(error, assertFailsWith<FileFailure> { DocumentFiles.open(file) }.issue)
            assertFailsWith<FileFailure> { checkGalleryDocument(file) }
            assertFailsWith<FileFailure> { store.importFile(file, "Bad") }
            assertTrue(store.load().templates.isEmpty())
            checkLayers()
            assertContentEquals(bytes, file.readBytes())
        }
        reject(FileError.DAMAGED) { remove("Study/layers/layer2") }
        reject(FileError.DAMAGED) { this["Study/layers/layer2"] = empty + 1.toByte() }
        reject(FileError.DAMAGED) { this["Study/layers/layer2.defaultpixel"] = ByteArray(3) }
        reject(FileError.DAMAGED) { this["Study/layers/layer2.icc"] = ByteArray(3) }
        reject(FileError.KRA_FEATURES) { this["Study/layers/layer1.f2"] = empty }
        reject(FileError.KRA_FEATURES) { this["maindoc.xml"] = manifest.replace("paintlayer", "grouplayer").encodeToByteArray() }
        reject(FileError.DAMAGED) { this["../layers/mask"] = empty }
    }
}
