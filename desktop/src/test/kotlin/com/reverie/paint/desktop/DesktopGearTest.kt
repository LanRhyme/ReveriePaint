// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.DocumentFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopGearTest {
    @Test fun canvasExportKeepsTheChosenFormatAndRejectsStaleLayeredChoices() {
        val formats = DocumentFiles.exportExtensions
        assertEquals(formats, exportExtensions(formats, null))
        assertEquals(listOf("png"), exportExtensions(formats, "png"))
        assertEquals(listOf("jpg", "jpeg"), exportExtensions(formats, "jpg"))
        assertEquals(listOf("psd"), exportExtensions(formats, "psd"))
        assertEquals(listOf("kra"), exportExtensions(formats, "kra"))
        val flat = DocumentFiles.flatExportExtensions
        assertEquals(listOf("webp"), exportExtensions(flat, "webp"))
        assertEquals(listOf("tiff", "tif"), exportExtensions(flat, "tiff"))
        assertEquals(listOf("tiff", "tif"), exportExtensions(flat, "tif"))
        assertTrue(exportExtensions(flat, "psd").isEmpty())
        assertTrue(exportExtensions(flat, "kra").isEmpty())
        assertTrue(DocumentFiles.openExtensions.containsAll(flat))
        assertTrue(DocumentFiles.imageExtensions.containsAll(flat))
        assertEquals(listOf("png", "jpg", "jpeg", "webp", "tiff", "tif"), flat)
        assertEquals(flat + listOf("bmp", "gif"), DocumentFiles.imageExtensions)
        assertTrue(exportExtensions(formats, "gif").isEmpty())
        assertTrue(exportExtensions(formats, "bmp").isEmpty())
        assertTrue(exportExtensions(formats, "unknown").isEmpty())
    }
}
