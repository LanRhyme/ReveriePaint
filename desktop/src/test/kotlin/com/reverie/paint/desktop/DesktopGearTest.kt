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
        val flat = DocumentFiles.flatExportExtensions
        assertEquals(listOf("webp"), exportExtensions(flat, "webp"))
        assertEquals(listOf("tiff", "tif"), exportExtensions(flat, "tiff"))
        assertEquals(listOf("tiff", "tif"), exportExtensions(flat, "tif"))
        assertTrue(exportExtensions(flat, "psd").isEmpty())
        assertTrue(DocumentFiles.openExtensions.none { it == "webp" || it == "tiff" || it == "tif" })
        assertTrue(exportExtensions(formats, "unknown").isEmpty())
    }
}
