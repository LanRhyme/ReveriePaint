// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.kpp.KppHelper
import com.reverie.paint.document.kpp.KppSensors
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.document.kpp.PngChunks
import com.reverie.paint.model.decodeBrushPipe
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampMotionCurve
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.withMotionCurve
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.test.*

class DesktopStampKppTest {
    private val preview = PngChunks.encodeImage(1, 1, 0, byteArrayOf(127))
    private val primary = PngChunks.encodeImage(4, 2, 6, ByteArray(32) { if (it % 4 == 3) -1 else 0 })
    private val paper = PngChunks.encodeImage(2, 1, 0, byteArrayOf(0, -1))
    private val resources = mapOf(
        "brushes/main.png" to primary, "brushes/weft.png" to primary, "patterns/paper.png" to paper,
    )
    private val plain = StudioStamp(
        "local-id", """细线 & "墨" <1>""", ImageBitmap(1, 1), 4, 2, spacing = .24f, angle = -30f,
    )
    private val preset = StampPreset(96f, .625f, .75f, .25f, 1f, .5f)

    private fun xml(stamp: StudioStamp) = assertNotNull(
        KppHelper.readPresetXml(stampKpp(stamp, "main.png", preview, resources), stripEmbeddedResources = true),
    )

    @Test fun androidReadsTheRealFileTipAndQtSeesBothTextChunksBeforeImageData() {
        val output = stampKpp(plain.copy(preset = preset), "main.png", preview, resources)
        val types = PngChunks.chunks(output).map { it.type }.toList()
        assertEquals(listOf("IHDR", "tEXt", "iTXt", "IDAT", "IEND"), types)
        assertEquals("2.2", PngChunks.readText(output, "version")?.decodeToString())
        assertEquals("main.png", KppHelper.extractTipAssetFilename(output))
        val xml = assertNotNull(KppHelper.readPresetXml(output))
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        assertEquals(plain.name, doc.documentElement.getAttribute("name"))
        assertFalse(xml.contains(plain.id))
        assertEquals("paintbrush", KppXml.paintOpId(xml))
        assertEquals("main.png", KppXml.get(xml, "requiredBrushFilesList"))
        assertEquals("png_brush", KppXml.brushAttr(xml, "type"))
        assertEquals("4", KppXml.brushAttr(xml, "width"))
        assertEquals("2", KppXml.brushAttr(xml, "height"))
        assertEquals(96.0, KppXml.getDouble(xml, "paintopSize"))
        assertEquals(24.0, KppXml.brushAttr(xml, "scale")?.toDouble())
        assertEquals(-PI / 6, KppXml.brushAttr(xml, "angle")!!.toDouble(), 1e-8)
        assertEquals(.24f, KppXml.brushAttr(xml, "spacing")?.toFloat())
        assertEquals(.625, KppSensors.readStrength(xml, "Opacity", 0.0))
        assertEquals(.75, KppSensors.readStrength(xml, "Flow", 0.0))
        assertFalse(KppSensors.useCurve(xml, "Opacity"))
        assertEquals("0,0.5;1,1;", KppSensors.sensorCurve(KppSensors.sensorXml(xml, "Flow"), "pressure"))
    }

    @Test fun compositeAndEraserUseTheSameFieldsThatAndroidReadsEvenWhenBothAreSet() {
        val op = preset.copy(composite = LayerBlend.Multiply)
        for (settings in listOf(op, op.copy(eraser = true), preset.copy(eraser = true))) {
            val kpp = stampKpp(plain.copy(preset = settings), "main.png", preview, resources)
            val params = assertNotNull(DesktopKppPreset.read(kpp, KppReadBudget())).params
            assertEquals(settings.composite.id, params.compositeOp)
            assertEquals(settings.eraser, params.eraserMode)
        }
        assertEquals(LayerBlend.Difference, stampComposite("difference"))
        assertEquals(LayerBlend.Normal, stampComposite("copy"))
        assertEquals(LayerBlend.Normal, stampComposite("unsafe"))
        assertEquals(LayerBlend.Normal, stampComposite("erase"))
        assertFalse(preset.copy(composite = LayerBlend.Erase).valid)
    }

