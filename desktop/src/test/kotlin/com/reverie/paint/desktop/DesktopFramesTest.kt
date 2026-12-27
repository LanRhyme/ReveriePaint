// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.studio.DisplayTile
import com.reverie.paint.studio.drawDisplayTiles
import com.reverie.paint.studio.releaseSamplingPaint
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.PictureRecorder
import kotlin.test.*

class DesktopFramesTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    private fun tile(x: Int, color: Int): DisplayTile {
        val bitmap = Bitmap()
        check(bitmap.allocN32Pixels(8, 8))
        bitmap.erase(color)
        bitmap.setImmutable()
        return DisplayTile(bitmap.asComposeImageBitmap(), IntOffset(x, 0), Rect(x.toFloat(), 0f, x + 8f, 8f))
    }

    @Test fun queuedPictureStillDrawsOriginalColorsAfterBothBitmapHandlesAreClosed() {
        val frames = DesktopFrames()
        val first = tile(0, red)
        val second = tile(8, blue)
        frames.present(listOf(first, second))
        val picture = PictureRecorder().use { recorder ->
            val recording = recorder.beginRecording(0f, 0f, 16f, 8f)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, recording.asComposeCanvas(), Size(16f, 8f)) {
                frames.draw(this, FilterQuality.Low)
            }
            recorder.finishRecordingAsPicture()
        }
        frames.present(listOf(tile(0, blue), second))
        assertTrue(first.bitmap.asSkiaBitmap().isClosed)
        assertFalse(second.bitmap.asSkiaBitmap().isClosed)
        frames.present(emptyList())
        assertTrue(second.bitmap.asSkiaBitmap().isClosed)
        picture.use {
            Bitmap().use { result ->
                assertTrue(result.allocN32Pixels(16, 8))
                Canvas(result).use { canvas -> canvas.drawPicture(picture) }
                assertEquals(red, result.getColor(1, 1))
                assertEquals(blue, result.getColor(14, 1))
            }
        }
    }

    @Test fun snapshotsSurviveAResizeAndDoNotPinLaterTilesAtTheSameIndex() {
        val frames = DesktopFrames()
        frames.present(listOf(tile(0, red), tile(8, blue)))
        val snapshot = frames.snapshot()
        val replacement = tile(0, blue)
        Bitmap().use { result ->
            assertTrue(result.allocN32Pixels(16, 8))
            Canvas(result).use { canvas ->
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas.asComposeCanvas(), Size(16f, 8f)) {
                    frames.draw(this, FilterQuality.Low)
                    frames.present(listOf(replacement))
                    frames.present(emptyList())
                    result.erase(0)
                    drawDisplayTiles(snapshot, FilterQuality.Low)
                    assertEquals(red, result.getColor(1, 1))
                    assertEquals(blue, result.getColor(14, 1))
                }
            }
        }
        snapshot.forEach { it.releaseSamplingPaint() }
        assertTrue(replacement.bitmap.asSkiaBitmap().isClosed)
        assertEquals(red, snapshot[0].bitmap.asSkiaBitmap().getColor(0, 0))
        assertEquals(blue, snapshot[1].bitmap.asSkiaBitmap().getColor(0, 0))
    }
}
