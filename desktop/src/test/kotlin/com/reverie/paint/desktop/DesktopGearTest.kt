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
        assertTrue(exportExtensions(DocumentFiles.imageExtensions, "psd").isEmpty())
        assertTrue(exportExtensions(formats, "unknown").isEmpty())
    }
}
