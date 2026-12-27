// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class DesktopPatternsTest {
    @Test fun previewsOnlyDecodeBundledKritaPatternsAndStayWithinThumbnailBounds() {
        val available = Core.hasKritaBrushes()
        val patterns = DesktopNativeLibrary.patterns
        assertEquals(available, patterns.isNotEmpty())
        if (available) {
            assertTrue(patterns.any { it.endsWith(".pat") })
            assertTrue(patterns.any { it.endsWith(".png") })
        }
        runBlocking {
            assertNull(desktopPatternThumbnail("../brushes/ink.png"))
            for (filename in patterns) {
                val image = assertNotNull(desktopPatternThumbnail(filename), filename)
                assertTrue(image.width in 1..192 && image.height in 1..192, filename)
            }
        }
    }
}
