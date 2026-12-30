// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterSelection
import com.reverie.paint.document.readEntry
import com.reverie.paint.document.selectionPath
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class StoredSelectionFilesTest {
    private val directory = Files.createTempDirectory("stored-selections").toFile()
    private val first = RasterSelection("one 🪷", " 选区 & <\"🌷\"> ")
    private val second = first.copy(id = "two")
    private val rectangle = ByteArray(15) { if (it % 5 in 1..3 && it < 10) -1 else 0 }
    private val inverse = ByteArray(15) { if (rectangle[it] == 0.toByte()) -1 else 0 }

    @AfterTest
    fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun saveSelections() {
        assertTrue(Core.setSelection(1, 0, 3, 2))
        assertTrue(Core.saveSelection(first.id, first.name))
        assertTrue(Core.invertSelection())
        assertTrue(Core.saveSelection(second.id, second.name))
    }

    private fun verifySelections() {
        assertNull(Core.info().selection)
        assertEquals(listOf(first, second), Core.storedSelections())
        assertContentEquals(rectangle, Core.storedSelectionMask(first.id))
        assertContentEquals(inverse, Core.storedSelectionMask(second.id))
        assertTrue(Core.loadSelection(first.id, 0))
        assertEquals(3, Core.info().selection?.width)
    }

    @Test
    fun oraAndRevpKeepSoftLocalMasksSeparateFromTransparencyAndGlobalSelections() {
        val soft = ByteArray(15) { (it * 17).toByte() }
        val layer = LayerInfo(0, "Masked", true, 255, node = LayerNode(maskEnabled = true, maskDefaultBlack = true))
        val transparency = IntArray(15) { 0xff808080.toInt() }
        val local = first.copy(hostIndex = 0)
        assertTrue(Core.replaceDocument(5, 3, listOf(layer), arrayOf(IntArray(15) { -1 }), 0,
            arrayOf(transparency), listOf(local, second), arrayOf(soft, inverse)))
        assertTrue(Core.addLayer("Other"))
        assertTrue(Core.moveLayer(0, 1))
        for (extension in listOf("ora", "revp", "ora")) {
            val file = File(directory, "local.$extension")
            DocumentFiles.save(file)
            assertTrue(Core.newDocument(2, 2))
            assertTrue(DocumentFiles.open(file))
            assertEquals(listOf(local.copy(hostIndex = 1), second), Core.storedSelections())
            assertContentEquals(soft, Core.storedSelectionMask(local.id))
            assertContentEquals(inverse, Core.storedSelectionMask(second.id))
            val mask = IntArray(15)
            assertTrue(Core.readLayer(1, mask, mask = true))
            assertContentEquals(transparency, mask)
        }
        val revp = File(directory, "original.revp")
        revp.writeText("keep")
        assertFailsWith<FileFailure> { DocumentFiles.save(revp) }
        assertEquals("keep", revp.readText())
    }

    @Test
    fun groupSelectionsSurviveRecoveryRevpAndKraBesideAnIndependentTransparencyMask() {
        // REVP infers a black default from non-white ink. KRA export requires a white default.
        for (extension in listOf("revp", "kra")) verifyGroupSelectionFiles(extension)
    }

    private fun verifyGroupSelectionFiles(format: String) {
        val layers = listOf(
            LayerInfo(0, "Ink", true, 255, node = LayerNode(depth = 2)),
            LayerInfo(0, "Folder", true, 255, node = LayerNode(
                LayerKind.Group, depth = 1, maskEnabled = true, maskDefaultBlack = format == "revp",
            )),
            LayerInfo(0, "Folder", true, 255, node = LayerNode(LayerKind.Group, passThrough = true)),
        )
        val local = listOf(
            first.copy(name = "Soft", hostIndex = 1),
            second.copy(name = "Inverse", hostIndex = 1),
            RasterSelection("third", "Parent", 2),
        )
        val soft = ByteArray(15) { (it * 17).toByte() }
        val alpha = IntArray(15) { if (it % 3 == 1) -1 else 0xff606060.toInt() }
        assertTrue(Core.replaceDocument(
            5, 3, layers, arrayOf(IntArray(15) { -1 }, IntArray(0), IntArray(0)), 1,
            arrayOf(null, alpha, null), local, arrayOf(soft, inverse, rectangle),
        ))
        fun verify() {
            val stored = Core.storedSelections().associateBy { it.name }
            assertEquals(3, stored.size)
            for ((i, bytes) in listOf(soft, inverse, rectangle).withIndex()) {
                val item = stored.getValue(local[i].name)
                assertEquals(local[i].hostIndex, item.hostIndex)
                assertContentEquals(bytes, Core.storedSelectionMask(item.id))
            }
            val mask = IntArray(15)
            assertTrue(Core.readLayer(1, mask, mask = true))
            assertContentEquals(alpha, mask)
            assertEquals(format == "revp", Core.info().layers[1].node.maskDefaultBlack)
            assertTrue(Core.info().layers[2].node.passThrough)
            assertTrue(Core.selectLayer(1))
            assertFalse(Core.loadSelection(stored.getValue("Parent").id, 0))
            assertTrue(Core.loadSelection(stored.getValue("Soft").id, 0))
            assertTrue(Core.selectLayer(2))
            assertTrue(Core.loadSelection(stored.getValue("Parent").id, 0))
        }
        val recovery = File(directory, "recovery-$format")
        RecoveryStore(recovery).use { it.checkpoint() }
        assertTrue(Core.newDocument(1, 1))
        RecoveryStore(recovery).use { store ->
            assertTrue(DocumentFiles.open(store.abandoned().single()))
            verify()
        }
        for (extension in listOf("ora", format)) {
            val file = File(directory, if (extension == "ora") "groups-$format.ora" else "groups.$extension")
            if (extension == "kra") DocumentFiles.export(file) else DocumentFiles.save(file)
            assertTrue(Core.newDocument(1, 1))
            assertEquals(extension != "kra", DocumentFiles.open(file))
            verify()
        }
    }

    @Test
    fun invalidRevpLocalHostsCannotReplaceTheCurrentDocumentOrTheFile() {
        val layers = listOf(
            LayerInfo(0, "Ink", true, 255, node = LayerNode(depth = 1, maskEnabled = true)),
            LayerInfo(0, "Group", true, 255, node = LayerNode(LayerKind.Group)),
        )
        assertTrue(Core.replaceDocument(
            5, 3, layers, arrayOf(IntArray(15), IntArray(0)), 0, arrayOf(IntArray(15) { -1 }, null),
            listOf(first.copy(hostIndex = 0)), arrayOf(rectangle),
        ))
        val file = File(directory, "local.revp")
        DocumentFiles.save(file)
        val entries = file.entries()
        val initial = Core.info()
        fun reject(change: (JSONObject, JSONObject) -> Unit) {
            val meta = JSONObject(entries.getValue("meta.json").decodeToString())
            val item = meta.getJSONArray("storedSelections").getJSONObject(0)
            assertEquals(2, item.getInt("desktopHost"))
            change(meta, item)
            file.replaceEntries(entries + ("meta.json" to meta.toString().encodeToByteArray()))
            val bytes = file.readBytes()
            assertFailsWith<FileFailure> { DocumentFiles.open(file) }
            assertEquals(initial, Core.info())
            assertContentEquals(rectangle, Core.storedSelectionMask(first.id))
            assertFailsWith<FileFailure> { DocumentFiles.save(file) }
            assertContentEquals(bytes, file.readBytes())
        }
        // 0 = paper, 1 = group, 2 = host, 3 = child transparency mask.
        for (value in listOf(-1, 0, 3, 4, Int.MAX_VALUE, 2.1, "2", true, JSONObject.NULL)) {
            reject { _, item -> item.put("desktopHost", value) }
        }
        reject { meta, _ -> meta.put("appName", "ReveriePaint") }
        reject { _, item -> item.put("host", "data/layer0.png") }
    }

    @Test
    fun recoveryPreservesLocalMaskOwnershipAlongsideDocumentSelections() {
        assertTrue(Core.newDocument(5, 3, 0))
        assertTrue(Core.setSelection(1, 0, 3, 2))
        assertTrue(Core.saveSelection(first.id, first.name, Core.info().layers.single().id))
        assertTrue(Core.addLayer("Other"))
        assertTrue(Core.invertSelection())
        assertTrue(Core.saveSelection(second.id, second.name))
        RecoveryStore(directory).use { it.checkpoint() }
        assertTrue(Core.newDocument(1, 1))
        RecoveryStore(directory).use { store ->
            assertTrue(DocumentFiles.open(store.abandoned().single()))
            assertEquals(listOf(first.copy(hostIndex = 0), second), Core.storedSelections())
            assertFalse(Core.loadSelection(first.id, 0))
            assertTrue(Core.loadSelection(second.id, 0))
            assertTrue(Core.selectLayer(0))
            assertTrue(Core.loadSelection(first.id, 0))
            assertContentEquals(rectangle, Core.storedSelectionMask(first.id))
        }
    }

    @Test
    fun reorderedOraResolvesMaskByLayerSourceAndRejectsADanglingHost() {
        assertTrue(Core.newDocument(5, 3, 0))
        assertTrue(Core.setSelection(1, 0, 3, 2))
        assertTrue(Core.saveSelection(first.id, first.name, Core.info().layers.single().id))
        assertTrue(Core.addLayer("Other"))
        val file = File(directory, "reorder.ora")
        DocumentFiles.save(file)
        val entries = file.entries()
        val xml = entries.getValue("stack.xml").decodeToString()
        val rows = Regex("<layer [^>]+/>").findAll(xml).map { it.value }.toList()
        assertEquals(2, rows.size)
        val moved = xml.replace(rows.joinToString(""), rows.reversed().joinToString(""))
        assertTrue(moved != xml)
        file.replaceEntries(entries + ("stack.xml" to moved.encodeToByteArray()))
        assertFalse(DocumentFiles.open(file))
        assertEquals(listOf(first.copy(hostIndex = 1)), Core.storedSelections())
        assertTrue(Core.selectLayer(1))
        assertTrue(Core.loadSelection(first.id, 0))
        assertContentEquals(rectangle, Core.storedSelectionMask(first.id))
        val stable = Core.info()
        val dangling = moved.replace(rows[1], "")
        file.replaceEntries(entries + ("stack.xml" to dangling.encodeToByteArray()))
        assertFailsWith<FileFailure> { DocumentFiles.open(file) }
        assertEquals(stable, Core.info())
    }

    @Test
    fun editableProjectsKeepGraySamplesAndOrderBetweenFormats() {
        assertTrue(Core.newDocument(5, 3))
        saveSelections()
        for (ext in listOf("revp", "ora")) {
            val file = File(directory, "working.$ext")
            DocumentFiles.save(file)
            ZipFile(file).use { zip ->
                val png = zip.readEntry("selections/selection_000.png")
                assertEquals(8, png[24].toInt())
                assertEquals(0, png[25].toInt())
                assertEquals(255, ImageIO.read(png.inputStream()).raster.getSample(1, 0, 0))
                if (ext == "revp") {
                    val meta = JSONObject(zip.readEntry("meta.json").decodeToString())
                    val item = meta.getJSONArray("storedSelections").getJSONObject(1)
                    assertEquals(second.id, item.getString("id"))
                    assertEquals(second.name, item.getString("name"))
                    assertEquals("selections/selection_001.png", item.getString("file"))
                } else {
                    assertTrue("reverie:stored-selections" in zip.readEntry("stack.xml").decodeToString())
                }
            }
            assertTrue(Core.newDocument(1, 1))
            assertTrue(DocumentFiles.open(file))
            verifySelections()
            DocumentFiles.save(file)
        }
        val psd = File(directory, "working.psd")
        assertEquals(FileError.PSD_FEATURES, assertFailsWith<FileFailure> { DocumentFiles.export(psd) }.issue)
        assertFalse(psd.exists())
    }

    @Test
    fun recoveryPreservesBothLayerMaskAndStoredSelections() {
        val layer = LayerInfo(0, "Masked", true, 255, node = LayerNode(maskEnabled = true))
        val mask = IntArray(15) { 0xff808080.toInt() }
        assertTrue(Core.replaceDocument(5, 3, listOf(layer), arrayOf(IntArray(15) { -1 }), 0, arrayOf(mask)))
        saveSelections()
        RecoveryStore(directory).use { it.checkpoint() }
        assertTrue(Core.newDocument(1, 1))
        RecoveryStore(directory).use { store ->
            assertTrue(DocumentFiles.open(store.abandoned().single()))
            verifySelections()
            val actual = IntArray(mask.size)
            assertTrue(Core.readLayer(0, actual, mask = true))
            assertContentEquals(mask, actual)
        }
    }

    @Test
    fun androidProjectIsImportedAsCopyWithCompleteSelections() {
        val file = File(directory, "android.revp")
        assertTrue(Core.newDocument(5, 3))
        saveSelections()
        DocumentFiles.save(file)
        val entries = file.entries()
        val meta = JSONObject(entries.getValue("meta.json").decodeToString()).put("appName", "ReveriePaint")
        file.replaceEntries(entries + ("meta.json" to meta.toString().encodeToByteArray()))
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(file))
        verifySelections()
        val before = file.readBytes()
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(file) }.issue)
        assertContentEquals(before, file.readBytes())
    }

    @Test
    fun androidTransformStashesDoNotHideOrRenumberUserSelectionsInTheSource() {
        val source = File(directory, "transform.revp")
        assertTrue(Core.newDocument(5, 3))
        saveSelections()
        DocumentFiles.save(source)
        val entries = source.entries()
        val meta = JSONObject(entries.getValue("meta.json").decodeToString()).put("appName", "ReveriePaint")
        val list = meta.getJSONArray("storedSelections")
        val last = list.getJSONObject(1)
        fun temporary(index: Int, phase: String) = JSONObject()
            .put("file", selectionPath(index)).put("id", "stash-$index")
            .put("name", "__transient_transform_stash_${phase}__")
        list.put(1, temporary(1, "pre"))
        list.put(temporary(2, "post"))
        list.put(last.put("file", selectionPath(3)))
        val masks = entries + mapOf(
            selectionPath(1) to gray(127), selectionPath(2) to gray(42),
            selectionPath(3) to entries.getValue(selectionPath(1)),
        )
        fun replace() = source.replaceEntries(masks + ("meta.json" to meta.toString().encodeToByteArray()))
        replace()
        val before = source.readBytes()
        assertTrue(Core.newDocument(1, 1))
        assertFalse(DocumentFiles.open(source))
        verifySelections()
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(source) }.issue)
        assertContentEquals(before, source.readBytes())
        for (extension in listOf("revp", "ora")) {
            val copy = File(directory, "copy.$extension")
            DocumentFiles.save(copy)
            assertFalse(selectionPath(2) in copy.entries())
            assertTrue(DocumentFiles.open(copy))
            verifySelections()
        }

        // Invalid payloads, duplicate IDs and unknown reserved names still abort before installation.
        val prior = Core.info()
        source.replaceEntries(source.entries() + (selectionPath(2) to gray(0)))
        assertFailsWith<FileFailure> { DocumentFiles.open(source) }
        list.getJSONObject(1).put("id", second.id)
        replace()
        assertFailsWith<FileFailure> { DocumentFiles.open(source) }
        list.put(1, temporary(1, "other"))
        replace()
        assertFailsWith<FileFailure> { DocumentFiles.open(source) }
        list.put(1, temporary(1, "pre"))
        meta.put("appName", "ReveriePaint Desktop")
        replace()
        assertFailsWith<FileFailure> { DocumentFiles.open(source) }
        assertEquals(prior, Core.info())
    }

    @Test
    fun androidCoverageSurvivesOraRevpAndRecoveryWithoutThresholdOrGammaConversion() {
        val source = File(directory, "feathered.revp")
        assertTrue(Core.newDocument(16, 16))
        saveSelections()
        DocumentFiles.save(source)
        val entries = source.entries().toMutableMap()
        val meta = JSONObject(entries.getValue("meta.json").decodeToString()).put("appName", "ReveriePaint")
        entries["meta.json"] = meta.toString().encodeToByteArray()
        val masks = listOf(ByteArray(256) { it.toByte() }, ByteArray(256).apply { this[37] = 1 })
        masks.forEachIndexed { index, samples ->
            val image = BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY)
            image.raster.setDataElements(0, 0, 16, 16, samples)
            entries[selectionPath(index)] = image.png()
        }
        source.replaceEntries(entries)

        fun verify(file: File) {
            assertTrue(Core.newDocument(1, 1))
            assertEquals(file != source, DocumentFiles.open(file))
            assertEquals(listOf(first, second), Core.storedSelections())
            ZipFile(file).use { zip ->
                Core.storedSelections().forEachIndexed { index, item ->
                    val png = zip.readEntry(selectionPath(index))
                    val raster = ImageIO.read(png.inputStream()).raster
                    assertContentEquals(masks[index], raster.getDataElements(0, 0, 16, 16, null) as ByteArray)
                    assertContentEquals(masks[index], Core.storedSelectionMask(item.id))
                }
            }
        }

        verify(source)
        for (extension in listOf("ora", "revp")) {
            val output = File(directory, "feathered-copy.$extension")
            DocumentFiles.save(output)
            verify(output)
            DocumentFiles.save(output)
            verify(output)
        }
        RecoveryStore(directory).use { it.checkpoint() }
        RecoveryStore(directory).use { verify(it.abandoned().single()) }
    }

    @Test
    fun extraPngMetadataOnSoftSelectionStillRequiresSaveAs() {
        assertTrue(Core.newDocument(5, 3))
        saveSelections()
        val source = File(directory, "tagged.ora")
        DocumentFiles.save(source)
        val image = BufferedImage(5, 3, BufferedImage.TYPE_BYTE_GRAY)
        image.raster.setSample(2, 1, 0, 254)
        val tagged = ByteArrayOutputStream().apply { writePng(this, image, dpi = 144) }.toByteArray()
        source.replaceEntries(source.entries() + (selectionPath(1) to tagged))
        val before = source.readBytes()
        assertFalse(DocumentFiles.open(source))
        assertContentEquals(ByteArray(15).apply { this[7] = 254.toByte() }, Core.storedSelectionMask(second.id))
        assertEquals(FileError.SAVE_COPY, assertFailsWith<FileFailure> { DocumentFiles.save(source) }.issue)
        assertContentEquals(before, source.readBytes())
    }

    @Test
    fun invalidSecondSelectionCannotChangeCurrentImageOrOverwriteSource() {
        for (ext in listOf("revp", "ora")) {
            val file = File(directory, "damaged.$ext")
            assertTrue(Core.newDocument(5, 3))
            saveSelections()
            DocumentFiles.save(file)
            val entries = file.entries()
            val path = selectionPath(1)
            val mask = entries.getValue(path)
            assertTrue(Core.newDocument(7, 2))
            assertTrue(Core.setSelection(1, 0, 2, 1))
            assertTrue(Core.saveSelection("kept", "Prior"))
            val prior = Core.info()
            val kept = Core.storedSelectionMask("kept")
            val invalid = listOf(
                null, mask.copyOf(42), mask.clone().apply { this[lastIndex] = 0 },
                gray(0), gray(255, width = 4), gray(255, type = BufferedImage.TYPE_INT_ARGB),
                gray(1, type = BufferedImage.TYPE_BYTE_BINARY), gray(255, type = BufferedImage.TYPE_BYTE_INDEXED),
                gray(65535, type = BufferedImage.TYPE_USHORT_GRAY),
            )
            for (bytes in invalid) {
                file.replaceEntries(if (bytes == null) entries - path else entries + (path to bytes))
                val before = file.readBytes()
                assertFailsWith<FileFailure> { DocumentFiles.open(file) }
                assertEquals(prior, Core.info())
                assertEquals(listOf(RasterSelection("kept", "Prior")), Core.storedSelections())
                assertContentEquals(kept, Core.storedSelectionMask("kept"))
                assertFailsWith<FileFailure> { DocumentFiles.save(file) }
                assertContentEquals(before, file.readBytes())
            }
        }
    }

    /** Mirror Android's XML child order, including an interleaved mask and temporary transform history. */
    private fun androidSelectionNodes(): Map<String, ByteArray> {
        val meta = """
            {"appName":"ReveriePaint","version":1,"width":5,"height":3,"colorMode":"RGB","colorDepth":8,
             "selectedLayerIndex":5,"activeLayerIndex":5,"layerCount":7,"layers":[
              {"index":0,"name":"Paper","nodeType":0,"depth":0,"background":true,"visible":false},
              {"index":1,"name":"Group","nodeType":1,"depth":0,"isGroup":true},
              {"index":2,"name":"Ink","nodeType":0,"depth":1},
              {"index":3,"name":"Soft","nodeType":13,"depth":2},
              {"index":4,"name":"Edge","nodeType":10,"depth":2},
              {"index":5,"name":"Corner","nodeType":13,"depth":2,"visible":false},
              {"index":6,"name":"Top","nodeType":0,"depth":0}],
             "storedSelections":[
              {"id":"temp","name":"__transient_transform_stash_pre__","file":"selections/selection_000.png"},
              {"id":"history","name":"Global","file":"selections/selection_001.png"}]}
        """.trimIndent()
        val xml = """
            <layers>
              <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1" visible="0"/>
              <group name="Group">
                <paintlayer name="Ink" filename="layer_002.png">
                  <selectionmask name="Soft" filename="layer_003.png"/>
                  <transparencymask name="Edge" filename="layer_004.png"/>
                  <selectionmask name="Corner" filename="layer_005.png" visible="0"/>
                </paintlayer>
              </group>
              <paintlayer name="Top" filename="layer_006.png"/>
            </layers>
        """.trimIndent()
        val blank = BufferedImage(5, 3, BufferedImage.TYPE_INT_ARGB).png()
        val soft = BufferedImage(5, 3, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(1, 1, -1)
            setRGB(2, 1, 0x80ffffff.toInt())
            setRGB(3, 1, 0xff808080.toInt())
        }
        val corner = BufferedImage(5, 3, BufferedImage.TYPE_INT_ARGB).apply { setRGB(4, 2, -1) }
        return mapOf(
            "meta.json" to meta.encodeToByteArray(), "layers.xml" to xml.encodeToByteArray(),
            "layer_000.png" to blank, "layer_002.png" to blank, "layer_006.png" to blank,
            "layer_003.png" to soft.png(), "layer_004.png" to gray(127), "layer_005.png" to corner.png(),
            selectionPath(0) to gray(255), selectionPath(1) to gray(65),
        )
    }

    @Test fun androidNodesSurviveInterleavedHistoryAndGroupFoldingWithoutSelectingTransparency() {
        val source = directory.resolve("nodes.revp")
        source.replaceEntries(androidSelectionNodes())
        val bytes = source.readBytes()
        fun verify() {
            assertEquals(listOf("Paper", "Ink", "Group", "Top"), Core.info().layers.map { it.name })
            assertEquals(1, Core.info().active)
            assertNull(Core.info().selection)
            assertFalse(Core.info().layers[1].node.maskSelected)
            val expected = listOf(RasterSelection("history", "Global"), RasterSelection("layer_003.png", "Soft", 1),
                RasterSelection("layer_005.png", "Corner", 1))
            assertEquals(expected, Core.storedSelections())
            assertContentEquals(ByteArray(15).apply { this[0] = 65 }, Core.storedSelectionMask("history"))
            assertContentEquals(ByteArray(15).apply { this[6] = -1; this[7] = -128; this[8] = -128 },
                Core.storedSelectionMask(expected[1].id))
            assertContentEquals(ByteArray(15).apply { this[14] = -1 }, Core.storedSelectionMask(expected[2].id))
            val mask = IntArray(15)
            assertTrue(Core.readLayer(1, mask, mask = true))
            assertEquals(0xff7f7f7f.toInt(), mask[0])
            assertTrue(Core.loadSelection(expected[2].id, 0))
            assertEquals(1, Core.info().selection?.width)
        }
        assertFalse(DocumentFiles.open(source))
        verify()
        assertFailsWith<FileFailure> { DocumentFiles.save(source) }
        assertContentEquals(bytes, source.readBytes())
        for (extension in listOf("revp", "ora")) {
            val copy = directory.resolve("nodes-copy.$extension")
            DocumentFiles.save(copy)
            assertTrue(Core.newDocument(2, 2))
            assertTrue(DocumentFiles.open(copy))
            verify()
        }
    }

    @Test fun androidSelectionConstantsAndDamagedPayloadsAreCheckedBeforeReplacingAnything() {
        val file = directory.resolve("constant.revp")
        val entries = androidSelectionNodes()
        val path = "layer_005.png"
        fun pixel(value: Int) = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, value) }.png()
        for ((argb, expected) in listOf(0 to -1, 0xff636363.toInt() to 99)) {
            file.replaceEntries(entries + (path to pixel(argb)))
            assertFalse(DocumentFiles.open(file))
            assertContentEquals(ByteArray(15) { expected.toByte() }, Core.storedSelectionMask(path))
        }
        val prior = Core.info()
        val coverage = Core.storedSelectionMask(path)
        for (bad in listOf(null, pixel(0xff000000.toInt()), gray(0), gray(255, width = 4),
            gray(1, type = BufferedImage.TYPE_BYTE_BINARY), entries.getValue(path).copyOf(42))) {
            file.replaceEntries(if (bad == null) entries - path else entries + (path to bad))
            val bytes = file.readBytes()
            assertFailsWith<FileFailure> { DocumentFiles.open(file) }
            assertEquals(prior, Core.info())
            assertContentEquals(coverage, Core.storedSelectionMask(path))
            assertFailsWith<FileFailure> { DocumentFiles.save(file) }
            assertContentEquals(bytes, file.readBytes())
        }
    }

    private fun gray(value: Int, width: Int = 5, type: Int = BufferedImage.TYPE_BYTE_GRAY): ByteArray {
        val image = BufferedImage(width, 3, type)
        image.raster.setSample(0, 0, 0, value)
        return image.png()
    }

    private fun BufferedImage.png() = ByteArrayOutputStream().also { ImageIO.write(this, "png", it) }.toByteArray()

    private fun File.entries() = ZipFile(this).use { zip ->
        zip.entries().asSequence().associate { it.name to zip.readEntry(it.name) }
    }

    private fun File.replaceEntries(entries: Map<String, ByteArray>) {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
