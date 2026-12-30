// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.json.JSONObject

class StoredSelectionArchiveTest {
    private val limits = RasterLimits(128, 16384, 1, 6 * MAX_STORED_SELECTIONS, 1024)
    private val document = RasterDocument(
        3, 2, listOf(RasterLayer("Ink", true, 255)), 0,
        List(MAX_STORED_SELECTIONS) { RasterSelection("id-$it", " 选区 🌻 & <\"'> ") },
    )

    @Test
    fun localMasksRequireAnExistingNonPaperHostAndOraResolvesTheSourcePath() {
        val item = RasterSelection("local", "Edge", hostIndex = 0)
        val doc = document.copy(selections = listOf(item))
        limits.validate(doc)
        val meta = JSONObject().apply { putSelections(doc.selections) }
        val sources = listOf(LayerSource(RasterFormat.ORA.layerPath(0)))
        assertEquals(doc.selections, meta.readSelections(sources))
        assertEquals(1, meta.readSelections(listOf(LayerSource("other.png")) + sources).single().hostIndex)
        assertIssue(ProjectIssue.DAMAGED) { meta.readSelections(sources + sources) }
        assertIssue(ProjectIssue.FEATURES) { meta.readSelections() }
        for (invalid in listOf("", "0", 0, 1.5, false, JSONObject.NULL)) {
            meta.getJSONArray("storedSelections").getJSONObject(0).put("host", invalid)
            assertIssue(ProjectIssue.DAMAGED) { meta.readSelections(sources) }
        }
        for (index in listOf(-1, 1)) {
            assertIssue(ProjectIssue.DAMAGED) {
                limits.validate(doc.copy(selections = listOf(item.copy(hostIndex = index))))
            }
        }
        val host = doc.layers.single()
        assertIssue(ProjectIssue.DAMAGED) {
            limits.validate(doc.copy(layers = listOf(host.copy(isBackground = true))))
        }
        limits.validateSelections(doc.copy(layers = listOf(host.copy(node = LayerNode(kind = LayerKind.Group)))))
    }

