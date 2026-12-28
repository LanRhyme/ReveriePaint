// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject

class LayerTextArchiveTest {
    private val limits = RasterLimits(64, 4096, 8, 32768, 1024)
    private val codec = ProjectArchiveCodec(limits, JdkProjectXml)
    private val title = TypographyConfig(
        id = "6ee1aabd-8ad6-409a-8846-22d9ad2171d1", text = "标记 <&> 🍎\n\"A\"",
        fontFamilyName = "user:示例", fontPath = "/data/fonts/示例.ttf", fontSize = 25.5f, isBold = true,
        posX = -2.75f, posY = 12f, boxWidth = 98.5f, boxHeight = 150f, rotationDeg = -15f, snapEnabled = false,
    )
    private val caption = TypographyConfig(
        id = "caption", text = "字幕", textColor = "#80112233", alignment = 2, isVertical = true, verticalRtl = false,
        isItalic = true, isUnderline = true, isAllCaps = true, letterSpacingSp = -1.5f, lineHeightMultiplier = 1.8f,
    )
    private val items = listOf(title, caption)
    private val text = RasterLayer("Same", true, 255, node = LayerNode(textItems = items))
    private val paint = RasterLayer("Same", true, 255)
    private val paper = RasterLayer("Background", true, 255, locked = true, alphaLocked = true, isBackground = true)

