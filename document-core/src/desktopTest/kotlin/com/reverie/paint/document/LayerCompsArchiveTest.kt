// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.toJson
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject

class LayerCompsArchiveTest {
    private val codec = ProjectArchiveCodec(RasterLimits(64, 4096, 8, 32768, 128), JdkProjectXml)
    private val id = "{BA3CF341-B97B-43FB-AF31-EFE0E06C90A1}"
    private val second = "fa887908-00c1-4c5a-82dc-925a33da86f5"
    private val deleted = "42fa8320-4454-4cae-a6ee-359ca1c79791"
    private val document = RasterDocument(8, 5, listOf(
        RasterLayer("Same", true, 255, uuid = id), RasterLayer("Same", false, 211, uuid = second),
    ), 1)
    private val states = mapOf(
        id to CompLayer(false, CompStyle(0, "normal")),
        second to CompLayer(true, CompStyle(128, "multiply")),
        deleted to CompLayer(true, CompStyle(255, "screen")),
    )
    private val book = LayerComps(includeNew = true)
        .capture("Same", states, false)
        .capture("Light <&> ✍ \"A\"", states, true)

    private fun roundTrip(format: RasterFormat, comps: LayerComps, doc: RasterDocument = document): RasterProject {
        val file = Files.createTempFile("layer-comps", ".zip").toFile()
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                codec.writeManifest(zip, format, doc, RasterMetadata(layerComps = comps, createdTime = 12345))
                fun plane(path: String) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(0)
                    zip.closeEntry()
                }
                if (format == RasterFormat.REVP) {
                    repeat(doc.planeCount + 1) { plane(format.layerPath(it)) }
                } else {
                    doc.layers.forEachIndexed { index, layer ->
                        plane(format.layerPath(index))
                        if (layer.node.hasMask) plane(oraMaskPath(index))
                    }
                }
            }
            return codec.open(file).use { codec.readManifest(it, format) }
        } finally {
            file.delete()
        }
    }

    @Test fun bothFormatsRetainLayerIdsDeletedEntriesAndSnapshotStyles() {
        for (format in RasterFormat.entries) {
            val loaded = roundTrip(format, book)
            assertEquals(document, loaded.document)
            assertTrue(loaded.editable)
            assertEquals(book, loaded.metadata.layerComps)
            val flipped = document.copy(layers = document.layers.reversed())
            assertEquals(book, roundTrip(format, loaded.metadata.layerComps, flipped).metadata.layerComps)
        }
    }

    @Test fun maskIdentityAndIndependentStyleSurviveBothFormatsAndLegacyMasksStayAnonymous() {
        val mask = "{A12C7B3F-2221-43B1-AAA1-009940995510}"
        val legacy = document.layers[0].copy(node = LayerNode(maskEnabled = false))
        val named = document.layers[1].copy(node = LayerNode(
            maskEnabled = true, maskOpacity = 178, maskLocked = true, maskSelected = true, maskUuid = mask,
        ))
        val doc = document.copy(layers = listOf(legacy, named))
        val comp = book.capture("Masks", states + (mask to CompLayer(false, CompStyle(77, "normal"))), true)
        for (format in RasterFormat.entries) {
            val loaded = roundTrip(format, comp, doc)
            assertTrue(loaded.editable)
            assertEquals(doc, loaded.document)
            assertEquals(comp, loaded.metadata.layerComps)
        }
    }

    @Test fun rejectAmbiguousMaskKeysOrUnsupportedCapturedBlendButKeepDeletedEntries() {
        val mask = "a12c7b3f-2221-43b1-aaa1-009940995510"
        val alias = "{${mask.uppercase()}}"
        val node = LayerNode(maskEnabled = true, maskUuid = mask)
        val ink = document.layers.first().copy(node = node)
        val doc = document.copy(layers = listOf(ink, document.layers.last()))
        val collisions = listOf(
            id, id.lowercase().removeSurrounding("{", "}"), second, PAPER_UUID, "", "Ink",
            "00000000-0000-0000-0000-000000000000",
        ).map { invalid ->
            doc.copy(layers = listOf(ink.copy(node = node.copy(maskUuid = invalid)), doc.layers.last()))
        } + listOf(
            doc.copy(layers = listOf(ink, doc.layers.last().copy(node = node.copy(maskUuid = alias)))),
            doc.copy(layers = listOf(ink.copy(node = node.copy(maskEnabled = null)), doc.layers.last())),
            doc.copy(selections = listOf(RasterSelection(alias, "local", 0))),
        )
        for (format in RasterFormat.entries) {
            for (invalid in collisions) {
                assertFailsWith<ProjectFormatException> { roundTrip(format, LayerComps(), invalid) }
            }
            for ((key, blend) in listOf(mask to "multiply", alias to "normal")) {
                val invalid = book.capture("View", mapOf(key to CompLayer(true, CompStyle(255, blend))), true)
                assertFailsWith<ProjectFormatException> { roundTrip(format, invalid, doc) }
                // The same key on a deleted ordinary layer must remain untouched.
                assertEquals(invalid, roundTrip(format, invalid, document).metadata.layerComps)
            }
        }
    }

    @Test fun includeNewSurvivesWithoutSnapshotsOrAnyOtherLayerExtensions() {
        val empty = LayerComps(includeNew = true)
        val plain = document.copy(layers = document.layers.map { it.copy(uuid = null) })
        for (format in RasterFormat.entries) {
            assertEquals(empty, roundTrip(format, empty, plain).metadata.layerComps)
        }
    }

    @Test fun archiveReaderRefusesLossyRecoveryOfMalformedOrPartiallyUnderstoodBooks() {
        fun rejects(edit: (JSONObject) -> Unit) {
            val raw = book.toJson()
            edit(raw)
            assertFailsWith<ProjectFormatException> { JSONObject().put(REVP_COMPS, raw).readLayerComps() }
        }
        rejects { it.put("include_new", "true") }
        rejects { it.put("unknown", true) }
        rejects { it.getJSONArray("items").getJSONObject(0).put("id", book.items[1].id) }
        rejects { it.getJSONArray("items").getJSONObject(0).put("future", 3) }
        rejects { it.getJSONArray("items").getJSONObject(1).getJSONObject("layers").put(id, true) }
        rejects { it.getJSONArray("items").getJSONObject(1).getJSONObject("layers").put(id, JSONArray("[true,256,\"normal\"]")) }
    }

    @Test fun archiveWriterRejectsAliasesReservedIdsAndUnsupportedStates() {
        val show = CompLayer(true)
        for (entries in listOf(
            mapOf(id to show, id.lowercase() to show),
            mapOf(PAPER_UUID to show),
            mapOf("Same" to show),
            mapOf(id to show, second to states.getValue(second)),
            mapOf(id to CompLayer(true, CompStyle(99, "future-mode"))),
            mapOf(id to CompLayer(true, CompStyle(-1, "normal"))),
        )) {
            val invalid = LayerComps(listOf(LayerComp("Invalid", entries)))
            for (format in RasterFormat.entries) {
                assertFailsWith<ProjectFormatException> { roundTrip(format, invalid) }
            }
        }
    }
}
