// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.*
import com.reverie.paint.studio.*
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.json.JSONObject

class DesktopBundledStampsTest {
    private val root = createTempDirectory("bundled-stamps-").toFile()
    private val bundle = DesktopStampBundle(DesktopBrushAssets(root), DesktopStampStore(root))
    private val file = root.resolve("Factory.revquill")
    private val catalog = BrushCatalog()

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    /** Only asset names are rewritten to their content hashes. */
    private fun StudioStamp.normalized(): DesktopTipSettings {
        val settings = assertNotNull(preset)
        val surface = settings.surface?.bindAssets { _, _ -> "asset" }
        return tipSettings().copy(preset = settings.copy(surface = surface))
    }

    @Test fun theFullLibraryIsIndependentOfTheCustomQuotaAndCanBeExportedInOnePass() {
        if (bundledKrita) return
        assertFalse(Core.hasKritaBrushes())
        val names = DesktopBundledStamps.names
        assertTrue(names.size > StudioStamps.MAX_STAMPS)
        assertEquals(names.distinct().sorted(), names)
        assertNull(DesktopBundledStamps.load(catalog, "../" + names.first()))
        val all = names.map { id ->
            val loaded = assertNotNull(DesktopBundledStamps.load(catalog, id), id)
            val stamp = loaded.stamp
            assertEquals(stamp.width * stamp.height, loaded.mask.size, id)
            assertTrue(loaded.mask.any { it != 0.toByte() }, id)
            val preset = assertNotNull(stamp.preset, id)
            assertTrue(preset.valid, id)
            preset.surface?.let {
                if (it.maskTip.isNotEmpty()) assertContains(DesktopNativeLibrary.maskTips, it.maskTip, id)
                if (it.pattern.isNotEmpty()) assertContains(DesktopNativeLibrary.patterns, it.pattern, id)
            }
            PortableBrush(BrushCopy(stamp.name, id), null, catalog.group(id))
        }
        bundle.writePresets(file, BrushBundleDetails("Factory"), BrushTransfer(all))
        val book = bundle.inspect(listOf(file), StudioStamps.MAX_STAMPS)
        assertEquals(names.size, book.choices.size)
        assertTrue(book.needsPicker)
        for (subset in names.indices.chunked(StudioStamps.MAX_STAMPS)) {
            val stage = book.prepare(subset.toSet())
            assertEquals(0, stage.approximate)
            assertEquals(0, stage.skipped)
            assertEquals(subset.size, stage.batch.entries.size)
            for ((index, stamp) in subset.zip(stage.batch.entries)) {
                val id = names[index]
                val original = assertNotNull(DesktopBundledStamps.load(catalog, id))
                assertContentEquals(original.mask, stage.batch.masks.getValue(stamp.id), id)
                assertEquals(original.stamp.normalized(), stamp.normalized(), id)
            }
        }
        assertFalse(root.resolve("tips.dat").exists())
    }

    @Test fun curveBrushPresetsDoNotNeedBrushDefinitionsOrExternalTipImages() {
        if (bundledKrita) return
        for ((name, expected) in mapOf(
            "Curve_curvy" to StampCurveBrush(30, true, false, .2f),
            "Curve_ink" to StampCurveBrush(10, true, true),
            "Curve_recurvy" to StampCurveBrush(30, false, false, .2f),
            "Curve_smooth" to StampCurveBrush(10, false, true),
            "v)_Sketching-3_Leaky" to StampCurveBrush(12, true, true),
        )) {
            val tip = assertNotNull(DesktopBundledStamps.read("$name.kpp")?.preset, name)
            assertEquals(expected, tip.curveBrush, name)
            assertEquals(if (name.endsWith("Leaky")) 4f else 1f, tip.diameter, name)
            assertEquals(if (name == "Curve_smooth") .4f else 1f, tip.opacity, name)
            assertNull(tip.sketch)
            assertTrue(tip.valid)
        }
    }

    @Test fun bundledHatchingUsesAllEightFactoryPatternsAndTheirActiveControls() {
        if (bundledKrita) return
        val pitches = mapOf(
            "Hatch_crispy" to 16.8f, "Hatch_cross_regular" to 12f, "Hatch_cross_small" to 6f,
            "Hatch_diag_S" to 6f, "Hatch_diag_fat" to 18f, "Hatch_moire" to 6.1f,
            "Hatch_noisy" to 4.9f, "y)_Screentone_Moire" to 18f,
        )
        for ((name, pitch) in pitches) {
            val preset = assertNotNull(DesktopBundledStamps.read("$name.kpp")?.preset, name)
            val hatch = assertNotNull(preset.hatching, name)
            assertEquals(pitch, hatch.separation, name)
            val style = when {
                name.startsWith("Hatch_cross") -> HatchStyle.Perpendicular
                name.startsWith("Hatch_diag") -> HatchStyle.Parallel
                else -> HatchStyle.Moire
            }
            assertEquals(style, hatch.style, name)
            assertEquals(style == HatchStyle.Moire, hatch.randomCross, name)
            val width = name == "Hatch_crispy" || name == "Hatch_cross_regular"
            assertEquals(width, preset.curves[StampChannel.Thickness]?.enabled == true, name)
            assertEquals(name == "Hatch_crispy", preset.curves[StampChannel.Crosshatching]?.enabled == true, name)
            assertNull(preset.tangent)
            assertNull(preset.sketch)
        }
    }