    private fun roundTrip(
        format: RasterFormat, document: RasterDocument, usePaper: Boolean = false,
        inspect: (java.util.zip.ZipFile) -> Unit = {},
    ): RasterProject {
        val file = Files.createTempFile("text-items", ".zip").toFile()
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                codec.writeManifest(zip, format, document, RasterMetadata(), useExistingPaper = usePaper)
                fun entry(path: String) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(0)
                    zip.closeEntry()
                }
                val offset = if (format == RasterFormat.REVP && !usePaper) 1 else 0
                if (offset != 0) entry(format.layerPath(0))
                document.layers.forEachIndexed { index, layer ->
                    if (!layer.node.group) entry(format.layerPath(index + offset))
                    if (layer.node.hasMask) entry(oraMaskPath(index))
                }
            }
            return codec.open(file).use { zip ->
                inspect(zip)
                codec.readManifest(zip, format)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun revpBindsSameNameLayersByPhysicalIndexWithEitherKindOfPaper() {
        for (usePaper in listOf(true, false)) {
            val otherText = paint.copy(node = LayerNode(textItems = listOf(caption.copy(id = "other"))))
            val layers = listOf(if (usePaper) paper else paint, text, paint, otherText)
            val document = RasterDocument(4, 3, layers, 2)
            val result = roundTrip(RasterFormat.REVP, document, usePaper) { zip ->
                val meta = JSONObject(zip.readEntry("meta.json").decodeToString())
                val entries = meta.getJSONArray(ACTIVE_TEXT_LAYERS)
                assertEquals(2, entries.length())
                val lower = entries.getJSONObject(0)
                assertEquals(if (usePaper) 1 else 2, lower.getInt("layerIndex"))
                assertEquals("Same", lower.getString("layerName"))
                assertEquals(items, parseTextLayerJson(lower)?.second)
            }
            assertTrue(result.editable)
            assertEquals(!usePaper, result.syntheticPaper)
            assertEquals(document, result.document)
        }
    }

    @Test
    fun textAloneDeclaresTheReverieNamespaceAtTheRoot() {
        val document = RasterDocument(4, 3, listOf(paint, text), 1)
        val result = roundTrip(RasterFormat.ORA, document) { zip ->
            val image = JdkProjectXml.read(zip.readEntry("stack.xml"), "image")
            assertEquals(EXTENSION, image.getAttribute("xmlns:reverie"))
        }
        assertTrue(result.editable)
        assertEquals(document, result.document)
    }

    @Test
    fun oraKeepsMaskGroupAndTextItemsTogetherInReversedStackOrder() {
        val nested = text.copy(node = text.node.copy(depth = 1, maskEnabled = false, maskName = "dots"))
        val group = paint.copy(node = LayerNode(kind = LayerKind.Group))
        val document = RasterDocument(4, 3, listOf(paint, nested, group, paint), 1)
        val result = roundTrip(RasterFormat.ORA, document) { zip ->
            val image = JdkProjectXml.read(zip.readEntry("stack.xml"), "image")
            val layer = image.getElementsByTagName("layer").item(1)
            val json = layer.attributes.getNamedItemNS(EXTENSION, "text-items").nodeValue
            assertEquals(items, decodeLayerText(json))
        }
        assertTrue(result.editable)
        assertEquals(document, result.document)
    }

    private fun restore(vararg records: String, layers: List<RasterLayer> = listOf(paper, paint)): List<RasterLayer> {
        val entries = JSONArray().apply { records.forEach { put(JSONObject(it)) } }
        return layers.toMutableList().also { JSONObject().put(ACTIVE_TEXT_LAYERS, entries).restoreLayerText(it) }
    }

    @Test
    fun legacyTextCanOmitIdentityAndIndexOnlyWhenDestinationIsUnambiguous() {
        val legacy = """{"layerId":42,"text":"Legacy","fontSize":50}"""
        val item = restore(legacy).last().node.textItems.single()
        assertTrue(item.id.isNotBlank())
        assertEquals("Legacy", item.text)
        assertEquals(50f, item.fontSize)
        val named = """{"layerId":123,"layerName":"Same","items":[{"text":"Named"}]}"""
        val layers = listOf(paper, paint.copy(name = "Other"), paint)
        assertEquals("Named", restore(named, layers = layers).last().node.textItems.single().text)
        for (record in listOf(legacy, named)) {
            assertFailsWith<ProjectFormatException> { restore(record, layers = listOf(paper, paint, paint)) }
        }
    }

    @Test
    fun refusesLostOrAmbiguouslyBoundRevpItems() {
        val record = """{"layerId":42,"layerIndex":1,"text":"Legacy"}"""
        val layers = listOf(paper, paint, paint)
        for (invalid in listOf(
            """{"layerId":0,"text":"T"}""",
            """{"layerId":1,"layerIndex":0,"text":"T"}""",
            """{"layerId":1,"layerIndex":1,"layerName":"Other","text":"T"}""",
            """{"layerId":1,"layerIndex":1,"items":[],"text":"T"}""",
            """{"layerId":1,"items":[null]}""",
            """{"layerId":1,"text":"T","futureFlag":true}""",
        )) assertFailsWith<ProjectFormatException> { restore(invalid) }
        for (duplicate in listOf(record.replace("42", "43"), record.replace(":1,", ":2,"))) {
            assertFailsWith<ProjectFormatException> { restore(record, duplicate, layers = layers) }
        }
    }

    @Test
    fun nativePayloadPreservesUtf16AndRejectsUnsupportedOrUnboundedItems() {
        assertEquals("", encodeLayerText(emptyList()))
        assertEquals(emptyList(), decodeLayerText(""))
        assertEquals(items, decodeLayerText(encodeLayerText(items)))
        for (raw in listOf(
            "[]", "[null]", "[{}", "[{}]", "[] trailing", """[{"text":"A","bold":true}]""",
            """[{"text":"A","fontSize":"12"}]""", """[{"text":"A","isBold":1}]""",
            """[{"text":"A","alignment":0.5}]""", """[{"text":"A","rotationDeg":1e100}]""",
            "[".repeat(100) + "]".repeat(100), " ".repeat(MAX_LAYER_TEXT_LENGTH + 1),
        )) assertFailsWith<IllegalArgumentException> { decodeLayerText(raw) }
        for (invalid in listOf(
            title.copy(text = " "), title.copy(text = "a".repeat(MAX_TEXT_ITEM_LENGTH + 1)),
            title.copy(text = "\ud800"), title.copy(posX = Float.NaN), title.copy(posY = Float.POSITIVE_INFINITY),
            title.copy(boxWidth = 0f), title.copy(boxHeight = -1f), title.copy(fontSize = 8192f),
            title.copy(lineHeightMultiplier = 0f), title.copy(rotationDeg = 361f), title.copy(alignment = 3),
        )) assertFailsWith<IllegalArgumentException> { encodeLayerText(listOf(invalid)) }
        val many = List(MAX_LAYER_TEXT_ITEMS + 1) { title.copy(id = "item-$it") }
        assertFailsWith<IllegalArgumentException> { encodeLayerText(many) }
        assertFailsWith<IllegalArgumentException> { encodeLayerText(listOf(title, title)) }
    }

    @Test
    fun onlyOrdinaryPaintCanOwnEditableTextAndItsIdentityIsUniqueAcrossLayers() {
        val document = RasterDocument(4, 3, listOf(text, paint), 1)
        assertTrue(text.node.rasterizable)
        assertFalse(text.node.independent)
        for (invalid in listOf(
            paint.copy(node = LayerNode(textItems = listOf(title.copy(id = "{${title.id.uppercase()}}")))),
            text.copy(node = text.node.copy(kind = LayerKind.Fill, textItems = listOf(title.copy(id = "fill")))),
            text.copy(isBackground = true, node = LayerNode(textItems = listOf(title.copy(id = "paper")))),
        )) {
            assertFailsWith<ProjectFormatException> { limits.validate(document.copy(layers = listOf(text, invalid))) }
        }
        val out = ByteArrayOutputStream()
        assertFailsWith<ProjectFormatException> { writePsd(out, limits, document, { _, _ -> }, {}) }
        assertEquals(0, out.size())
    }
}
