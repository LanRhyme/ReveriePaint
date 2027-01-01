// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import kotlinx.coroutines.*
import kotlin.test.*

class BrushAssetPreviewsTest {
    private fun tile(color: Color) = ImageBitmap(8, 8).also {
        Canvas(it).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color })
    }

    @Test fun warmTilesReturnOnTheFirstFrameWithoutCrossingKindsLibrariesOrReplacements() {
        var reads = 0
        var color = Color.Red
        val first = StudioPresets().apply {
            patternThumbnail = { reads++; tile(color) }
            maskTipThumbnail = { reads++; tile(Color.Blue) }
        }
        val other = StudioPresets().apply { patternThumbnail = { reads++; tile(Color.Green) } }
        var library by mutableStateOf(first)
        var tip by mutableStateOf(false)
        var visible by mutableStateOf(true)
        data class Request(val library: StudioPresets, val tip: Boolean, val visible: Boolean)
        fun request() = Request(library, tip, visible)
        var drawn: Request? = null
        val scene = ImageComposeScene(32, 32, coroutineContext = Dispatchers.Unconfined) {
            val current = request()
            Box(Modifier.fillMaxSize().drawWithContent {
                drawContent()
                drawn = current
            }) {
                if (current.visible) {
                    if (current.tip) PaintingPatternThumbnail("ink.png", "Ink", current.library.maskTipPreviews)
                    else StudioPatternThumb(current.library, "ink.png")
                }
            }
        }
        var time = 0L
        fun frame(): Color {
            // A render can still draw the previous composition. Sample the very first frame of
            // the requested tile, including a placeholder or wrong color if the cache missed.
            val expected = request()
            repeat(8) {
                Snapshot.sendApplyNotifications()
                // A global snapshot observer may already be delivering this change on another
                // thread. Let it finish before advancing the scene's virtual frame clock.
                val deadline = System.nanoTime() + 1_000_000_000L
                while (Snapshot.isApplyObserverNotificationPending) {
                    if (System.nanoTime() - deadline >= 0L) fail("Snapshot delivery stalled for $expected")
                    Thread.yield()
                }
                time += 16_000_000L
                scene.render(time).use { image ->
                    if (drawn == expected) return image.toComposeImageBitmap().toPixelMap()[16, 16]
                }
            }
            fail("Tile did not draw: expected $expected, last drawn $drawn")
        }
        fun settle(expected: Color) {
            repeat(3) { frame() }
            assertEquals(expected, frame())
        }
        try {
            settle(Color.Red)
            visible = false
            frame()
            visible = true
            assertEquals(Color.Red, frame())
            tip = true
            settle(Color.Blue)
            tip = false
            assertEquals(Color.Red, frame())
            library = other
            settle(Color.Green)
            library = first
            assertEquals(Color.Red, frame())
            assertEquals(3, reads)

            color = Color.Yellow
            first.customPatterns = mapOf("ink.png" to "Ink")
            settle(Color.Yellow)
            first.patternThumbnail = { reads++; tile(Color.Cyan) }
            settle(Color.Cyan)
            first.releaseAssetPreviews()
            settle(Color.Cyan)
            assertEquals(5, reads)
            visible = false
            frame()
            visible = true
            settle(Color.Cyan)
            assertEquals(6, reads)
        } finally {
            scene.close()
        }
    }

    @Test fun failedDecodesRetryOnceWithoutPoisoningFutureMounts() {
        val library = StudioPresets()
        var reads = 0
        library.patternThumbnail = {
            if (++reads <= 2) error("decode failed")
            tile(Color.Blue)
        }
        fun mount() {
            PaintingPanelSceneTest.Panel(32, 32) { StudioPatternThumb(library, "ink.png") }.use { it.settleDialog() }
        }
        mount()
        assertEquals(2, reads)
        assertNull(library.patternPreviews.peek("ink.png"))
        mount()
        assertEquals(3, reads)
        assertNotNull(library.patternPreviews.peek("ink.png"))
    }

    @Test fun pixelAndEntryLimitsEvictColdTilesAndSkipOversizedImages() = runBlocking {
        val small = tile(Color.Blue)
        val large = ImageBitmap(16, 16)
        val cache = BrushAssetPreviews(read = { if (it == "large") large else small }, maxPixels = 128)
        cache.load("a")
        cache.load("b")
        assertSame(small, cache.peek("a"))
        cache.load("c")
        assertNull(cache.peek("b"))
        assertSame(large, cache.load("large"))
        assertNull(cache.peek("large"))
        assertSame(small, cache.peek("a"))
        val many = BrushAssetPreviews(read = { small })
        repeat(129) { many.load(it.toString()) }
        assertNull(many.peek("0"))
        assertSame(small, many.peek("1"))
    }

    @Test fun lateReadsCannotRefillTheCacheAfterATrimOrCancellation() = runBlocking {
        val pending = CompletableDeferred<ImageBitmap>()
        val cache = BrushAssetPreviews(read = { withContext(NonCancellable) { pending.await() } })
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { cache.load("old") }
        cache.clear()
        val gone = launch(start = CoroutineStart.UNDISPATCHED) { cache.load("gone") }
        gone.cancel()
        val image = tile(Color.Red)
        pending.complete(image)
        assertSame(image, waiting.await())
        gone.join()
        assertNull(cache.peek("old"))
        assertNull(cache.peek("gone"))
    }
}