    @Test fun bundledSketchBrushesKeepTheirWidthsConnectionsAndPressureInputs() {
        if (bundledKrita) return
        val widths = mapOf(
            "Sketch" to 1, "Sketch_chrome" to 1, "Sketch_fur" to 1, "Sketch_ink_big" to 8,
            "Sketch_ink_small" to 1, "Sketch_line" to 3, "Sketch_shade" to 1, "Sketch_shade_wash" to 3,
            "Sketch_speedpaint" to 10, "Sketch_speedpaint_shade" to 10, "Sketch_wires" to 2,
            "v)_Sketching-1_Chrome_Thin" to 1, "v)_Sketching-2_Chrome_Large" to 4,
        )
        for ((name, width) in widths) {
            val brush = assertNotNull(DesktopBundledStamps.read("$name.kpp")?.preset, name)
            val sketch = assertNotNull(brush.sketch, name)
            assertEquals(width, sketch.lineWidth, name)
            assertEquals(name != "Sketch_fur", sketch.magnetify, name)
            assertEquals(name == "Sketch_line", brush.curves[StampChannel.LineWidth]?.enabled == true, name)
            assertEquals(name == "Sketch_chrome" || name.contains("Chrome_Thin"), sketch.randomRGB, name)
            assertTrue(sketch.makeConnection, name)
            assertNull(brush.smudge)
            assertNull(brush.tangent)
        }
    }

    @Test fun bundledTangentBrushesKeepTheirNormalSourceAndChannelMapping() {
        if (bundledKrita) return
        val names = listOf(
            "Tangent_normal_basic", "Tangent_normal_drawing_angle", "Tangent_normal_hairy",
            "Tangent_normal_pixel", "Tangent_normal_y_inverted", "w)_Texture_Normal_Map",
        )
        for (name in names) {
            val preset = assertNotNull(DesktopBundledStamps.read("$name.kpp")?.preset, name)
            val expected = when (name) {
                "Tangent_normal_drawing_angle" -> StampTangent(StampTangent.Source.Drawing)
                "Tangent_normal_y_inverted" -> StampTangent(green = 3)
                else -> StampTangent()
            }
            assertEquals(expected, preset.tangent, name)
            assertNull(preset.smudge)
            assertEquals(StampColor.None, preset.variation.color)
        }
    }

    @Test fun bundledInkAndWatercolorMotionPreservesPeriodsAndOtherInputs() {
        if (bundledKrita) return
        fun read(name: String) = assertNotNull(DesktopBundledStamps.read("$name.kpp")?.preset)
        val precision = read("d)_Ink-1_Precision")
        assertEquals(1f, precision.sizeMinimum)
        assertEquals(BrushSensor.SPEED.id, precision.motion.single().option.sensorId)
        assertEquals(.526104f, precision.motion.single().option.evaluate(1f))
        assertTrue(precision.needsClock)
        val fine = read("d)_Ink-2_Fineliner")
        assertEquals(.753769f, fine.sizeMinimum)
        assertEquals(0f, fine.motion.single().option.evaluate(1f))
        val wash = read("j)_WaterC_Basic_Round-Grunge")
        val size = wash.motion.single { it.channel == StampAxisChannel.Size }
        assertEquals(BrushSensor.TIME.id, size.option.sensorId)
        assertTrue(size.periodic)
        assertEquals(720, size.span)
        val alpha = wash.motion.single { it.channel == StampAxisChannel.Opacity }
        assertFalse(alpha.periodic)
        assertEquals(100, alpha.span)
        assertEquals(169, read("j)_WaterC_Basic_Round-Grain").motion.single().span)
        val flat = read("j)_WaterC_Flat_Big-Grain_Tilt")
        assertEquals(204, flat.motion.single().span)
        assertEquals(StampAxisChannel.Flow, flat.motion.single().channel)
        assertFalse(flat.needsClock)
        val blobs = read("j)_WaterC_Special_Blobs").motion.single()
        assertEquals(StampAxisChannel.Rotation, blobs.channel)
        assertEquals(BrushSensor.FUZZY_STROKE.id, blobs.option.sensorId)
    }

