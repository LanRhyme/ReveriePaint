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
        assertEquals(listOf<Int?>(null), empty.selectionSlots)
        assertTrue(!empty.editable)
        val project = archive(pre, user, post)
        assertIssue(ProjectIssue.DAMAGED) { limits.validate(project) }
        assertIssue(ProjectIssue.LIMIT) { project.withoutTransformStashes(limits.copy(maxTotalPixels = 17)) }
        val imported = project.withoutTransformStashes(limits)
        assertEquals(listOf(user), imported.document.selections)
        assertEquals(listOf(null, 0, null), imported.selectionSlots)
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
