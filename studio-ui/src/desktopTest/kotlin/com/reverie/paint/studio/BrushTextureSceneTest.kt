// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import com.reverie.paint.studio.home.StudioTheme
import kotlinx.coroutines.Dispatchers
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class BrushTextureSceneTest {
    @Test fun replacingTransparentTexturesKeepsTheSameCheckerboardInBothThemes() {
        val state = StudioState().apply { appearance.followSystem = false }
        val library = state.presets
        library.patternThumbnail = { name ->
            ImageBitmap(46, 46).also {
                val paint = Paint().apply { color = if (name == "a.png") Color.Red else Color.Blue }
                Canvas(it).drawRect(14f, 14f, 30f, 30f, paint)
            }
        }
        var name by mutableStateOf("a.png")
        var origin = IntOffset.Zero
        var first = Color.Unspecified
        var second = Color.Unspecified
        val toggle = BrushValue(true) {}
        val number = BrushValue(1.0) {}
        val scene = ImageComposeScene(420, 600, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                first = RevoTheme.colors.panel
                second = RevoTheme.colors.panelHi
                Column {
                    PaintingBrushTexture(
                        toggle, null, number, number, null, toggle, null, number, number, name, true,
                        thumbnail = {
                            Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot().round() }) {
                                StudioPatternThumb(library, name)
                            }
                        },
                        onOpenPatternPicker = {}, slider = { _, _, _, _, _ -> },
                    )
                }
            }
        }
        var time = 0L
        fun draw() = scene.render(time.also { time += 16_000_000L })
        try {
            for (dark in listOf(true, false)) {
                state.dark = dark
                for (asset in listOf("a.png", "b.png")) {
                    name = asset
                    repeat(5) {
                        Snapshot.sendApplyNotifications()
                        draw().close()
                    }
                    val pixels = draw().use { it.toComposeImageBitmap().toPixelMap() }
                    fun at(x: Int, y: Int) = pixels[origin.x + x, origin.y + y].toArgb()
                    assertNotEquals(first.toArgb(), second.toArgb())
                    assertEquals(first.toArgb(), at(6, 30))
                    assertEquals(second.toArgb(), at(6, 18))
                    assertEquals(if (asset == "a.png") Color.Red.toArgb() else Color.Blue.toArgb(), at(25, 25))
                }
            }
        } finally {
            scene.close()
        }
    }
}
