// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.abs
import kotlin.test.*

class GalleryHeaderGlassSceneTest {
    @Test fun scrollThresholdIsPhysicalAndFollowsTheActiveGrid() {
        var grid by mutableStateOf(LazyGridState(0, 16))
        var scrolled = false
        val scene = ImageComposeScene(240, 180, Density(2f)) {
            val active by rememberGalleryScrolled(grid)
            SideEffect { scrolled = active }
        }
        try {
            scene.render(0L).close()
            assertFalse(scrolled)
            val positions = listOf(LazyGridState(0, 17), LazyGridState(1, 0), LazyGridState(0, 0))
            positions.forEachIndexed { i, state ->
                grid = state
                Snapshot.sendApplyNotifications()
                scene.render((i + 1) * 16_000_000L).close()
                assertEquals(i < 2, scrolled)
            }
        } finally {
            scene.close()
        }
    }

    @Test fun headerSamplesWallpaperAndMovingTilesOnlyWhenBlurIsEnabled() {
        var blur by mutableStateOf(false)
        var showGrid by mutableStateOf(false)
        val scene = ImageComposeScene(360, 180, Density(1f)) {
            RevoTheme(RevoStyle(blurEnabled = blur, motion = RevoMotion.Off)) {
                val glass = rememberGalleryHeaderGlass()
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().then(glass.wallpaperSource)) {
                        drawRect(Color.Black)
                        drawRect(Color.White, Offset(240f, 0f), Size(120f, size.height))
                        for (x in 108 until 240 step 8) {
                            drawRect(Color.White, Offset(x.toFloat(), 0f), Size(4f, size.height))
                        }
                    }
                    Canvas(Modifier.fillMaxSize().then(glass.gridSource)) {
                        if (showGrid) drawRect(Color.White, size = Size(120f, size.height))
                    }
                    Spacer(Modifier.size(300.dp, 70.dp).then(glass.capsule(homePalette())))
                }
            }
        }
        var time = 0L
        fun sample(): List<Float> {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                scene.render(time).close()
            }
            time += 16_000_000L
            return scene.render(time).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                assertEquals(Color.White, pixels[150, 12])
                assertEquals(Color.Black, pixels[154, 12])
                (0 until 360).map { x -> pixels[x, 90].red }
            }
        }
        fun stripes(row: List<Float>) = (148 until 205 step 8).map { abs(row[it] - row[it + 4]) }.average()
        try {
            val plain = sample()
            assertEquals(.06, stripes(plain), .02)
            blur = true
            val wallpaper = sample()
            assertTrue(stripes(wallpaper) < .04, "fine stripes still visible")
            assertTrue(wallpaper[290] - wallpaper[70] > .24f, "wallpaper missing behind glass")
            showGrid = true
            val covered = sample()
            assertTrue(covered[70] - wallpaper[70] > .24f, "grid missing above wallpaper")
            assertEquals(wallpaper[290], covered[290], .03f)
            showGrid = false
            blur = false
            assertEquals(plain, sample())
        } finally {
            scene.close()
        }
    }
}