    @Test
    fun revpKeepsPhysicalHostsAcrossPaperGroupsMasksAndLayersWithoutPngs() {
        val codec = ProjectArchiveCodec(limits.copy(maxLayers = 10), JdkProjectXml)
        val ink = document.layers.single()
        val paper = ink.copy(name = "Paper", isBackground = true, locked = true, alphaLocked = true)
        val masked = ink.copy(node = LayerNode(depth = 1, maskEnabled = true))
        val filter = ink.copy(node = LayerNode(LayerKind.Adjustment, depth = 1, argument = LayerAdjustment.Invert.encode()))
        val group = ink.copy(node = LayerNode(LayerKind.Group))
        val format = RasterFormat.REVP
        val file = Files.createTempFile("selection-host", ".revp").toFile()
        try {
            for (existing in listOf(false, true)) {
                val start = if (existing) 1 else 0
                val layers = listOfNotNull(paper.takeIf { existing }, masked, filter, group, ink)
                val selections = listOf(
                    RasterSelection("global", "Edge"), RasterSelection("child", "Edge", start),
                    RasterSelection("filter", "Edge", start + 1), RasterSelection("top", "Edge", start + 3),
                    RasterSelection("folder", "Edge", start + 2),
                )
                val doc = document.copy(layers = layers, active = start, selections = selections)
                ZipOutputStream(file.outputStream()).use { zip ->
                    codec.writeManifest(zip, format, doc, RasterMetadata(), existing)
                    for (name in listOf(0, 2, 3, 5).map(format::layerPath) + selections.indices.map(::selectionPath)) {
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(1)
                        zip.closeEntry()
                    }
                }
                codec.open(file).use { zip ->
                    val items = JSONObject(zip.readEntry("meta.json").decodeToString()).getJSONArray("storedSelections")
                    assertEquals(3, items.getJSONObject(0).length())
                    assertEquals(listOf(2, 4, 5, 1), (1..4).map { items.getJSONObject(it).getInt("desktopHost") })
                    val project = codec.readManifest(zip, format)
                    assertTrue(project.editable)
                    assertEquals(doc, project.document)
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun fullSelectionListUsesAndroidOrderAndDoesNotConsumeLayerSlots() {
        val codec = ProjectArchiveCodec(limits, JdkProjectXml)
        val file = Files.createTempFile("stored-selections", ".zip").toFile()
        try {
            for (format in RasterFormat.entries) {
                ZipOutputStream(file.outputStream()).use { zip ->
                    codec.writeManifest(zip, format, document, 12345)
                    // Only the host decodes the PNG content.
                    val names = document.selections.indices.map(::selectionPath) + format.layerPath(0)
                    val paper = if (format == RasterFormat.REVP) listOf(format.layerPath(1)) else emptyList()
                    for (name in names + paper) {
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(0)
                        zip.closeEntry()
                    }
                }
                codec.open(file).use { zip ->
                    val project = codec.readManifest(zip, format)
                    assertTrue(project.editable)
                    assertEquals(document, project.document)
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun androidStashesAreStillBoundedAndNeverWritableAsUserSelections() {
        val pre = RasterSelection("pre", "__transient_transform_stash_pre__")
        val post = RasterSelection("post", "__transient_transform_stash_post__")
        val user = document.selections.first()
        fun archive(vararg masks: RasterSelection) = RasterProject(
            document.copy(selections = masks.toList()), listOf(LayerSource("image.png")), editable = true,
        )
        val empty = archive(post).withoutTransformStashes(limits)
        assertEquals(emptyList(), empty.document.selections)
        assertEquals(listOf<Int?>(null), empty.selectionSources.map { it.slot })
        assertTrue(!empty.editable)
        val project = archive(pre, user, post)
        assertIssue(ProjectIssue.DAMAGED) { limits.validate(project) }
        assertIssue(ProjectIssue.LIMIT) { project.withoutTransformStashes(limits.copy(maxTotalPixels = 17)) }
        val imported = project.withoutTransformStashes(limits)
        assertEquals(listOf(user), imported.document.selections)
        assertEquals(listOf(null, 0, null), imported.selectionSources.map { it.slot })
        limits.validate(imported)
    }

    @Test
    fun identifiersAreUniqueAndUnicodeLabelsAreBounded() {
        for (invalid in listOf("", "  ", "ab\u0000", "a\t", "\u007f", "\ud800z", "\udc00", "\ufffe", "\uffff")) {
            for (item in listOf(RasterSelection(invalid, "name"), RasterSelection("id", invalid))) {
                assertFailsWith<ProjectFormatException> { limits.validate(document.copy(selections = listOf(item))) }
            }
        }
        val transient = RasterSelection("id", "__transient_transform_stash_post__7")
        assertFailsWith<ProjectFormatException> { limits.validate(document.copy(selections = listOf(transient))) }
        val unique = listOf(RasterSelection("A", "🌻".repeat(512)), RasterSelection("a", "🌻".repeat(512)))
        limits.validate(document.copy(selections = unique))
        assertFailsWith<ProjectFormatException> { limits.validate(document.copy(selections = unique + unique.first())) }
        val long = listOf(RasterSelection("id", "🌻".repeat(512) + "X"))
        assertIssue(ProjectIssue.LIMIT) { limits.validate(document.copy(selections = long)) }
        assertIssue(ProjectIssue.LIMIT) { limits.copy(maxTotalPixels = 383).validate(document) }
        assertIssue(ProjectIssue.LIMIT) {
            limits.validate(document.copy(selections = document.selections + RasterSelection("other", "name")))
        }
    }

    @Test
    fun selectionPayloadsCannotAliasLayersOrHideFutureFields() {
        val item = JSONObject().put("id", "uuid").put("name", "Name").put("file", "selections/selection_000.png")
        val meta = JSONObject().append("storedSelections", item)
        assertEquals(listOf(RasterSelection("uuid", "Name")), meta.readSelections())
        assertIssue(ProjectIssue.FEATURES) { item.put("future", true).let { meta.readSelections() } }
        item.remove("future")
        item.put("file", "selections/selection_000.tiles")
        assertIssue(ProjectIssue.FEATURES) { meta.readSelections() }
        for (path in listOf("layer_000.png", "../selection.png", "selections/selection_001.png")) {
            item.put("file", path)
            assertIssue(ProjectIssue.DAMAGED) { meta.readSelections() }
        }
        item.put("file", selectionPath(0)).put("id", 1)
        assertIssue(ProjectIssue.DAMAGED) { meta.readSelections() }
        val bytes = ByteArrayOutputStream()
        assertIssue(ProjectIssue.FEATURES) { writePsd(bytes, limits, document, { _, _ -> }, { }) }
        assertEquals(0, bytes.size())
    }

    private fun assertIssue(issue: ProjectIssue, block: () -> Unit) {
        assertEquals(issue, assertFailsWith<ProjectFormatException>(block = block).issue)
    }
}
