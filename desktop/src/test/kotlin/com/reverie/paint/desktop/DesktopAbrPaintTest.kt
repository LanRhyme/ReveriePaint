// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.document.AbrPresetInfo
import com.reverie.paint.studio.StudioPresetSettings
import com.reverie.paint.studio.brushResources
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.junit.Assume.assumeTrue

class DesktopAbrPaintTest {
    private val root = createTempDirectory("abr-paint-").toFile()
    private val width = 160
    private val height = 64
    private val computed = AbrPresetInfo("Round", isComputed = true, diameter = 32.0)
    private val sampled = AbrPresetInfo("Nib", tipUuid = "nib", diameter = 32.0, spacing = 1.5)
    private val tips = DesktopBrushAssets(root).tips

    // Deliberately smaller than the requested diameter and asymmetric in both shape and coverage.
    private val nib by lazy {
        val file = root.resolve("nib.png")
        val image = BufferedImage(16, 8, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 8) for (x in 0 until 16) image.setRGB(x, y, if (x < 8) 0x40000000 else 0xff000000.toInt())
        assertTrue(ImageIO.write(image, "png", file))
        tips.install(file).filename
    }

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun pixels() = IntArray(width * height).also { assertTrue(Core.readLayer(0, it)) }

    private fun finish(linePressure: Float?): IntArray {
        if (linePressure != null) {
            assertTrue(Core.moveStroke(floatArrayOf(63f, 32f, linePressure, 128f, 32f, linePressure), 2))
        }
        assertTrue(Core.endStroke())
        val ink = pixels()
        assertTrue(ink.any { it ushr 24 > 0 })
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(ink, pixels())
        return ink
    }

    private fun IntArray.alpha(x: Int, y: Int = 32) = this[y * width + x] ushr 24
    private fun IntArray.columns() = (0 until width).count { alpha(it) >= 32 }
    private fun IntArray.rows() = (0 until height).count { alpha(32, it) >= 32 }
    private fun StudioPresetSettings.color() = Color.Black.copy(alpha = opacity).toArgb()

    // Exercise the portable mask/flow API separately from the optional Krita paintop. Portable
    // pressure scales both size and coverage, independently of Krita's editable sensor curves.
    private fun beginStamp(info: AbrPresetInfo, pressure: Float) {
        assertTrue(Core.newDocument(width, height, 0))
        val settings = assertNotNull(abrSettings(info, nib)).settings
        val preset = settings.preset
        val name = preset.dynamics.brushResources().single().removePrefix("brushes/")
        val tip = readImageTip(tips.image(name), name)
        assertTrue(Core.setBrushFlow(preset.flow))
        assertTrue(Core.beginStampStroke(
            32f, 32f, pressure, settings.color(), settings.size, tip.width, tip.height, tip.mask,
            preset.spacing, preset.angle, false, floatArrayOf(),
        ))
    }

    private fun stamp(info: AbrPresetInfo, pressure: Float = 1f, line: Boolean = false): IntArray {
        beginStamp(info, pressure)
        return finish(if (line) pressure else null)
    }

    @Test fun registeredSampleUsesDocumentDiameterAndRotatesItsDarkHalfClockwiseOnTheStampEngine() {
        val flat = stamp(sampled)
        assertEquals(32, flat.columns())
        assertEquals(16, flat.rows())
        assertEquals(64, flat.alpha(24))
        assertEquals(255, flat.alpha(40))
        val upright = stamp(sampled.copy(angle = 90.0))
        assertEquals(16, upright.columns())
        assertEquals(32, upright.rows())
        assertEquals(64, upright.alpha(32, 24))
        assertEquals(255, upright.alpha(32, 40))
    }

    @Test fun stampStepIsADiameterFractionAndPressureAndTransferChangeThePaintedAlpha() {
        val sparse = stamp(sampled, line = true)
        assertEquals(0, sparse.alpha(56))
        assertEquals(255, sparse.alpha(88))
        assertEquals(255, stamp(sampled.copy(spacing = .5), line = true).alpha(56))
        val light = stamp(sampled, pressure = .25f)
        assertEquals(0, light.alpha(40))
        assertEquals(128, light.alpha(35))
        val translucent = stamp(sampled.copy(toolOpacity = .5, toolFlow = .5))
        assertEquals(64, translucent.alpha(40))
    }