    @Test fun pressureAndJitterRemainIndependentAndColorMixUsesForegroundWeight() {
        val variation = StampVariation(
            roundnessMinimum = .5f, sizeJitter = .125f, angleJitter = .2f, roundnessJitter = .3f,
            opacityJitter = .5f, flowJitter = .25f, scatterCount = 3, scatterPressure = true,
            followDirection = true, flipXJitter = true, color = StampColor(.25f, .5f, .75f, .25f, true),
        )
        val stamp = plain.copy(scatter = .5f, scatterBothAxes = false, preset = preset.copy(variation = variation))
        val xml = xml(stamp)
        val size = KppSensors.effectiveSensorXml(xml, "Size")
        assertEquals(listOf("pressure", "fuzzy"), KppSensors.sensorIds(size))
        assertEquals("0,0.25;1,1;", KppSensors.sensorCurve(size, "pressure"))
        assertEquals("0,0.875;1,1;", KppSensors.sensorCurve(size, "fuzzy"))
        assertFalse(KppXml.getBool(xml, "SizeUseSameCurve", true))
        assertEquals(0, KppXml.getInt(xml, "SizecurveMode"))
        fun ids(key: String) = KppSensors.sensorIds(KppSensors.sensorXml(xml, key))
        assertEquals(listOf("fuzzy"), ids("Opacity"))
        assertEquals(listOf("pressure", "fuzzy"), ids("Flow"))
        assertEquals(listOf("pressure", "fuzzy"), ids("Ratio"))
        assertEquals(listOf("drawingangle", "fuzzy"), ids("Rotation"))
        assertEquals(.2f, KppSensors.readStrength(xml, "Rotation", 0.0).toFloat())
        assertEquals(listOf("fuzzy", "pressure"), ids("Scatter"))
        assertEquals(.08, KppXml.brushAttr(xml, "spacing")!!.toDouble(), 1e-6)
        assertFalse(KppXml.getBool(xml, "Scattering/AxisX", true))
        assertTrue(KppXml.getBool(xml, "HorizontalMirrorEnabled", false))
        assertEquals(.25, KppSensors.readStrength(xml, "h", 0.0))
        assertEquals(.5, KppSensors.readStrength(xml, "s", 0.0))
        assertEquals(.75, KppSensors.readStrength(xml, "v", 0.0))
        assertEquals("0,0.75;1,1;", KppSensors.sensorCurve(KppSensors.sensorXml(xml, "Mix"), "pressure"))
        val random = variation.copy(color = variation.color.copy(pressureMix = false))
        val mixed = xml(plain.copy(preset = preset.copy(variation = random)))
        assertTrue(KppSensors.useCurve(mixed, "Mix"))
        assertEquals("0,0.75;1,1;", KppSensors.sensorCurve(KppSensors.sensorXml(mixed, "Mix"), "fuzzy"))
    }

    @Test fun penSensorsShareAnOptionWithPressureAndJitterInTheExportedKpp() {
        val knots = listOf(CurvePoint(0f, 1f), CurvePoint(.6f, .1f), CurvePoint(1f, .3f))
        val tilt = StampAxisChannel.entries.associateWith { channel ->
            val sensor = when (channel) {
                StampAxisChannel.Flow -> BrushSensor.TILT_X
                StampAxisChannel.Ratio -> BrushSensor.TILT_Y
                else -> channel.tiltSensors.first()
            }
            val strength = if (channel == StampAxisChannel.Rotation) .7f else 1f
            DynamicOptionConfig(channel.name, true, sensor.id, knots, strength)
        }
        val tip = preset.copy(tilt = tilt, variation = StampVariation(sizeJitter = .25f))
        val bytes = stampKpp(plain.copy(preset = tip), "main.png", preview, resources)
        val xml = assertNotNull(KppHelper.readPresetXml(bytes))
        val size = KppSensors.sensorXml(xml, "Size")
        assertEquals(listOf("pressure", "declination", "fuzzy"), KppSensors.sensorIds(size))
        assertFalse(KppXml.getBool(xml, "SizeUseSameCurve", true))
        assertEquals(listOf("ascension"), KppSensors.sensorIds(KppSensors.sensorXml(xml, "Rotation")))
        val mask = ImportedTip("Test", 4, 2, ByteArray(8) { -1 })
        fun imported(kpp: ByteArray): StampPreset {
            val source = assertNotNull(DesktopKppPreset.read(kpp, KppReadBudget()))
            return assertNotNull(source.stamp(mask, 4, "", "").preset)
        }
        val result = imported(bytes)
        assertEquals(tilt, result.tilt)
        val channel = StampAxisChannel.Rotation
        val rotation = tilt.getValue(channel).copy(sensorId = BrushSensor.ROTATION.id)
        val spinning = tip.copy(tilt = tilt + (channel to rotation))
        val converted = stampKpp(plain.copy(preset = spinning), "main.png", preview, resources)
        assertEquals(spinning.tilt, imported(converted).tilt)
        assertEquals(.25f, result.sizeMinimum)
        assertEquals(.25f, result.variation.sizeJitter)
        assertEquals(0f, result.variation.angleJitter)
        val shared = KppXml.set(KppXml.set(xml, "SizeUseSameCurve", "true"), "SizecommonCurve", "0,0.2;1,1;")
        val edited = imported(KppHelper.replacePresetXml(bytes, shared))
        assertEquals(.2f, edited.tilt.getValue(StampAxisChannel.Size).evaluate(0f))
        assertEquals(.2f, edited.sizeMinimum)
        assertEquals(.8f, edited.variation.sizeJitter)
    }

