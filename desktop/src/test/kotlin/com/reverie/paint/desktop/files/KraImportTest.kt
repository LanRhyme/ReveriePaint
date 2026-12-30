// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.DesktopTemplateStore
import com.reverie.paint.document.NodeAction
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

    @Test fun orphanCloneDevicesAndDanglingLinksLeaveTheLiveDocumentIntact() {
        val id = "{84d7a531-987e-4223-aec8-c8a78c0e3fab}"
        val link = """<layer name="Copy" filename="layer3" nodetype="clonelayer" clonefromuuid="$id" clonetype="1"/>"""
        val source = manifest.replace("<layers>", "<layers>$link")
            .replace("""name="Ink"""", """name="Ink" uuid="$id"""")
        assertTrue(Core.newDocument(8, 7))
        val live = Core.info()
        for (orphan in listOf(false, true)) {
            write {
                val xml = if (orphan) source else source.replace(""" uuid="$id"""", "")
                this["maindoc.xml"] = xml.encodeToByteArray()
                if (orphan) this["Study/layers/layer3"] = empty
            }
            assertFailsWith<FileFailure> { DocumentFiles.open(file) }
            assertEquals(live, Core.info())
        }
    }

    @Test fun opensIndependentLayersChecksPreviewsAndRoundTripsAsOraWithoutChangingKritaFile() {
        write()
        val source = file.readBytes()
        assertTrue("kra" in DocumentFiles.openExtensions)
        assertFalse("kra" in DocumentFiles.projectExtensions)
        assertTrue("kra" in DocumentFiles.exportExtensions)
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

    private val maskPath = "Study/layers/mask0.pixelselection"
    private val maskedManifest = manifest.replace(
        """locked="1" selected="true"/>""",
        """
           ><masks><mask filename="mask0" nodetype="transparencymask" name="Soft edge"
              x="1" y="1" visible="1" locked="0" opacity="255" selected="true"/></masks></layer>
        """,
    ).encodeToByteArray()

    private fun MutableMap<String, ByteArray>.attachMask() {
        this["maindoc.xml"] = maskedManifest
        val header = shortHeader.replace("SIZE 4", "SIZE 1") + "1\n0,0,LZF,4097\n"
        this[maskPath] = header.encodeToByteArray() + byteArrayOf(0, 0, -128) + ByteArray(4094) { -1 }
    }

    @Test fun localSelectionKeepsItsOwnOffsetDefaultAndHostWithoutChangingTransparency() {
        fun MutableMap<String, ByteArray>.attachSelection() {
            attachMask()
            val xml = maskedManifest.decodeToString().replace("transparencymask", "selectionmask")
            this["maindoc.xml"] = xml.replace("selected=", """active="1" selected=""").encodeToByteArray()
            this["$maskPath.defaultpixel"] = byteArrayOf(-1)
        }
        write { attachSelection() }
        val original = file.readBytes()
        checkGalleryDocument(file)
        assertFalse(DocumentFiles.open(file))
        val info = Core.info()
        assertEquals(0, info.active)
        assertNull(info.selection)
        assertFalse(info.layers.first().node.hasMask)
        val selection = Core.storedSelections().single()
        assertEquals(0, selection.hostIndex)
        assertEquals("Soft edge", selection.name)
        val coverage = ByteArray(20) { -1 }.apply {
            this[6] = 0
            this[7] = -128
        }
        assertContentEquals(coverage, Core.storedSelectionMask(selection.id))
        assertTrue(Core.loadSelection(selection.id, 0))
        assertNotNull(Core.info().selection)
        val revp = folder.resolve("Local.revp")
        DocumentFiles.save(revp)
        assertTrue(DocumentFiles.open(revp))
        assertEquals(listOf(selection), Core.storedSelections())
        assertContentEquals(coverage, Core.storedSelectionMask(selection.id))
        assertContentEquals(original, file.readBytes())

        val stable = Core.info()
        fun reject() {
            assertFailsWith<FileFailure> { DocumentFiles.open(file) }
            assertFailsWith<FileFailure> { checkGalleryDocument(file) }
            assertEquals(stable, Core.info())
            assertContentEquals(coverage, Core.storedSelectionMask(selection.id))
        }
        corruptChecksum(maskPath)
        reject()
        write { attachSelection(); remove("$maskPath.defaultpixel") }
        reject()
        write { attachSelection(); remove(maskPath) }
        reject()
        write {
            attachSelection()
            this[maskPath] = (shortHeader.replace("SIZE 4", "SIZE 1") + "0\n").encodeToByteArray()
            this["$maskPath.defaultpixel"] = byteArrayOf(0)
        }
        reject()
    }

    @Test fun selectedMaskRemainsEditableWithoutChangingPaintOnImportUndoAndOraReopen() {
        write { attachMask() }
        val original = file.readBytes()
        checkGalleryDocument(file)
        val opened = DocumentFiles.load(file)
        assertEquals(0, Core.info().active)
        assertTrue(Core.info().layers.first().node.maskSelected)
        val mask = IntArray(20) { -1 }.apply {
            this[6] = 0xff000000.toInt()
            this[7] = 0xff808080.toInt()
        }
        fun checkCoverage(enabled: Boolean) {
            val node = Core.info().layers.first().node
            assertEquals("Soft edge", node.maskName)
            assertEquals(enabled, node.maskEnabled)
            assertContentEquals(mask, IntArray(20).also { assertTrue(Core.readLayer(0, it, mask = true)) })
            val paint = IntArray(20).also { assertTrue(Core.readLayer(0, it)) }
            assertTrue(paint.all { it == 0xff010203.toInt() })
            val rendered = IntArray(20).also { assertTrue(Core.render(it)) }
            assertEquals(if (enabled) 0 else 255, rendered[6] ushr 24)
            assertEquals(if (enabled) 128 else 255, rendered[7] ushr 24)
        }
        checkCoverage(true)
        assertTrue(Core.editNode(0, NodeAction.EnableMask, 0))
        checkCoverage(false)
        assertTrue(Core.undo())
        checkCoverage(true)
        assertTrue(Core.redo())
        val copy = folder.resolve("mask.ora")
        DocumentFiles.saveProject(copy, null, opened.metadata)
        Core.closeDocument()
        DocumentFiles.load(copy)
        checkCoverage(false)
        assertTrue(Core.editNode(0, NodeAction.EnableMask, 1))
        checkCoverage(true)
        assertContentEquals(original, file.readBytes())
    }

    @Test fun kritaExplicitBlackMaskDefaultHidesMissingTilesAndSurvivesOraReopen() {
        write {
            this["maindoc.xml"] = maskedManifest
            this[maskPath] = (shortHeader.replace("SIZE 4", "SIZE 1") + "0\n").encodeToByteArray()
            this["$maskPath.defaultpixel"] = byteArrayOf(0)
        }
        val opened = DocumentFiles.load(file)
        fun checkBlack() {
            assertTrue(Core.info().layers.first().node.maskDefaultBlack)
            assertContentEquals(IntArray(20) { 0xff000000.toInt() },
                IntArray(20).also { assertTrue(Core.readLayer(0, it, mask = true)) })
        }
        checkBlack()
        val copy = folder.resolve("black.ora")
        DocumentFiles.saveProject(copy, null, opened.metadata)
        Core.closeDocument()
        DocumentFiles.load(copy)
        checkBlack()
    }

    @Test fun layerAndMaskChecksumsAreCheckedEvenWhenPixelBytesStillDecode() {
        for (path in listOf("Study/layers/layer2", maskPath)) {
            write { attachMask() }
            corruptChecksum(path)
            assertNotNull(readRecentPreview(file, metadataOnly = true))
            assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> { DocumentFiles.open(file) }.issue)
            assertFailsWith<FileFailure> { DesktopTemplateStore(folder).importFile(file, "Corrupt") }
        }
    }

    private fun corruptChecksum(path: String) {
        val original = file.readBytes()
        val bytes = ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN)
        val name = path.encodeToByteArray()
        val central = (0..original.size - 46 - name.size).single { offset ->
            bytes.getInt(offset) == 0x02014b50 && bytes.getShort(offset + 28).toInt() == name.size &&
                original.copyOfRange(offset + 46, offset + 46 + name.size).contentEquals(name)
        }
        bytes.putInt(central + 16, bytes.getInt(central + 16) xor 1)
        file.writeBytes(original)
    }

    @Test fun kritaLayerStateAnnotationFromPsdIsBoundedAndNeverOverridesTheKraSelection() {
        val type = "PSD Resource Block: 1024"
        val path = "Study/annotations/$type"
        val section = """<Annotations><Annotation description="Layer state info" type="$type"/></Annotations>"""
        val original = manifest.replace("</IMAGE>", "$section</IMAGE>")
        fun archive(name: String?, content: ByteArray = byteArrayOf(0, 1), xml: String = original) = write {
            this["maindoc.xml"] = xml.encodeToByteArray()
            if (name != null) this[name] = content
        }
        archive(path)
        assertFalse(DocumentFiles.open(file))
        assertEquals("Base", Core.info().layers[Core.info().active].name)
        val before = Core.info()
        fun reject() {
            assertFailsWith<FileFailure> { DocumentFiles.open(file) }
            assertEquals(before, Core.info())
        }
        for (name in listOf(null, "Other/annotations/$type", "C:/annotations/$type", "$path:extra")) {
            archive(name)
            reject()
        }
        archive(path, byteArrayOf(1, 2, 3))
        reject()
        archive(path, xml = manifest)
        reject()
        archive(path, xml = original.replace(type, "Unknown"))
        reject()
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
        reject(FileError.DAMAGED) { this["maindoc.xml"] = maskedManifest }
        reject(FileError.KRA_FEATURES) {
            attachMask()
            this["$maskPath.defaultpixel"] = byteArrayOf(42)
        }
        reject(FileError.DAMAGED) {
            attachMask()
            this[maskPath] = getValue(maskPath).dropLast(1).toByteArray()
        }
        reject(FileError.KRA_FEATURES) {
            attachMask()
            this[maskPath] = empty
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
