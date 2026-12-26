// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.document.RevpManifest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RevpManifestTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `legacy selection precedence and missing fields match project list and reopen defaults`() {
        val header = RevpManifest(JSONObject())
        assertEquals(1080, header.width)
        assertEquals(1920, header.height)
        assertEquals(300, header.dpi)
        assertEquals(1, header.layerCount)
        assertEquals("RGB 8-bit", header.colorMode)
        assertEquals(0L, header.createdTime)
        assertFalse(header.isAnimation)
        assertEquals(-1, header.selectedLayerIndex())
        val old = JSONObject().put("currentLayerIndex", 3)
        assertEquals(3, RevpManifest(old).selectedLayerIndex())
        old.put("activeLayerIndex", 2)
        assertEquals(2, RevpManifest(old).selectedLayerIndex())
        old.put("selectedLayerIndex", 0)
        assertEquals(0, RevpManifest(old).selectedLayerIndex())
        old.put("selectedLayerIndex", "invalid")
        assertEquals(2, RevpManifest(old).selectedLayerIndex())
    }

    @Test
    fun `Android library fields coexist with rich native and UI metadata`() {
        val file = temporary.newFile("recording.revp")
        val json = """
            {
                "version":2,"infiniteCanvas":true,"canvasWidth":12345,"canvasHeight":6789,
                "width":50,"height":60,"dpi":144,"createdTime":"2025-08-15T09:30:45Z",
                "strokeCount":42,"elapsedSeconds":321,"colorMode":"RGB","masterFilePath":"original.revp",
                "layers":[{},{"animated":true}],"selectedLayerIndex":1,
                "active3DLayers":[{"layerId":4}],"collapsedGroups":["group"],"activeTextLayers":[{}],
                "isCollab":true,"collabRoomCode":"ABC"
            }
        """.trimIndent()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("meta.json"))
            zip.write(json.toByteArray())
            zip.closeEntry()
        }
        val header = ZipFile(file).use { RevpManifest.read(it)!! }
        assertTrue(header.infiniteCanvas)
        assertEquals(12345, header.width)
        assertEquals(6789, header.height)
        assertEquals(144, header.dpi)
        assertTrue(header.createdTime > 0L)
        assertEquals(42, header.strokeCount)
        assertEquals(321L, header.elapsedSeconds)
        assertEquals(2, header.layerCount)
        assertEquals(1, header.selectedLayerIndex())
        assertEquals("original.revp", header.masterFilePath)
        assertTrue(header.isAnimation)
        assertTrue(header.isCollab)
        assertEquals("ABC", header.collabRoomCode)
        assertEquals(4, header.json.getJSONArray("active3DLayers").getJSONObject(0).getInt("layerId"))
        assertEquals("group", header.json.getJSONArray("collapsedGroups").getString(0))
        assertEquals(1, header.json.getJSONArray("activeTextLayers").length())
    }

    @Test
    fun `a KRA without meta json remains eligible for native loading and thumbnail lookup`() {
        val file = temporary.newFile("library.kra")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("preview.png"))
            zip.write(1)
            zip.closeEntry()
        }
        ZipFile(file).use { zip ->
            assertNull(RevpManifest.read(zip))
            assertEquals("preview.png", zip.getEntry("preview.png").name)
        }
    }
}