    @Test fun kppPreservesMixedMotionTimingAndUsesOnlyTheActiveSensors() {
        val knots = listOf(CurvePoint(0f, .8f), CurvePoint(.6f, .4f), CurvePoint(1f, .1f))
        var tip = preset
        for (channel in StampAxisChannel.entries) {
            for (sensor in StampMotionCurve.sensors) {
                val option = DynamicOptionConfig(
                    channel.name, channel != StampAxisChannel.Flow, sensor.id, knots,
                    if (channel == StampAxisChannel.Rotation) .375f else 1f,
                )
                val item = StampMotionCurve(channel, option)
                val curve = if (item.hasSpan) item.copy(span = 126 + item.sensorIndex, periodic = true) else item
                tip = tip.withMotionCurve(curve)
            }
        }
        val bytes = stampKpp(plain.copy(preset = tip), "main.png", preview, resources)
        val xml = assertNotNull(KppHelper.readPresetXml(bytes))
        val size = KppSensors.sensorXml(xml, "Size")
        assertEquals(listOf("pressure", "speed", "fade", "distance", "time", "fuzzystroke"), KppSensors.sensorIds(size))
        assertEquals(KppSensors.Span(129, true), KppSensors.span(size, "time", 30))
        assertEquals(KppSensors.Span(128, true), KppSensors.span(size, "distance", 30))
        assertEquals(listOf("pressure"), KppSensors.sensorIds(KppSensors.sensorXml(xml, "Flow")))
        assertEquals(.375, KppSensors.readStrength(xml, "Rotation", 0.0))
        val source = assertNotNull(DesktopKppPreset.read(bytes, KppReadBudget()))
        val mask = ImportedTip("Test", 4, 2, ByteArray(8) { -1 })
        val imported = assertNotNull(source.stamp(mask, 4, "", "").preset)
        assertEquals(tip.motion.filter { it.option.enabled }, imported.motion)
        assertEquals(tip.sizeMinimum, imported.sizeMinimum)
    }

