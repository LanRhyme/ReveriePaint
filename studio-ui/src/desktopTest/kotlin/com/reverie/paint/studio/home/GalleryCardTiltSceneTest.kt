// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class GalleryCardTiltSceneTest {
    private class Card(motion: RevoMotion = RevoMotion.Smooth) : AutoCloseable {
        var clicks = 0
        lateinit var tilt: GalleryCardTilt
        private var time = 0L
        private val scene = ImageComposeScene(200, 140) {
            RevoTheme(RevoStyle(motion = motion)) {
                tilt = rememberGalleryCardTilt()
                Box(Modifier.fillMaxSize().galleryTiltInput("work", tilt).clickable { clicks++ })
            }
        }
        init { render() }

        override fun close() = scene.close()

        private fun render() {
            repeat(40) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }

        fun pointer(event: PointerEventType, point: Offset, secondary: Boolean = false) {
            val pressed = event != PointerEventType.Release
            scene.sendPointerEvent(
                event, point, type = PointerType.Mouse, timeMillis = time / 1_000_000,
                buttons = PointerButtons(
                    isPrimaryPressed = pressed && !secondary, isSecondaryPressed = pressed && secondary,
                ),
                button = if (secondary) PointerButton.Secondary else PointerButton.Primary,
            )
            render()
        }

        fun assertRotation(x: Float, y: Float) {
            assertEquals(x, tilt.rotationX, .01f)
            assertEquals(y, tilt.rotationY, .01f)
        }
    }

    @Test fun tiltTracksThumbnailQuadrantsAndReturnsToRestWithoutStealingClicks() {
        Card().use { card ->
            for (k in -1..1) {
                val point = Offset(100f + k * 50f, 70f + k * 35f)
                card.pointer(PointerEventType.Press, point)
                card.assertRotation(-2.75f * k, 2.75f * k)
                card.pointer(PointerEventType.Release, point)
                card.assertRotation(0f, 0f)
            }
            assertEquals(3, card.clicks)
        }
    }

    @Test fun secondaryClickAndDisabledMotionKeepCardFlat() {
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Off)) {
            Card(motion).use { card ->
                val point = Offset(12f, 23f)
                val secondary = motion == RevoMotion.Smooth
                card.pointer(PointerEventType.Press, point, secondary)
                card.assertRotation(0f, 0f)
                card.pointer(PointerEventType.Release, point, secondary)
                card.assertRotation(0f, 0f)
                if (!secondary) assertEquals(1, card.clicks)
            }
        }
    }
}
