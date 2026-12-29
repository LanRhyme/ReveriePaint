// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.RasterFormat.ORA
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PatternLayerArchiveTest {
    private val limits = RasterLimits(128, 16384, 20, 327680, 128)
    private val codec = ProjectArchiveCodec(limits, JdkProjectXml)
    private val file = Files.createTempFile("pattern-layer", ".ora").toFile()

    @AfterTest
    fun close() {
        file.delete()
    }

    private fun pattern(width: Int, height: Int) =
        RasterLayer("纸纹", true, 210, node = LayerNode(LayerKind.Pattern, argument = (width shl 16) or height))

    private fun ZipOutputStream.entry(name: String, data: String = "pixels") {
        putNextEntry(ZipEntry(name))
        write(data.encodeToByteArray())
        closeEntry()
    }

    // The host decodes PNG bytes and checks the projection against the tile.
    private fun roundTrip(document: RasterDocument): RasterProject {
        ZipOutputStream(file.outputStream()).use { zip ->
            codec.writeManifest(zip, ORA, document)
            document.layers.forEachIndexed { index, layer ->
                if (!layer.node.group) zip.entry(ORA.layerPath(index))
                if (layer.node.kind == LayerKind.Pattern) zip.entry(oraPatternPath(index))
            }
            document.selections.indices.forEach { zip.entry(selectionPath(it)) }
        }
        return codec.open(file).use { codec.readManifest(it, ORA) }
    }

    @Test
    fun nestedPatternKeepsItsOriginalTileAndFullProjectionBesideSolidFill() {
        val solid = RasterLayer("Solid", true, 255, node = LayerNode(LayerKind.Fill, argument = -1))
        val tile = pattern(2048, 7)
        val child = tile.copy(node = tile.node.copy(depth = 1))
        val group = RasterLayer("Group", true, 255, node = LayerNode(LayerKind.Group))
        val document = RasterDocument(3, 2, listOf(solid, child, group), 1)
        val project = roundTrip(document)
        assertTrue(project.editable)
        assertEquals(document, project.document)
        assertEquals("data/layer1.png", project.sources[1].path)
        assertEquals("data/pattern1.png", oraPatternPath(1))
        val node = project.document.layers[1].node
        assertEquals(5, node.kind.code)
        assertEquals(2048, node.patternWidth)
        assertEquals(7, node.patternHeight)
        assertTrue(node.fill && node.rasterizable && solid.node.fill)
        assertFalse(node.revpCompatible) // Nested under a group.
        assertTrue(tile.node.revpCompatible)
    }

    @Test
    fun tileEntriesDoNotConsumeLayerOrSelectionSlots() {
        val document = RasterDocument(
            3, 2, List(limits.maxLayers) { pattern(1, 1) }, 0,
            List(MAX_STORED_SELECTIONS) { RasterSelection("id-$it", "Selection $it") },
        )
        assertEquals(document, roundTrip(document).document)
    }

    @Test
    fun validatesTileDimensionsAndCombinedBudgetIndependentlyOfProjectionSize() {
        val full = List(4) { pattern(2048, 2048) }
        val document = RasterDocument(1, 1, full, 0)
        assertEquals(document, roundTrip(document).document)
        for (layers in listOf(full + pattern(1, 1), listOf(pattern(2049, 1)), listOf(pattern(1, 2049)))) {
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
                limits.validate(document.copy(layers = layers))
            }.issue)
        }
        for (layer in listOf(pattern(0, 1), pattern(1, 0))) {
            assertFailsWith<ProjectFormatException> { limits.validate(document.copy(layers = listOf(layer))) }
        }
        ZipOutputStream(file.outputStream()).use { zip ->
            assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
                codec.writeManifest(zip, RasterFormat.REVP, document)
            }.issue)
        }
    }

    @Test
    fun rejectsMissingOrAliasedPayloadsAndContradictoryDeclarations() {
        val projection = ORA.layerPath(0)
        val tile = oraPatternPath(0)
        val dimensions = "reverie:pattern-width='2' reverie:pattern-height='3'"
        val source = "reverie:pattern-src='$tile'"
        val attrs = "$source $dimensions"
        fun reject(attributes: String, paths: List<String> = listOf(projection, tile), src: String = projection) {
            val xml = """<image version="0.0.3" w="1" h="1" xmlns:reverie="$EXTENSION">
                <stack><layer src="$src" $attributes/></stack></image>"""
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.entry("mimetype", ORA.mime)
                zip.entry("stack.xml", xml)
                paths.forEach { zip.entry(it) }
            }
            assertFailsWith<ProjectFormatException>(attributes) {
                codec.open(file).use { codec.readManifest(it, ORA) }
            }
        }
        reject(attrs, listOf(projection))
        reject(attrs, listOf(tile))
        reject(attrs, listOf(tile), src = tile)
        reject("")
        reject(source)
        reject(dimensions, listOf(projection))
        reject(attrs.replace(tile, projection))
        reject(attrs.replace(tile, oraPatternPath(1)))
        reject(attrs.replace("height='3'", "height='65539'"))
        reject(attrs.replace("width='2'", "width='0'"))
        reject("$attrs reverie:fill-argb='ffffffff'")
        reject("$attrs reverie:clone-of='$projection'")
    }
}