    @Test fun textureAndMaskHaveIndependentArchiveReferencesAndPressureControls() {
        val surface = RasterSurface(
            texture = true, pattern = "paper.png", scale = 2f, strength = .75f, invert = true,
            textureMinimum = .25f, textureMode = 2, textureSoft = true, brightness = -.5f, contrast = 1.5f,
            masking = true, maskTip = "weft.png", ratio = .5f, spacing = .2f, angle = 90f, blend = "darken",
            scatter = .25f, scatterBothAxes = false, flipY = true,
        )
        val xml = xml(plain.copy(preset = preset.copy(surface = surface)))
        val mask = assertNotNull(KppXml.get(xml, KppXml.MASK_BRUSH_DEF))
        assertEquals("main.png", KppHelper.mainTipFilename(xml))
        assertEquals("weft.png", KppXml.tagAttr(mask, "Brush", "filename"))
        assertEquals(PI / 2, KppXml.tagAttr(mask, "Brush", "angle")!!.toDouble(), 1e-8)
        assertEquals(.5, KppXml.getDouble(xml, "MaskingBrush/MasterSizeCoeff"))
        assertEquals("darken", KppXml.get(xml, "MaskingBrush/MaskingCompositeOp"))
        assertTrue(KppXml.getBool(xml, "MaskingBrush/Preset/VerticalMirrorEnabled", false))
        assertFalse(KppXml.getBool(xml, "MaskingBrush/Preset/Scattering/AxisX", true))
        assertEquals("paper.png", KppXml.get(xml, "Texture/Pattern/PatternFileName"))
        val md5 = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(paper))
        assertEquals(md5, KppXml.get(xml, "Texture/Pattern/PatternMD5Sum"))
        assertFalse(xml.contains("""name="Texture/Pattern/PatternMD5"><![CDATA[]]>"""))
        assertEquals(2, KppXml.getInt(xml, "Texture/Pattern/TexturingMode"))
        assertEquals(.75, KppSensors.readStrength(xml, "Texture/Strength/", 0.0))
        val driver = KppSensors.sensorXml(xml, "Texture/Strength/")
        assertEquals("0,0.25;1,1;", KppSensors.sensorCurve(driver, "pressure"))
        val off = surface.copy(masking = false, texture = false)
        val disabled = xml(plain.copy(preset = preset.copy(surface = off)))
        assertFalse(KppXml.getBool(disabled, "MaskingBrush/Enabled", true))
        assertFalse(KppXml.getBool(disabled, "Texture/Pattern/Enabled", true))
        assertEquals("paper.png", KppXml.get(disabled, "Texture/Pattern/PatternFileName"))
    }

    @Test fun generatedMaskAndPlainTipDoNotNeedInventedExternalFiles() {
        val surface = RasterSurface(masking = true, shape = 1, ratio = .5f, fade = .75f)
        val xml = xml(plain.copy(preset = preset.copy(surface = surface)))
        val mask = assertNotNull(KppXml.get(xml, KppXml.MASK_BRUSH_DEF))
        assertEquals("auto_brush", KppXml.tagAttr(mask, "Brush", "type"))
        assertEquals("rect", KppXml.tagAttr(mask, "MaskGenerator", "type"))
        assertEquals("48.0", KppXml.tagAttr(mask, "MaskGenerator", "diameter"))
        assertEquals("0.75", KppXml.tagAttr(mask, "MaskGenerator", "hfade"))
        val inherited = xml(plain)
        assertNull(KppXml.get(inherited, KppXml.MASK_BRUSH_DEF))
        assertEquals(1.0, KppXml.brushAttr(inherited, "scale")?.toDouble())
        assertEquals("0,0.15;1,1;", KppSensors.sensorCurve(KppSensors.sensorXml(inherited, "Size"), "pressure"))
        assertFalse(KppSensors.useCurve(inherited, "Flow"))
    }

    @Test fun pipeUsesTheGimpBrushFactoryAndTheOriginalArchiveName() {
        val name = "frames.gih"
        val surface = RasterSurface(masking = true, maskTip = name)
        val stamp = plain.copy(preset = preset.copy(surface = surface))
        val pipe = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { out ->
                out.writeBytes("Two nibs\n2 ncells:2 cellwidth:2 cellheight:1 dim:1 rank0:2 sel0:incremental\n")
                for (frame in listOf(byteArrayOf(0, -1), byteArrayOf(80, 0))) {
                    for (word in listOf(30, 2, 2, 1, 1, 0x47494d50, 25)) out.writeInt(word)
                    out.write(byteArrayOf(65, 0))
                    out.write(frame)
                }
            }
        }.toByteArray()
        assertEquals(2, decodeBrushPipe(pipe)?.frames)
        val assets = resources + ("brushes/$name" to pipe)
        val output = stampKpp(stamp, "main.png", preview, assets)
        val xml = assertNotNull(KppHelper.readPresetXml(output))
        val mask = assertNotNull(KppXml.get(xml, KppXml.MASK_BRUSH_DEF))
        assertEquals("gbr_brush", KppXml.tagAttr(mask, "Brush", "type"))
        assertEquals(name, KppXml.tagAttr(mask, "Brush", "filename"))
    }

    @Test fun constantZeroOpacityAndFlowDoNotReenableDefaultPressureCurves() {
        val xml = xml(plain.copy(preset = StampPreset(1f, 0f, 0f, 1f, 1f, 1f)))
        for (option in listOf("Size", "Opacity", "Flow")) {
            assertFalse(KppSensors.useCurve(xml, option))
            assertNull(KppSensors.sensorXml(xml, option))
        }
        assertEquals(0.0, KppSensors.readStrength(xml, "Opacity", 1.0))
        assertEquals(0.0, KppSensors.readStrength(xml, "Flow", 1.0))
        assertFalse(KppSensors.hasActivePressureSensor(xml))
    }

    @Test fun missingAndUnsafeReferencesAndPreexistingMetadataAreRejected() {
        val surface = RasterSurface(texture = true, pattern = "missing.png")
        val stamp = plain.copy(preset = preset.copy(surface = surface))
        assertFailsWith<FileFailure> { stampKpp(stamp, "main.png", preview, resources) }
        val unsafe = "../main.png"
        assertFailsWith<FileFailure> { stampKpp(plain, unsafe, preview, resources + ("brushes/$unsafe" to primary)) }
        val prior = KppHelper.replacePresetXml(preview, "<Preset/>")
        assertFailsWith<FileFailure> { stampKpp(plain, "main.png", prior, resources) }
        assertFailsWith<FileFailure> { stampKpp(plain, "main.png", preview.copyOf(16), resources) }
    }
}
