// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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
        val scene = ImageComposeScene(32, 32, coroutineContext = Dispatchers.Unconfined) {
            Box(Modifier.fillMaxSize()) {
                if (visible) {
                    if (tip) PaintingPatternThumbnail("ink.png", "Ink", library.maskTipPreviews)
                    else StudioPatternThumb(library, "ink.png")
                }
            }
        }
        var time = 0L
        fun frame(): Color {
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            return scene.render(time).use { it.toComposeImageBitmap().toPixelMap()[16, 16] }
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
