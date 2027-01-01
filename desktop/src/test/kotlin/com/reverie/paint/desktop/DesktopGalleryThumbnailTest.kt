// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import com.reverie.paint.studio.home.ArtworkAnimation
import com.reverie.paint.model.CanvasTemplate
import com.reverie.paint.studio.home.HomeArtwork
import java.awt.EventQueue
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class DesktopGalleryThumbnailTest {
    private val file = File("gallery.revp").absoluteFile
    private val work = HomeArtwork(file.path, "Gallery", modified = 7L, fileSize = 100L)

    private fun image(color: Color) = ImageBitmap(2, 2).also {
        Canvas(it).drawRect(0f, 0f, 2f, 2f, Paint().apply { this.color = color })
    }

    private class Card(maxEntries: Int = 2, read: (File) -> ImageBitmap?) : AutoCloseable {
        private fun <T> ui(block: () -> T): T {
            val task = FutureTask { block() }
            EventQueue.invokeLater(task)
            return task.get(5, TimeUnit.SECONDS)
        }

        private var item by mutableStateOf<HomeArtwork?>(null)
        private var template by mutableStateOf<CanvasTemplate?>(null)
        private var time = 0L
        private val cache = ui { DesktopGalleryThumbnails(maxEntries, read) }
        private val scene = ui {
            ImageComposeScene(2, 2) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val thumbnail = item?.let { cache.thumbnail(it) } ?: template?.let { cache.thumbnail(it) }
                    if (thumbnail != null) Image(thumbnail, null)
                }
            }
        }

        fun frame(next: HomeArtwork?, fromLibrary: CanvasTemplate? = null): Color = ui {
            item = next
            template = fromLibrary
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            scene.render(time).use { it.toComposeImageBitmap().toPixelMap()[0, 0] }
        }

        fun await(item: HomeArtwork?, color: Color, fromLibrary: CanvasTemplate? = null) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (frame(item, fromLibrary) != color) {
                if (System.nanoTime() >= deadline) fail("Thumbnail did not reach $color for ${item ?: fromLibrary}")
                Thread.sleep(5)
            }
        }

        fun invalidate(file: File) = ui { cache.invalidate(file) }
        fun clear() = ui { cache.clear() }
        fun releaseUnused() = ui { cache.releaseUnused() }
        override fun close() = ui { scene.close() }
    }

    @Test fun templateRenamesReuseThePreviewAndShareTheGalleryEvictionBudget() {
        val template = CanvasTemplate("A", "Paper", filePath = file.path + ".template", createdAt = 17)
        val reads = AtomicInteger()
        val versions = listOf(Color.Blue, Color.Red, Color.Green, Color.Yellow).map(::image)
        Card(maxEntries = 1) { versions.getOrNull(reads.getAndIncrement()) }.use { card ->
            card.await(null, Color.Blue, template)
            assertEquals(Color.Black, card.frame(null))
            assertEquals(Color.Blue, card.frame(null, template.copy(name = "Rename", category = "Study")))
            assertEquals(1, reads.get())
            val changed = template.copy(createdAt = 18)
            card.await(null, Color.Red, changed)
            card.await(work, Color.Green)
            card.await(null, Color.Yellow, changed)
            assertEquals(4, reads.get())
        }
    }

    @Test fun remountDrawsTheCachedVersionOnTheFirstFrameAndRefreshesSameNameReplacements() {
        val versions = listOf(Color.Red, Color.Green, Color.Blue, Color.Yellow, Color.Cyan).map(::image)
        val reads = AtomicInteger()
        Card { versions.getOrNull(reads.getAndIncrement()) }.use { card ->
            card.await(work, Color.Red)
            assertEquals(Color.Black, card.frame(null))
            assertEquals(Color.Red, card.frame(work))
            assertEquals(1, reads.get())

            val newer = work.copy(modified = work.modified + 1)
            val larger = newer.copy(fileSize = newer.fileSize + 1)
            card.await(newer, Color.Green)
            card.await(larger, Color.Blue)
            // A successful overwrite may preserve the size and timestamp of an already visible file.
            card.invalidate(file)
            card.await(larger, Color.Yellow)
            card.clear()
            card.await(larger, Color.Cyan)
            assertEquals(5, reads.get())
        }
    }

    @Test fun animationMetadataCanInvalidateAThumbnailWithTheSameSizeAndTimestamp() {
        val reads = AtomicInteger()
        val versions = listOf(Color.Red, Color.Green, Color.Blue).map(::image)
        Card { versions[reads.getAndIncrement()] }.use { card ->
            val animated = work.copy(animation = ArtworkAnimation(7, 12))
            card.await(work, Color.Red)
            card.await(animated, Color.Green)
            card.frame(null)
            assertEquals(Color.Green, card.frame(animated))
            card.await(animated.copy(animation = ArtworkAnimation(7, 24)), Color.Blue)
            assertEquals(3, reads.get())
        }
    }

    @Test fun memoryTrimDropsUnusedImagesWithoutReloadingMountedCards() {
        val reads = AtomicInteger()
        val first = image(Color.Red)
        val next = image(Color.Green)
        Card { if (reads.incrementAndGet() == 1) first else next }.use { card ->
            card.await(work, Color.Red)
            card.releaseUnused()
            repeat(4) { assertEquals(Color.Red, card.frame(work)) }
            assertEquals(1, reads.get())
            card.frame(null)
            card.await(work, Color.Green)
            assertEquals(2, reads.get())
        }
    }

    @Test fun evictionKeepsTheMostRecentlyViewedCard() {
        val reads = AtomicInteger()
        val second = work.copy(key = file.path + ".second")
        val third = work.copy(key = file.path + ".third")
        val bitmap = image(Color.Red)
        Card(maxEntries = 2) { reads.incrementAndGet(); bitmap }.use { card ->
            card.await(work, Color.Red)
            card.await(second, Color.Red)
            assertEquals(Color.Red, card.frame(work))
            card.await(third, Color.Red)
            assertEquals(Color.Red, card.frame(work))
            assertEquals(3, reads.get())
            card.await(second, Color.Red)
            assertEquals(4, reads.get())
        }
    }

    @Test fun aDecodeFinishingAfterTheCardLeavesCannotSeedTheNextMount() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val reads = AtomicInteger()
        Card { source ->
            when {
                source != file -> image(Color.Green)
                reads.incrementAndGet() > 1 -> image(Color.Blue)
                else -> {
                    val old = image(Color.Red)
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    finished.countDown()
                    old
                }
            }
        }.use { card ->
            try {
                assertEquals(Color.Black, card.frame(work))
                assertTrue(started.await(3, TimeUnit.SECONDS))
                assertEquals(Color.Black, card.frame(null))
            } finally {
                release.countDown()
            }
            assertTrue(finished.await(3, TimeUnit.SECONDS))
            // Let a different visible card complete a full worker-to-UI round trip before revisiting.
            card.await(work.copy(key = file.path + ".other"), Color.Green)
            card.await(work, Color.Blue)
            assertEquals(2, reads.get())
        }
    }
}
