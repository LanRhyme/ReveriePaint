// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.StudioDocument
import com.reverie.paint.studio.StudioLayer
import com.reverie.paint.studio.StudioState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopGearTest {
    @Test fun onlyTheExplicitInfiniteExportOffersAnExchangeRevp() {
        val state = StudioState()
        val ink = StudioLayer(1, "Ink", true, false, 255)
        state.document = StudioDocument(64, 48, listOf(ink), 0, false, false, false)
        assertTrue("revp" !in state.pickerExtensions(Command.Export))
        assertTrue("revp" in state.pickerExtensions(Command.SaveAs))
        assertEquals(listOf("revp"), state.pickerExtensions(Command.Export, "revp"))
        state.document = state.document.copy(layers = listOf(ink.copy(isReference = true)))
        assertTrue(state.pickerExtensions(Command.Export, "revp").isEmpty())
        assertTrue("revp" in state.pickerExtensions(Command.SaveAs))
    }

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
