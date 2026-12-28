// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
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
import dev.chrisbanes.haze.hazeSource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StudioToolGlassSceneTest {
    @Test fun toolPanelBlursOnlyItsBackdropAndRestoresTheTintWhenDisabled() {
        var enabled by mutableStateOf(false)
        var opacity by mutableFloatStateOf(.35f)
        val scene = ImageComposeScene(320, 200, Density(1f)) {
            RevoTheme(RevoStyle(blurEnabled = enabled, motion = RevoMotion.Off)) {
                val source = rememberToolPanelGlass()
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().then(if (source == null) Modifier else Modifier.hazeSource(source))) {
                        // Solid black and white at opposite ends, four-pixel stripes through the middle.
                        drawRect(Color.Black)
                        drawRect(Color.White, Offset(224f, 0f), Size(96f, size.height))
                        for (x in 100 until 224 step 8) {
                            drawRect(Color.White, Offset(x.toFloat(), 0f), Size(4f, size.height))
                        }
                    }
                    PaintingToolFloatPanel(opacity = opacity, background = toolPanelGlass(source, opacity)) {
                        Spacer(Modifier.size(240.dp, 72.dp))
                    }
                }
            }
        }
        var time = 0L
        fun sample(): List<Float> {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
            time += 16_000_000
            return scene.render(time).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                // The same stripes above the capsule must remain completely sharp.
                assertEquals(Color.Black, pixels[130, 16])
                assertEquals(Color.White, pixels[134, 16])
                (0 until 320).map { x -> pixels[x, 100].red }
            }
        }
        fun contrast(row: List<Float>) = (130 until 192 step 8).map { abs(row[it + 4] - row[it]) }.average()
        fun transmission(row: List<Float>) = row[264] - row[56]

        try {
            val plain = sample()
            assertEquals(.65, contrast(plain), .03)
            enabled = true
            val blurred = sample()
            // A solid overlay also hides fine stripes, but loses the wide black/white transition.
            assertTrue(contrast(blurred) < .12, "Stripe contrast under glass = ${contrast(blurred)}")
            assertTrue(transmission(blurred) > .35f, "Glass transmission = ${transmission(blurred)}")
            opacity = .85f
            assertTrue(transmission(sample()) < transmission(blurred) - .20f)
            opacity = .35f
            enabled = false
            assertEquals(plain, sample())
        } finally {
            scene.close()
        }
    }
}
