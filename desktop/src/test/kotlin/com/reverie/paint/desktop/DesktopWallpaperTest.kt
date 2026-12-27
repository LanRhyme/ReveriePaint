// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.home.StudioAppearance
import com.reverie.paint.studio.home.WallpaperDisplay
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.util.Properties
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopWallpaperTest {
    @Test fun importingMakesABoundedCopyAndFailedReplacementDoesNotDiscardIt() {
        val root = Files.createTempDirectory("wallpaper").toFile()
        try {
            val config = root.resolve("prefs")
            val store = DesktopWallpaper(config)
            val image = root.resolve("test.jpg")
            ImageIO.write(BufferedImage(4096, 80, BufferedImage.TYPE_INT_RGB), "jpeg", image)
            val original = store.install(image)
            assertEquals(2560, original.width)
            image.writeText("not an image")
            assertFails { store.install(image) }
            val restored = DesktopWallpaper(config)
            runBlocking { restored.load() }
            assertEquals(2560, restored.image?.width)
            restored.clear()
            val cleared = DesktopWallpaper(config)
            runBlocking { cleared.load() }
            assertNull(cleared.image)
            assertEquals("not an image", image.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun displaySettingsRoundTripAndMalformedValuesFallBackToDefaults() {
        val options = StudioAppearance()
        val values = Properties()
        options.wallpaper = WallpaperDisplay(.63f, 7f, "FIT", .4f)
        values.storeAppearance(options)
        val restored = StudioAppearance()
        values.restoreAppearance(restored)
        assertEquals(options.wallpaper, restored.wallpaper)
        values.setProperty("home_custom_bg_scale", "bad")
        values.setProperty("home_custom_bg_blur", "Infinity")
        values.setProperty("home_custom_bg_opacity", "NaN")
        values.setProperty("home_custom_bg_mask", "1.0")
        values.restoreAppearance(restored)
        assertEquals(WallpaperDisplay(), restored.wallpaper)
    }
}
