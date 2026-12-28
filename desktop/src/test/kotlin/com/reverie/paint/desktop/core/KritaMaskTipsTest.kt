// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.desktopMaskTipThumbnail
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class KritaMaskTipsTest {
    @AfterTest fun close() = Core.closeDocument()

    @Test fun bundledTipsHaveBoundedThumbnailsAndDoNotResolveArbitraryPaths() {
        val available = Core.hasKritaBrushes()
        val tips = DesktopNativeLibrary.maskTips
        assertTrue(tips.isNotEmpty())
        assertTrue("3_eroded.gih" in tips)
        if (!available) assertFalse("fairy-dust.gih" in tips)
        runBlocking {
            assertNull(desktopMaskTipThumbnail("../patterns/01_canvas.png"))
            for (name in tips) {
                val image = assertNotNull(desktopMaskTipThumbnail(name), name)
                assertTrue(image.width in 1..192 && image.height in 1..192, name)
            }
        }
    }

    private fun draw(size: Float = 38f, angle: Float = 0f, spacing: Float = .1f): IntArray {
        assertTrue(
            Core.beginPresetStroke(30f, 32f, 1f, 0xff0080ff.toInt(), size, 1f, angle, spacing, false, floatArrayOf()),
        )
        assertTrue(Core.moveStroke(floatArrayOf(60f, 32f, 1f, 95f, 32f, 1f), 2))
        assertTrue(Core.endStroke())
        val pixels = IntArray(128 * 64)
        assertTrue(Core.readLayer(0, pixels))
        assertTrue(pixels.any { it != 0 })
        assertTrue(Core.undo())
        return pixels
    }

    @Test fun replacingThePrimaryTipHonorsGeometryApplicationAndCurrentStrokeSettings() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        val name = "b)_Basic-6_Details.kpp"
        assertNotNull(Core.loadKritaPreset(name))
        val original = assertNotNull(Core.presetDynamics())
        assertContains(original.lines(), "@Tip=plain_rake.png")
        val auto = "mask=-1\n@Tip=auto"
        assertTrue(Core.setPresetDynamics(auto))
        val round = draw()
        for (edit in listOf(
            "TipShape=1", "TipRatio=0.5", "TipMask=1", "TipMask=2", "TipFade=0.5", "TipSoftness=0.5",
            "TipAntiAlias=0", "TipSharpness=0.7", "TipSpikes=5\n@TipRatio=0.5",
        )) {
            assertTrue(Core.setPresetDynamics("$auto\n@$edit"))
            assertFalse(round.contentEquals(draw()), edit)
        }
        val bitmap = "mask=-1\n@Tip=3_rake.png"
        assertTrue(Core.setPresetDynamics(bitmap))
        val rake = draw()
        assertFalse(rake.contentEquals(round))
        val rotated = draw(angle = 90f)
        assertFalse(rake.contentEquals(rotated))
        assertTrue(Core.setPresetDynamics("$bitmap\n@TipRotation=135"))
        assertContentEquals(rotated, draw(angle = -45f))
        assertTrue(Core.setPresetDynamics("$bitmap\n@TipJitter=0.7"))
        assertFalse(rake.contentEquals(draw()))
        assertTrue(Core.setPresetDynamics(bitmap))
        assertFalse(rake.contentEquals(draw(spacing = 1.2f)))
        assertTrue(draw(size = 19f).count { it != 0 } < rake.count { it != 0 })
        for (bad in listOf(
            "Tip=../3_rake.png", "Tip=missing.gih", "TipSpikes=21", "TipRatio=0", "TipSoftness=NaN",
            "TipAntiAlias=true", "TipFlipY=0.5", "TipApplication=4", "TipSharpnessSoftness=120",
        )) {
            assertFalse(Core.setPresetDynamics("mask=-1\n@$bad"), bad)
        }
        assertContentEquals(rake, draw())
        val modes = (0..3).map { mode ->
            assertTrue(Core.setPresetDynamics("$bitmap\n@TipApplication=$mode"))
            draw().contentHashCode()
        }
        assertEquals(4, modes.distinct().size)
        // This factory preset omits the default LightnessStrength sensor. At full pressure,
        // a curve ending at .25 must give the same color as a constant 25% lightness strength.
        assertTrue(original.lines().any { it.startsWith("LightnessStrength|") })
        val map = "$bitmap\n@TipApplication=2"
        assertTrue(Core.setPresetDynamics("$map\nLightnessStrength|1|pressure|1|0,0;1,0.25;"))
        val curved = draw()
        assertNotEquals(modes[2], curved.contentHashCode())
        assertTrue(Core.setPresetDynamics("$map\n@TipLightness=0.25"))
        assertContentEquals(curved, draw())
        val both = "mask=1\n@Tip=3_rake.png\n@TipFlipX=1\n@MaskTip=3_eroded.gih\n@MaskFlipY=1"
        assertTrue(Core.setPresetDynamics(both))
        assertNotNull(Core.renderPresetPreview(name, floatArrayOf(), both))
        assertEquals(original, Core.presetDynamics())
        assertFalse(Core.info().canUndo)
    }

    @Test fun replacingTheSecondaryTipChangesCoverageAndRejectsDamagedOverridesAtomically() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        val name = "b)_Basic-6_Details.kpp"
        assertNotNull(Core.loadKritaPreset(name))
        val original = assertNotNull(Core.presetDynamics())
        assertContains(original.lines(), "@MaskTip=auto")
        val base = "mask=1\n@MaskMode=multiply\n@MaskRatio=0.8\n@MaskSpacing=0.2"
        assertTrue(Core.setPresetDynamics("$base\n@MaskShape=1\n@MaskFade=1"))
        val square = draw()
        assertTrue(Core.setPresetDynamics("$base\n@MaskTip=3_rake.png"))
        val rake = draw()
        assertFalse(square.contentEquals(rake))
        for (bad in listOf(
            "MaskTip=../3_rake.png", "MaskTip=absent.gbr", "MaskTip=ink.jpg", "MaskShape=2",
            "MaskFade=NaN", "MaskFlipX=-1", "MaskFlipY=2", "MaskAxisX=true",
        )) {
            assertFalse(Core.setPresetDynamics("$base\n@$bad"), bad)
        }
        assertContentEquals(rake, draw())
        for (tip in listOf("A_Angular_church.gbr", "3_eroded.gih", "leaves-scattered.svg")) {
            val config = "$base\n@MaskTip=$tip\n@MaskFlipX=1\n@MaskFlipY=1\n@MaskScatter=0.1\n@MaskAxisX=0"
            assertTrue(Core.setPresetDynamics(config), tip)
            assertNotNull(Core.renderPresetPreview(name, floatArrayOf(), config), tip)
        }
        // Both directions must work after warming the pool's basename and checksum aliases.
        for (tip in listOf(
            "oil_knife.gbr", "oil_knife.png", "oil_knife.gbr", "oil_bristle.gbr", "oil_bristle.png",
            "U_Circle_shape_5.gbr", "bokey_circle.gbr", "chisel_soft.png", "plain_rake.png", "chisel_soft.png",
        )) {
            val config = "$base\n@MaskTip=$tip"
            assertTrue(Core.setPresetDynamics(config), tip)
            assertNotNull(Core.renderPresetPreview(name, floatArrayOf(), config), tip)
        }
        assertEquals(original, Core.presetDynamics())
        assertTrue(Core.setPresetDynamics(""))
        assertFalse(Core.info().canUndo)
    }
}
