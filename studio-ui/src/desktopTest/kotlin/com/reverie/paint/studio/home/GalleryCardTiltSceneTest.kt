// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.asCoroutineDispatcher
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class GalleryCardTiltSceneTest {
    private class Card(motion: RevoMotion = RevoMotion.Smooth) : AutoCloseable {
        var clicks = 0
        lateinit var card: GalleryCardMotion
        var selected by mutableStateOf(false)
        var lifted by mutableStateOf(false)
        var dragging by mutableStateOf(false)
        var source by mutableStateOf(false)
        var folderHover by mutableStateOf(false)
        var artworkHover by mutableStateOf(false)
        private var time = 0L
        // Keep interaction collectors and spring updates on the scene clock, including after release.
        private val pending = ConcurrentLinkedQueue<Runnable>()
        private val dispatcher = Executor { pending.add(it) }.asCoroutineDispatcher()
        private val scene = ImageComposeScene(200, 140, coroutineContext = dispatcher) {
            RevoTheme(RevoStyle(motion = motion)) {
                val interaction = remember { MutableInteractionSource() }
                card = rememberGalleryCardMotion(
                    interaction, Color.Red, selected, lifted, dragging, source, folderHover, artworkHover,
                )
                Box(
                    Modifier.fillMaxSize().galleryTiltInput("work", card.tilt)
                        .clickable(interactionSource = interaction, indication = null) { clicks++ },
                )
            }
        }
        init { render() }

        private fun drain() {
            while (true) (pending.poll() ?: return).run()
        }

        override fun close() {
            scene.close()
            drain()
        }

        fun render() {
            repeat(40) {
                Snapshot.sendApplyNotifications()
                drain()
                time += 16_000_000
                scene.render(time).close()
                drain()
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
            assertEquals(x, card.tilt.rotationX, .01f)
            assertEquals(y, card.tilt.rotationY, .01f)
        }
    }

    @Test fun dragFocusFollowsTheFolderAndTheMergeTarget() {
        Card().use { scene ->
            scene.dragging = true
            scene.render()
            assertEquals(.8f, scene.card.opacity, .01f)
            scene.folderHover = true
            scene.render()
            assertEquals(1f, scene.card.fan, .01f)
            assertEquals(1.07f, scene.card.scale, .01f)
            assertEquals(1f, scene.card.opacity, .01f)
            scene.folderHover = false
            scene.artworkHover = true
            scene.render()
            assertEquals(0f, scene.card.fan, .01f)
            assertEquals(1f, scene.card.scale, .01f)
            assertEquals(1f, scene.card.opacity, .01f)
        }
    }

    @Test fun selectedArtworkRetainsItsBorderDuringLiftAndDrag() {
        Card().use { scene ->
            scene.lifted = true
            scene.render()
            assertEquals(2.dp, scene.card.artworkRing)
            scene.selected = true
            scene.dragging = true
            scene.source = true
            scene.render()
            assertEquals(2.5.dp, scene.card.artworkRing)
            assertEquals(.96f * 1.045f * .92f, scene.card.scale, .01f)
            assertEquals(.22f, scene.card.opacity, .01f)
            assertEquals(.16f, scene.card.tint.alpha, .01f)
        }
    }

    @Test fun tiltTracksThumbnailQuadrantsAndReturnsToRestWithoutStealingClicks() {
        Card().use { scene ->
            for (k in -1..1) {
                val point = Offset(100f + k * 50f, 70f + k * 35f)
                scene.pointer(PointerEventType.Press, point)
                scene.assertRotation(-2.75f * k, 2.75f * k)
                assertEquals(.955f, scene.card.scale, .01f)
                assertEquals(1f, scene.card.fan, .01f)
                scene.pointer(PointerEventType.Release, point)
                scene.assertRotation(0f, 0f)
            }
            assertEquals(3, scene.clicks)
        }
    }

    @Test fun secondaryClickAndDisabledMotionKeepCardFlat() {
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Off)) {
            Card(motion).use { scene ->
                val point = Offset(12f, 23f)
                val secondary = motion == RevoMotion.Smooth
                scene.pointer(PointerEventType.Press, point, secondary)
                scene.assertRotation(0f, 0f)
                scene.pointer(PointerEventType.Release, point, secondary)
                scene.assertRotation(0f, 0f)
                if (!secondary) assertEquals(1, scene.clicks)
            }
        }
    }
}