    @Test fun zeroOpacityOrFlowLeavesTheSampledStrokeEmptyWithoutAddingUndo() {
        for (inactive in listOf(sampled.copy(toolOpacity = 0.0), sampled.copy(toolFlow = 0.0))) {
            beginStamp(inactive, 1f)
            assertTrue(Core.moveStroke(floatArrayOf(80f, 32f, 1f), 1))
            assertTrue(Core.endStroke())
            assertFalse(Core.info().canUndo)
            assertTrue(pixels().all { it == 0 })
        }
    }

    @Test fun withoutKritaTheUnavailableNativePaintopCannotCommitAnUnrelatedStroke() {
        assumeTrue("Portable engine only", !Core.hasKritaBrushes())
        assertTrue(Core.newDocument(width, height, 0))
        val settings = assertNotNull(abrSettings(computed)).settings
        val preset = settings.preset
        assertNull(Core.loadKritaPreset(settings.filename))
        assertFalse(Core.setPresetDynamics(preset.dynamics.encodedForStroke(-1)))
        assertFalse(Core.beginPresetStroke(
            32f, 32f, 1f, settings.color(), settings.size, preset.flow, preset.angle,
            preset.spacing, false, floatArrayOf(),
        ))
        assertFalse(Core.info().canUndo)
        assertTrue(pixels().all { it == 0 })
    }

    private fun paint(info: AbrPresetInfo, pressure: Float = 1f, line: Boolean = false): IntArray {
        assumeTrue("Requires the Krita paintop library", Core.hasKritaBrushes())
        assertTrue(Core.newDocument(width, height, 0))
        val tip = if (info.isComputed) null else nib
        val settings = assertNotNull(abrSettings(info, tip)).settings
        val preset = assertNotNull(loadDesktopPreset(
            settings.filename, settings.preset, customTips = setOfNotNull(tip),
        )).preset
        assertTrue(Core.setPresetDynamics(preset.dynamics.encodedForStroke(-1)))
        assertTrue(Core.beginPresetStroke(
            32f, 32f, pressure, settings.color(), settings.size, preset.flow, preset.angle,
            preset.spacing, false, floatArrayOf(),
        ))
        return finish(if (line) pressure else null)
    }

    @Test fun computedPaintopReplacesFactoryPressureCurvesAndAutomaticSpacing() {
        val full = paint(computed)
        assertTrue(full.columns() in 29..35)
        assertContentEquals(full, paint(computed, pressure = .25f))
        val dynamic = computed.copy(pressureSize = true, minDiameterRatio = .25)
        assertTrue(paint(dynamic, pressure = .25f).columns() in 10..20)
        val transfer = computed.copy(pressureOpacity = true, opacityMin = .2, toolOpacity = .5)
        assertTrue(paint(transfer, pressure = .25f).alpha(32) in 30..75)
        assertEquals(0, paint(computed.copy(spacing = 1.75), line = true).alpha(60))
        assertTrue(paint(computed.copy(spacing = .2), line = true).alpha(60) > 200)
    }

    @Test fun computedAndSampledPaintopsHonorAspectAndAngleWithoutActivatingDormantPressure() {
        val round = paint(computed.copy(roundness = .25, angle = 90.0))
        assertTrue(round.columns() in 5..11)
        assertTrue(round.rows() in 29..35)
        val flat = sampled.copy(roundness = .5)
        val stamp = paint(flat)
        assertTrue(stamp.columns() in 29..35)
        assertTrue(stamp.rows() in 5..11)
        assertTrue(stamp.alpha(40) > stamp.alpha(24) + 100)
        assertContentEquals(stamp, paint(flat, pressure = .25f))
        val left = paint(flat.copy(angle = -90.0))
        val right = paint(flat.copy(angle = 90.0))
        assertTrue(left.columns() in 5..11 && right.columns() in 5..11)
        val up = left.alpha(32, 24) - left.alpha(32, 40)
        val down = right.alpha(32, 24) - right.alpha(32, 40)
        assertTrue(up * down < -10000)
    }
}
