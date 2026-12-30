// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.LayerComps
import java.nio.file.Files
import kotlin.test.*

class LayerCompMaskMigrationTest {
    @Test fun legacyHostOnlyCompsKeepTheMaskOnFirstApplyAndAfterResave() {
        val directory = Files.createTempDirectory("host-only").toFile()
        val host = "7ee54ea0-956a-42e5-9cf2-42a80613c782"
        val states = mapOf(host to CompLayer(true, CompStyle(255, "normal")))
        val book = LayerComps().capture("Full", states, true).capture("Visible", states, false)
        val mask = LayerNode(maskEnabled = true, maskDefaultBlack = true, maskOpacity = 68)
        val ink = LayerInfo(0, "Ink", true, 255, node = mask, uuid = host)
        try {
            for (format in listOf("revp", "ora")) {
                val file = directory.resolve("old.$format")
                assertTrue(Core.replaceDocument(
                    2, 2, listOf(ink), arrayOf(IntArray(4) { -1 }), 0, arrayOf(IntArray(4) { 0xff000000.toInt() }),
                ))
                DocumentFiles.saveProject(file, null, RasterMetadata(layerComps = book))
                val restored = DocumentFiles.load(file).metadata
                val id = assertNotNull(Core.info().layers.single().node.maskUuid)
                val (full, visibility) = restored.layerComps.items
                assertEquals(CompLayer(true, CompStyle(68, "normal")), full.layers[id])
                assertEquals(CompLayer(true), visibility.layers[id])
                assertTrue(Core.applyLayerComp(full))
                assertFalse(Core.info().canUndo)
                val image = IntArray(4)
                assertTrue(Core.renderLayerComp(visibility, image))
                assertContentEquals(IntArray(4), image)
                DocumentFiles.saveProject(file, FileVersion.observe(file), restored)
                assertEquals(restored.layerComps, DocumentFiles.load(file).metadata.layerComps)
                assertEquals(id, Core.info().layers.single().node.maskUuid)
            }
        } finally {
            Core.closeDocument()
            directory.deleteRecursively()
        }
    }
}
