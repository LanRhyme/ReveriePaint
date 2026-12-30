// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.CameraKey
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopCameraTest {
    private val root = Files.createTempDirectory("camera-").toFile()
    private val width = 12
    private val height = 8
    private val red = 0xffee1133.toInt()
    private val exposure = IntArray(width * height).apply { this[3 * width + 8] = red }
    private val track = RasterTrack(0, listOf(RasterKeyframe(0, tag = 2)), 5)
    private val camera = listOf(CameraKey(0), CameraKey(4, tx = 4f))
    private val timeline = RasterTimeline(
        12, 0, 4, 2, listOf(track), customRange = true,
        cycles = listOf(AnimationCycle(1, 2, 2)), camera = camera,
    )

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun install(source: RasterTimeline = timeline, beforeInstall: () -> Unit = {}) =
        Core.replaceTimeline(
            width, height, listOf(LayerInfo(0, "Ink", true, 255)), arrayOf(exposure),
            0, arrayOfNulls(1), emptyList(), emptyArray(), source, { exposure }, beforeInstall,
        )

    private fun frames(
        enabled: Boolean, mode: AnimationPlaybackMode = AnimationPlaybackMode.ONCE,
    ): List<BufferedImage> {
        val preview = previewProjectTimeline(TimelineTask(), enabled)
        assertEquals(enabled, preview.preview.cameraEnabled)
        assertSame(preview.preview.frames.first(), preview.preview.frames.last())
        val file = root.resolve("camera-$enabled-$mode.zip")
        exportProjectTimeline(preview, FileVersion.observe(file), mode, 12, TimelineTask())
        return ZipFile(file).use { zip ->
            zip.entries().asSequence().map { e -> zip.getInputStream(e).use { ImageIO.read(it) } }.toList()
        }
    }

    @Test fun heldExposuresFollowPhysicalTimeOnEachLoopAndReturnWithoutAccumulatingMotion() {
        assertTrue(install())
        val before = Core.info()
        val forward = listOf(0, 1, 2, 1, 2, 3, 4)
        val order = forward + forward.dropLast(1).drop(1).asReversed()
        val routed = frames(true, AnimationPlaybackMode.PING_PONG)
        assertEquals(order.size, routed.size)
        routed.forEachIndexed { i, image ->
            val pixels = image.getRGB(0, 0, width, height, null, 0, width)
            assertEquals(red, pixels[3 * width + 8 - order[i]], "exposure $i")
            assertEquals(1, pixels.count { it != 0 })
        }
        val still = frames(false)
        assertEquals(forward.size, still.size)
        still.forEach { assertContentEquals(exposure, it.getRGB(0, 0, width, height, null, 0, width)) }
        assertEquals(before.revision, Core.info().revision)
        assertEquals(timeline, Core.timeline())
        assertFalse(Core.info().canUndo)
    }

    @Test fun editingAndClearingKeysAreAtomicAndUndoableAcrossTimingChanges() {
        val rotated = listOf(CameraKey(0, 2f, -4f, .75f, -35.5f), CameraKey(42, scale = 1.5f))
        assertTrue(install())
        val original = Core.info().revision
        assertTrue(Core.setTimelineCamera(original, rotated))
        assertFalse(Core.setTimelineCamera(original, camera))
        assertEquals(timeline.copy(camera = rotated), Core.timeline())
        assertTrue(Core.setTimelineSettings(Core.info().revision, 30, 1, 3, true))
        assertEquals(rotated, Core.timeline()?.camera)
        assertTrue(Core.setTimelineCamera(Core.info().revision, emptyList()))
        assertEquals(emptyList(), Core.timeline()?.camera)
        assertTrue(Core.undo())
        assertEquals(rotated, Core.timeline()?.camera)
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertEquals(timeline, Core.timeline())
        assertTrue(Core.redo())
        assertEquals(rotated, Core.timeline()?.camera)
    }

    @Test fun invalidPacketsCannotReplaceTheDrawingOrDropTheRedoBranch() {
        assertTrue(Core.newDocument(2, 2, 0))
        assertFalse(Core.setTimelineCamera(Core.info().revision, camera))
        assertTrue(install())
        assertTrue(Core.setTimelineCamera(Core.info().revision, emptyList()))
        assertTrue(Core.undo())
        val revision = Core.info().revision
        for (keys in listOf(
            camera.reversed(), listOf(camera[0], camera[0]),
            listOf(CameraKey(-1)), listOf(CameraKey(1_000_001)),
            listOf(CameraKey(1, scale = Float.NaN)), listOf(CameraKey(0, ty = Float.NEGATIVE_INFINITY)),
            listOf(CameraKey(1, scale = 0f)), listOf(CameraKey(0, rotDeg = Float.NaN)),
            List(AnimationCameraModel.MAX_KEYS + 1) { CameraKey(it) },
        )) {
            assertFalse(Core.setTimelineCamera(revision, keys))
            assertFalse(install(timeline.copy(camera = keys)))
            assertEquals(timeline, Core.timeline())
            assertEquals(revision, Core.info().revision)
        }
        assertTrue(Core.redo())
        assertTrue(assertNotNull(Core.timeline()).camera.isEmpty())
    }

    @Test fun stagedValuesSurviveRevpWithoutBakingTheCameraIntoASinglePixel() {
        val keys = camera.toMutableList()
        assertTrue(install(timeline.copy(camera = keys)) { keys.clear() })
        assertEquals(timeline, Core.timeline())
        val file = root.resolve("pan.revp")
        val saved = DocumentFiles.saveProject(file, null)
        ZipFile(file).use { zip ->
            val asset = assertNotNull(zip.getEntry("assets/" + AnimationCameraModel.ASSET_NAME))
            assertEquals(camera, AnimationCameraModel.decode(zip.getInputStream(asset).bufferedReader().use { it.readText() }))
        }
        Core.closeDocument()
        assertTrue(assertIs<OpenedDocument>(openForDisplay(saved)).writable)
        assertEquals(timeline, Core.timeline())
        val pixels = IntArray(width * height)
        assertTrue(Core.readTimelineKey(0, 0, pixels))
        assertContentEquals(exposure, pixels)
        assertTrue(Core.renderTimelineAt(4, pixels, width, height))
        assertContentEquals(exposure, pixels)
        assertEquals(red, frames(true).last().getRGB(4, 3))
    }

    @Test fun aMovedCameraCanRevealTransparencyOrAWhiteGifMarginWithoutMutatingTheSource() {
        val frame = BufferedImage(6, 4, BufferedImage.TYPE_INT_ARGB).apply { setRGB(3, 1, red) }
        val half = TimelineCameraProjection(6, 4, 12, false)
        val white = TimelineCameraProjection(6, 4, 12, true)
        val pan = CameraKey(1, tx = 2f, ty = -2f)
        assertEquals(red, half.frame(frame, pan).getRGB(2, 2))
        assertEquals(0, half.frame(frame, CameraKey(2, tx = 500f)).getRGB(2, 2))
        assertEquals(-1, white.frame(frame, pan).getRGB(3, 1))
        assertEquals(red, white.frame(frame, null).getRGB(3, 1))
        assertEquals(red, half.frame(frame, CameraKey(0, rotDeg = 180f)).getRGB(2, 2))
        assertEquals(red, frame.getRGB(3, 1))
    }
}
