// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.create.PaperCanvasPreview
import top.reverienook.revo.ui.*
import kotlin.test.*

class HomeCornerSceneTest {
    @Test fun galleryArtworkAndFolderRimsFollowTheSameScaledContinuousCorner() {
        var radius by mutableStateOf(18.dp)
        var artwork: Shape? = null
        var folder: Shape? = null
        val empty = FolderPreview(null)
        Panel(320, 160) {
            RevoTheme(RevoStyle(radius = radius, motion = RevoMotion.Off)) {
                Row {
                    GalleryArtworkFrame(
                        null, 1f, 0.dp, Color.Transparent, colors = homePalette(),
                        modifier = Modifier.size(160.dp), rim = { shape, _ -> artwork = shape; Modifier },
                    )
                    GalleryFolderFrame(
                        empty, empty, empty, 0f, 0.dp, false, false, false, homePalette(),
                        modifier = Modifier.size(160.dp), rim = { shape, _ -> folder = shape; Modifier },
                    )
                }
            }
        }.use { panel ->
            for (scale in listOf(1f, 0f, .5f, 1.5f)) {
                radius = 18.dp * scale
                panel.settleDialog()
                val expected = RevoSmoothCornerShape(12.dp * scale)
                assertEquals(expected, artwork, "Artwork at $scale")
                assertEquals(expected, folder, "Folder at $scale")
            }
        }
    }

    @Test fun homeCardAndPaperPreviewMatchAndroidPanelAndCardCorners() {
        for (scale in listOf(.5f, 1.5f)) {
            var reference by mutableStateOf(false)
            Panel(360, 320) {
                RevoTheme(RevoStyle(radius = 18.dp * scale, motion = RevoMotion.Off)) {
                    val palette = homePalette()
                    Column(Modifier.fillMaxSize().background(Color.Magenta)) {
                        val card = Modifier.fillMaxWidth().height(120.dp)
                        if (reference) {
                            HomeCardSurface(palette, null, RevoSmoothCornerShape(20.dp * scale), card) {}
                        } else {
                            HomeCardSurface(palette, null, modifier = card) {}
                        }
                        Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
                            if (reference) {
                                Box(Modifier.background(RevoTheme.colors.panel, RevoSmoothCornerShape(18.dp * scale)))
                            } else {
                                PaperCanvasPreview(800, 600, 20, {}, false, "4:3")
                            }
                        }
                    }
                }
            }.use { panel ->
                val actual = panel.pixels()
                reference = true
                panel.settleDialog()
                val expected = panel.pixels()
                // Restrict the comparison to the padding outside paper and text.
                for (top in listOf(0, 120)) for (dy in 0 until 16) for (x in 0 until 16) {
                    val y = top + dy
                    assertEquals(expected[x, y], actual[x, y], "Corner $x,$y at $scale")
                }
            }
        }
    }
}