    @Test fun bundledDryAndWetBrushesKeepTheirOriginalPenSensors() {
        if (bundledKrita) return
        fun read(name: String) = assertNotNull(DesktopBundledStamps.read("$name.kpp")?.preset)
        val block = read("Block_tilt")
        val size = block.tilt.getValue(StampAxisChannel.Size)
        assertEquals(BrushSensor.TILT_ELEVATION.id, size.sensorId)
        assertEquals(1f, size.evaluate(0f))
        assertEquals(0f, size.evaluate(1f))
        val pencil = read("Pencil_tilt")
        val sensors = setOf(StampAxisChannel.Size, StampAxisChannel.Opacity, StampAxisChannel.Rotation)
        assertEquals(sensors, pencil.tilt.keys)
        assertTrue(pencil.opacityMinimum < 1f)
        val chisel = read("e)_Marker_Chisel_Smooth")
        assertEquals(.126697f, chisel.tilt.getValue(StampAxisChannel.Size).points.first().x)
        assertEquals(3, chisel.tilt.getValue(StampAxisChannel.Ratio).points.size)
        val wet = read("Smudge_block_tilt")
        assertNotNull(wet.smudge)
        for (tip in listOf(block, pencil, chisel, wet)) {
            assertEquals(BrushSensor.TILT_DIRECTION.id, tip.tilt.getValue(StampAxisChannel.Rotation).sensorId)
            assertEquals(0f, tip.variation.angleJitter)
        }
    }

    @Test fun roundMarkersPreserveTheirDabDiameterAndUseTheSameBoundedMaskAtAnySize() {
        if (bundledKrita) return
        val expected = mapOf(
            "Quick_circle_huge" to 750f, "Quick_circle_big" to 250f,
            "Quick_circle_layout" to 50f, "b)_Basic-1" to 40f,
        )
        for ((name, size) in expected) {
            val source = assertNotNull(DesktopBundledStamps.read("$name.kpp"))
            val preset = assertNotNull(source.preset)
            assertEquals(size, preset.diameter)
            assertEquals(if (name == "Quick_circle_layout") .2f else 1f, preset.opacity)
            assertEquals(if (name == "b)_Basic-1") 1f else 0f, preset.sizeMinimum)
            val spacing = if (name == "Quick_circle_layout") 1f / kotlin.math.sqrt(size) else .1f
            assertEquals(spacing, source.tip.spacing, 1e-6f)
            assertEquals(512 to 512, source.tip.width to source.tip.height)
            assertEquals(0, source.tip.mask.first().toInt())
            assertEquals(-1, source.tip.mask[256 * 512 + 256].toInt())
        }
    }

    @Test fun hugeMarkerPaintsAtItsDocumentSizeAndUsesItsPressureCurveOnASmallCanvas() {
        if (bundledKrita) return
        val source = assertNotNull(DesktopBundledStamps.read("Quick_circle_huge.kpp"))
        val preset = assertNotNull(source.preset)
        val tip = source.tip
        assertTrue(Core.newDocument(1000, 16, 0))
        try {
            // Reference radii for the natural spline through (0,0), (.243523,.502183), (1,1).
            for ((pressure, radius) in listOf(1f to 375, .5f to 308, .25f to 192, .125f to 103)) {
                assertTrue(Core.beginStampStroke(
                    500f, 8f, pressure, -1, preset.diameter, tip.width, tip.height, tip.mask, tip.spacing,
                    0f, false, floatArrayOf(), sizeMinimum = preset.sizeMinimum, opacityMinimum = preset.opacityMinimum,
                    flowMinimum = preset.flowMinimum, variation = preset.stampPacket(),
                ))
                assertTrue(Core.endStroke())
                assertEquals(-1, Core.pick(500 + radius - 6, 8))
                assertEquals(0, Core.pick(500 + radius + 6, 8))
                assertTrue(Core.undo())
                assertEquals(0, Core.pick(500, 8))
            }
        } finally {
            Core.closeDocument()
        }
    }

    @Test fun namedCopyCarriesItsOwnDabParametersAttributionAndSliderSlots() {
        if (bundledKrita) return
        assertFalse(Core.hasKritaBrushes())
        val id = assertNotNull(DesktopBundledStamps.initial)
        val credits = BrushCredits("Violet", "1.3", "Pencil", false)
        val copy = BrushCopy("绘画 1", id, credits = credits)
        val slots = BrushSliderSlots(true, mapOf(PresetSlider.FLOW to PresetSlider.FLOW.defaults))
        val options = RasterBrushSettings(.31f, 15f, .23f, false, StampPreset(37f, .45f, .75f, 0f, .4f, .8f))
        val brush = PortableBrush(copy, null, "My tools", slotOverride = slots, raster = options)
        val details = BrushBundleDetails("Travel", "Adobe Valley", "Travel sketches")
        bundle.writePresets(file, details, BrushTransfer(listOf(brush)))
        val content = DesktopBrushArchive.read(file)
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        val key = manifest.keys().asSequence().single()
        assertEquals(slots, readBrushInput(manifest.getJSONObject(key)).sliderSlots)
        val metadata = JSONObject(content.getValue(BrushBundleArchive.CREDITS_PATH).decodeToString())
        assertEquals(credits, readBrushCredits(metadata.getJSONObject("presets").getJSONObject(key)))
        val imported = bundle.inspect(listOf(file), 1).prepare().batch.entries.single()
        assertEquals(copy.name, imported.name)
        val input = DefaultStampInput.copy(useLocalSlots = true, slots = slots.banks)
        val expected = options.copy(preset = options.preset.copy(input = input))
        assertEquals(expected.applyTo(imported).tipSettings(), imported.tipSettings())
    }
}
