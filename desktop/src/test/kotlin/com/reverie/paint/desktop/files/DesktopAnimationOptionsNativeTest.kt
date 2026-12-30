// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationPlaybackMode
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopAnimationOptionsNativeTest {
    private val root = Files.createTempDirectory("animation export ").toFile()

    @AfterTest fun cleanup() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    @Test fun exportCanExcludeProtectedPaperWithoutSuppressingOrdinaryBottomLayersOrChangingTheEditor() {
        val output = root.resolve("透明.zip")
        val track = RasterTrack(1, listOf(RasterKeyframe(0), RasterKeyframe(1)))
        val timeline = RasterTimeline(12, 0, 1, 0, listOf(track), customRange = true)
        val ink = LayerInfo(0, "Ink", true, 255)
        val green = 0xff00ff00.toInt()
        for (paper in listOf(true, false)) {
            val bottom = ink.copy(name = "Base", locked = paper, alphaLocked = paper, isBackground = paper)
            assertTrue(Core.replaceTimeline(
                8, 8, listOf(bottom, ink), arrayOf(IntArray(64) { -1 }, IntArray(64)), 1,
                arrayOfNulls(2), emptyList(), emptyArray(), timeline,
                read = { key -> IntArray(64) { if (key.time == 0) 0 else green } },
            ))
            val preview = previewProjectTimeline(TimelineTask())
            val before = Core.info()
            val settings = listOf(
                AnimationExportOptions(),
                AnimationExportOptions(transparentBg = true),
                AnimationExportOptions(backgroundColor = 0x123456),
            )
            for (options in settings) {
                exportProjectTimeline(
                    preview, FileVersion.observe(output), AnimationPlaybackMode.ONCE, 12, TimelineTask(),
                    options = options,
                )
                val expected = when {
                    !paper -> -1
                    options.transparentBg -> 0
                    options.backgroundColor != null -> 0xff123456.toInt()
                    else -> -1
                }
                ZipFile(output).use { zip ->
                    val colors = zip.entries().asSequence().map { entry ->
                        zip.getInputStream(entry).use { ImageIO.read(it).getRGB(2, 1) }
                    }
                    assertEquals(listOf(expected, green), colors.toList())
                }
                assertEquals(before, Core.info())
                assertEquals(preview.preview.timeline, Core.timeline())
            }
        }
    }

    @Test fun lossyAnimatedWebpUsesTheSelectedQualityAndPreservesEveryAlphaValue() {
        val path = root.resolve("quality.webp")
        val width = 48
        val height = 24
        fun save(quality: Int): ByteArray {
            val options = AnimationExportOptions(transparentBg = true, webpLossless = false, webpQuality = quality)
            encodeFrames(
                path, FileVersion.observe(path), width, height, intArrayOf(0, 1), 10, true, options = options,
            ) { time, pixels, _, _ ->
                for (i in pixels.indices) {
                    val alpha = if (time == 0) 255 else i and 255
                    pixels[i] = (alpha shl 24) or (i * 0x49057 and 0xffffff)
                }
            }
            val bytes = path.readBytes()
            assertEquals(0x12, bytes[20].toInt())
            assertEquals("VP8 ", bytes.decodeToString(68, 72))
            var frames = 0
            decodeTimelineMedia(listOf(FileVersion.observe(path)), width, height, 10, 2, TimelineTask()) { pixels ->
                for (i in pixels.indices) {
                    val alpha = if (frames == 0) 255 else i and 255
                    assertEquals(alpha, pixels[i] ushr 24)
                }
                frames++
            }
            assertEquals(2, frames)
            return bytes
        }
        assertFalse(save(0).contentEquals(save(100)))
    }
}
