// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.studio.StudioPresets
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopFillPatternsTest {
    private val root = createTempDirectory("paint-patterns").toFile()
    private val input = root.resolve("海 🟦.png")

    @AfterTest fun clear() {
        root.deleteRecursively()
    }

    private fun library(choose: () -> File?) = DesktopPreferences(root).fillPatterns.library(StudioPresets()) {
        choose()
    }

    @Test fun preservesTransparencyAndKeepsALibraryCopyIndependentOfSourceAndScaling() = runBlocking {
        val bitmap = BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB)
        bitmap.setRGB(1, 1, 0x80ff0000.toInt())
        assertTrue(ImageIO.write(bitmap, "png", input))
        val lib = library { input }
        val original = assertNotNull(lib.importPattern!!.invoke())
        assertNotNull(lib.importPattern!!.invoke())
        val stored = lib.list().single()
        assertEquals(input.nameWithoutExtension, stored.name)
        assertTrue(input.delete())
        val restored = library { null }
        assertNull(restored.importPattern!!.invoke())
        val copy = restored.load(stored.id)
        assertEquals(0x80ff0000.toInt(), copy.toPixelMap()[1, 1].toArgb())
        assertEquals(0, copy.toPixelMap()[2, 1].toArgb())
        assertEquals(8, restored.scaled(copy, 200f, false).width)
        assertEquals(4, restored.load(stored.id).width)
        assertNotNull(restored.thumbnail(stored.id))
        assertTrue(restored.delete!!.invoke(stored.id))
        assertTrue(restored.list().isEmpty())
        assertEquals(4, original.width)
    }

    @Test fun invalidImagesAndForeignPathsNeverReachTheLibraryOrDeleteArbitraryFiles() = runBlocking {
        val lib = library { input }
        input.writeText("broken")
        assertFailsWith<IOException> { lib.importPattern!!.invoke() }
        assertFailsWith<IOException> { lib.load("../" + input.name) }
        assertFailsWith<IOException> { lib.delete!!.invoke("../" + input.name) }
        assertTrue(input.exists())
        assertTrue(lib.list().isEmpty())
    }
}
