// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.file.Files
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject
import org.w3c.dom.Element

class OpenRasterSelectionHostTest {
    private val limits = RasterLimits(64, 4096, 8, 32768, 128)
    private val file = Files.createTempFile("selection-host", ".ora").toFile()
    private val format = RasterFormat.ORA
    private val ink = RasterLayer("Ink", true, 255, node = LayerNode(depth = 1))
    private val group = RasterLayer("Group", true, 255, node = LayerNode(LayerKind.Group))
    private val document = RasterDocument(
        2, 2, listOf(
            ink, group.copy(node = group.node.copy(passThrough = true, maskEnabled = true)), ink, group,
        ), 1, listOf(
            RasterSelection("global", "Edge"),
            RasterSelection("pass", "Edge", 1),
            RasterSelection("paint", "Edge", 0),
            RasterSelection("isolated", "Edge", 3),
            RasterSelection("second", "Edge", 1),
        ),
    )

    @BeforeTest fun write() {
        ZipOutputStream(file.outputStream()).use { zip ->
            ProjectArchiveCodec(limits, JdkProjectXml).writeManifest(zip, format, document)
            val layers = listOf(format.layerPath(0), format.layerPath(2), oraMaskPath(1))
            for (path in layers + document.selections.indices.map(::selectionPath)) {
                zip.metadata(path, byteArrayOf(1))
            }
        }
    }

    @AfterTest fun clean() { file.delete() }

    private fun read(edit: Element.(Element, Element) -> Unit = { _, _ -> }): RasterProject {
        val parser = object : ManifestXml by JdkProjectXml {
            override fun read(bytes: ByteArray, root: String): Element {
                val image = JdkProjectXml.read(bytes, root)
                val (top, bottom) = image.children("stack").single().children("stack", 2)
                image.edit(top, bottom)
                return image
            }
        }
        val codec = ProjectArchiveCodec(limits, parser)
        return codec.open(file).use { codec.readManifest(it, format) }
    }

    @Test fun sameNamedGroupsKeepMasksAndSelectionsWithoutInventingGroupPixels() {
        val restored = read { top, bottom ->
            assertEquals(selectionPath(3), top.getAttribute(ORA_SELECTION_HOST))
            assertEquals("${selectionPath(1)} ${selectionPath(4)}", bottom.getAttribute(ORA_SELECTION_HOST))
            val items = JSONObject(getAttribute(ORA_SELECTIONS)).getJSONArray(STORED_SELECTIONS)
            assertEquals(format.layerPath(0), items.getJSONObject(2).getString("host"))
            assertEquals(selectionPath(1), items.getJSONObject(4).getString("groupHost"))
        }
        assertTrue(restored.editable)
        assertEquals(document, restored.document)
        assertEquals(LayerSource("", maskPath = oraMaskPath(1)), restored.sources[1])
        assertEquals(LayerSource(""), restored.sources[3])
    }

    @Test fun movingTwoStacksRemapsBothKindsOfAttachment() {
        val moved = read { top, bottom -> top.parentNode.insertBefore(bottom, top) }
        assertFalse(moved.editable)
        assertEquals(3, moved.document.active)
        assertEquals(listOf(null, 3, 2, 1, 3), moved.document.selections.map { it.hostIndex })
        assertEquals(oraMaskPath(1), moved.sources[3].maskPath)
    }

    @Test fun missingDuplicatedAndMisplacedAnchorsCannotMakeSelectionsGlobalOrRedirectThem() {
        fun reject(change: Element.(Element, Element) -> Unit) {
            assertFailsWith<ProjectFormatException> { read(change) }
        }
        reject { _, bottom -> bottom.removeAttribute(ORA_SELECTION_HOST) }
        reject { top, bottom ->
            top.setAttributeNS(EXTENSION, ORA_SELECTION_HOST, bottom.getAttribute(ORA_SELECTION_HOST))
        }
        reject { _, bottom -> bottom.setAttributeNS(EXTENSION, ORA_SELECTION_HOST, selectionPath(1)) }
        reject { _, bottom ->
            bottom.children("layer").single().setAttributeNS(EXTENSION, ORA_SELECTION_HOST, selectionPath(2))
        }
        reject { _, _ -> removeAttribute(ORA_SELECTIONS) }
        for (wrong in listOf(null, 1, "", selectionPath(3), selectionPath(4), format.layerPath(0))) {
            reject { _, _ ->
                val json = JSONObject(getAttribute(ORA_SELECTIONS))
                json.getJSONArray(STORED_SELECTIONS).getJSONObject(4).put("groupHost", wrong)
                setAttributeNS(EXTENSION, ORA_SELECTIONS, json.toString())
            }
        }
    }
}
