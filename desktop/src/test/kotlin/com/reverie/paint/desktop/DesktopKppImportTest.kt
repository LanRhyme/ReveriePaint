// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.kpp.KppHelper
import com.reverie.paint.document.kpp.KppSensors
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.document.kpp.PngChunks
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.*
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.json.JSONObject

class DesktopKppImportTest {
    private val root = createTempDirectory("desktop-kpp-").toFile()
    private val home = root.resolve("library").also { it.mkdirs() }
    private val assets = DesktopBrushAssets(home)
    private val store = DesktopStampStore(home)
    private val bundles = DesktopStampBundle(assets, store)
    private val preview = PngChunks.encodeImage(1, 1, 0, byteArrayOf(42))
    private val primary = PngChunks.encodeImage(2, 2, 0, byteArrayOf(0, -1, 85, -128))
    private val pattern = PngChunks.encodeImage(2, 1, 0, byteArrayOf(-1, 0))
    private val mainPath = "paintoppresets/Ink.kpp"
    private val tipPath = "brushes/主笔尖.png"
    private val auto = KppXml.autoBrushDef(64.0, .8, ratio = .5, useAutoSpacing = true)
    private val bitmap = """<Brush type="png_brush" filename="主笔尖.png" scale="16" angle="0" spacing=".2"/>"""

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun preset(definition: String, engine: String = "paintbrush", embedded: String = ""): String =
        KppXml.setMainBrushDef("""<Preset paintopid="$engine">$embedded</Preset>""", definition)

    private fun kpp(xml: String) = KppHelper.replacePresetXml(preview, xml)

    private fun settings(vararg paths: String, pressure: Boolean = true) = ReverieBrushManifest.encode(
        JSONObject().apply {
            for (path in paths) put(path, JSONObject().put("controls", JSONObject().put("pressureEnabled", pressure)))
        },
    )

    private fun archive(name: String, items: Map<String, ByteArray>): File {
        val file = root.resolve(name)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entry, bytes) in items) {
                zip.putNextEntry(ZipEntry(entry).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    crc = CRC32().apply { update(bytes) }.value
                })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun read(file: File, capacity: Int = 64) = bundles.inspect(listOf(file), capacity)

    private fun error(issue: FileError, action: () -> Unit) {
        assertEquals(issue, assertFailsWith<FileFailure>(block = action).issue)
        assertTrue(home.listFiles().orEmpty().isEmpty())
    }

    @Test fun roundMarkersDoNotNeedBitmapResourcesAndLargeDiametersSurviveAReopen() {
        val rootXml = """<Preset paintopid="roundmarker"></Preset>"""
        val source = KppXml.set(rootXml, "diameter", "2000")
        val withStep = KppXml.set(source, "spacing", ".15")
        val file = root.resolve("Marker.kpp").apply { writeBytes(kpp(withStep)) }
        val catalog = read(file)
        assertEquals(1000, catalog.choices.single().diameter)
        val stage = catalog.prepare()
        assertEquals(1, stage.approximate)
        val item = stage.batch.entries.single()
        assertEquals(.15f, item.spacing)
        val settings = item.tipSettings()
        val preset = assertNotNull(settings.preset)
        assertEquals(1000f, preset.diameter)
        assertFalse(preset.copy(diameter = 1000.01f).valid)
        assertEquals(settings, decodeStampSettings(item.name, settings.encodeSettings()))
        val invalid = KppXml.set(source, "diameter", "NaN")
        error(FileError.DAMAGED) { DesktopKppPreset.read(kpp(invalid), KppReadBudget()) }
    }

    @Test fun allPressureCurvesTravelInKppAsWellAsExactSettingsAndCanBeDisabledGlobally() {
        val variation = StampVariation(sizeJitter = .25f, scatterCount = 1)
        var params = StampPreset(32f, 1f, 1f, 1f, 1f, 1f, variation, RasterSurface())
        for (channel in StampChannel.entries.filter { it.family == StampChannel.Family.Common }) {
            val points = listOf(
                CurvePoint(.01f, 1f), CurvePoint(.243523f, .5f), CurvePoint(.8f, channel.ordinal * .125f),
            )
            params = params.withPressureCurve(channel, DynamicOptionConfig(channel.name, true, points = points))
        }
        val original = StudioStamp(
            "original", "Ink", ImageBitmap(1, 1), 2, 2, spacing = .2f, scatter = .5f, preset = params,
        )
        val images = mapOf("brushes/main.png" to primary)
        val preset = stampKpp(original, "main.png", preview, images)
        val file = archive("Curves.bundle", images + (mainPath to preset))
        val state = StudioState()
        read(file).prepare().commit(assets, store, emptyList())(state)
        val selected = state.stamps.items.single()
        assertEquals(params.curves, selected.preset?.curves)
        assertEquals(params.variation, selected.preset?.variation)
        val restored = StudioStamps()
        val reopened = DesktopStampStore(home).also { it.restore(restored) }
        assertEquals(selected.tipSettings(), restored.items.single().tipSettings())
        val exact = root.resolve("Exact.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), reopened).write(exact, "Exact", restored.items)
        val returned = read(exact).prepare()
        assertEquals(0, returned.approximate)
        assertEquals(selected.tipSettings(), returned.batch.entries.single().tipSettings())
        val content = DesktopBrushArchive.read(exact).toMutableMap()
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        val entry = manifest.getJSONObject(mainPath)
        assertEquals(4, entry.getJSONObject("stamp").getInt("version"))
        entry.getJSONObject("controls").put("pressureEnabled", false)
        content[ReverieBrushManifest.PATH] = ReverieBrushManifest.encode(manifest)
        val fixed = read(archive("Fixed.revquill", content)).prepare().batch.entries.single()
        val stored = assertNotNull(fixed.preset)
        assertFalse(stored.input.pressureEnabled)
        assertEquals(params.curves, stored.curves)
        assertEquals(variation, stored.forStroke().variation)
        assertTrue(stored.forStroke().curves.isEmpty())
        assertEquals(selected.preset, stored.copy(input = DefaultStampInput).forStroke())
    }

    @Test fun curveWidthHistoryAndOpacitySurviveRestartAndStandardKppFallback() {
        // Older Reverie files used the short engine name. Export must still create a standard KPP.
        var xml = """<Preset name="Main" paintopid="curve"></Preset>"""
        for ((key, value) in mapOf(
            "lineWidth" to "7", "strokeHistorySize" to "300", "makeConnection" to "true",
            "smoothing" to "false", "curvesOpacity" to ".62",
        )) xml = KppXml.set(xml, "Curve/$key", value)
        val channels = listOf(StampChannel.LineWidth, StampChannel.CurvesOpacity)
        for ((i, channel) in channels.withIndex()) {
            val key = channel.kppKey
            xml = KppSensors.writeStrength(xml, key, .25 * (i + 1), true)
            xml = KppXml.set(xml, "${key}UseCurve", "true")
            xml = KppSensors.writeSensor(xml, key, KppSensors.single("pressure", "0,1;0.4,0.25;1,0;"))
        }
        val state = StudioState()
        val file = archive("Curve.zip", mapOf(mainPath to kpp(xml)))
        read(file).prepare().commit(assets, store, emptyList())(state)
        val tip = state.stamps.items.single()
        val brush = StampCurveBrush(300, true, false, .62f, .25f, .5f)
        assertEquals(brush, tip.preset?.curveBrush)
        assertEquals(7f, tip.preset?.diameter)
        val curves = channels.associateWith { tip.preset?.curves?.get(it) }
        for (curve in curves.values) assertEquals(CurvePoint(.4f, .25f), assertNotNull(curve).points[1])
        val reopened = StudioStamps()
        val disk = DesktopStampStore(home).also { it.restore(reopened) }
        assertEquals(tip.tipSettings(), reopened.items.single().tipSettings())
        val exact = root.resolve("Curve.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), disk).write(exact, "Curve", reopened.items)
        assertEquals(tip.tipSettings(), read(exact).prepare().batch.entries.single().tipSettings())
        val contents = DesktopBrushArchive.read(exact).toMutableMap()
        val manifest = ReverieBrushManifest.decode(contents.remove(ReverieBrushManifest.PATH)!!)
        val record = manifest.getJSONObject(mainPath).getJSONObject("stamp")
        assertEquals(11, record.getInt("version"))
        assertTrue(record.getString("settings").startsWith(PortableStampRecord.CURVE_BRUSH_PREFIX))
        val fallback = read(archive("Curve.bundle", contents)).prepare().batch.entries.single()
        assertEquals(brush, fallback.preset?.curveBrush)
        assertEquals(7f, fallback.preset?.diameter)
        assertEquals(curves, channels.associateWith { fallback.preset?.curves?.get(it) })
    }

    @Test fun curveBrushRejectsNonIntegralHistoryAndInvalidControls() {
        val xml = """<Preset paintopid="curvebrush"></Preset>"""
        assertEquals(StampCurveBrush(), readKppCurveBrush(xml))
        for ((key, value) in listOf(
            "strokeHistorySize" to "0", "strokeHistorySize" to "300.1", "strokeHistorySize" to "301",
            "curvesOpacity" to "NaN", "curvesOpacity" to "2", "smoothing" to "maybe", "makeConnection" to "2",
        )) error(FileError.DAMAGED) { readKppCurveBrush(KppXml.set(xml, "Curve/$key", value)) }
    }

    @Test fun hatchingSurvivesDiskThePortableRecordAndAStandardKppWithoutItsManifest() {
        var xml = preset(auto, "hatching")
        for ((key, value) in mapOf(
            "angle" to "38", "separation" to "7.2", "thickness" to "4.5", "separationintervals" to "7",
            "origin_x" to "-191", "origin_y" to "38", "bool_nocrosshatching" to "false",
            "bool_plusthenminus" to "true", "bool_opaquebackground" to "true", "bool_subpixelprecision" to "true",
        )) xml = KppXml.set(xml, "Hatching/$key", value)
        val channels = StampChannel.entries.filter { it.family == StampChannel.Family.Hatching }
        for ((i, channel) in channels.withIndex()) {
            val key = channel.kppKey
            xml = KppSensors.writeStrength(xml, key, .25 * (i + 1), true)
            xml = KppXml.set(xml, "${key}UseCurve", "true")
            var sensor = KppSensors.single("pressure", "0,1;0.4,0.25;1,0;")
            if (channel == StampChannel.Crosshatching) sensor = KppSensors.addSensor(sensor, "fuzzy")
            xml = KppSensors.writeSensor(xml, key, sensor)
        }
        val state = StudioState()
        val file = archive("Hatch.zip", mapOf(mainPath to kpp(xml)))
        read(file).prepare().commit(assets, store, emptyList())(state)
        val tip = state.stamps.items.single()
        val hatch = StampHatching(
            38f, 7.2f, 4.5f, -191f, 38f, HatchStyle.PlusFirst, 7, false, true, true, true, .25f, .5f, .75f, 1f,
        )
        assertEquals(hatch, tip.preset?.hatching)
        val curves = channels.associateWith { tip.preset?.curves?.get(it) }
        for (curve in curves.values) assertEquals(CurvePoint(.4f, .25f), assertNotNull(curve).points[1])
        val reopened = StudioStamps()
        val disk = DesktopStampStore(home).also { it.restore(reopened) }
        assertEquals(tip.tipSettings(), reopened.items.single().tipSettings())
        val exact = root.resolve("Hatch.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), disk).write(exact, "Hatch", reopened.items)
        assertEquals(tip.tipSettings(), read(exact).prepare().batch.entries.single().tipSettings())
        val contents = DesktopBrushArchive.read(exact).toMutableMap()
        val manifest = ReverieBrushManifest.decode(contents.remove(ReverieBrushManifest.PATH)!!)
        val record = manifest.getJSONObject(mainPath).getJSONObject("stamp")
        assertEquals(10, record.getInt("version"))
        assertTrue(record.getString("settings").startsWith(PortableStampRecord.HATCH_PREFIX))
        val fallback = read(archive("Hatch.bundle", contents)).prepare().batch.entries.single()
        assertEquals(hatch, fallback.preset?.hatching)
        assertEquals(curves, channels.associateWith { fallback.preset?.curves?.get(it) })
    }

    @Test fun hatchingRejectsDamagedPitchOriginsAndConflictingStylesBeforeInstalling() {
        val xml = preset(auto, "hatchingbrush")
        assertEquals(StampHatching(), readKppHatching(xml))
        for ((key, value) in listOf(
            "angle" to "91", "separation" to "0", "thickness" to "NaN", "origin_x" to "-301", "origin_y" to "301",
            "separationintervals" to "2.7", "bool_antialias" to "yes", "bool_perpendicular" to "-1",
        )) error(FileError.DAMAGED) { readKppHatching(KppXml.set(xml, "Hatching/$key", value)) }
        val conflict = KppXml.set(xml, "Hatching/bool_nocrosshatching", "true")
        error(FileError.DAMAGED) { readKppHatching(KppXml.set(conflict, "Hatching/bool_moirepattern", "true")) }
    }

    @Test fun sketchCurvesAndGeometrySurviveRestartExactRecordsAndKppOnlyExport() {
        var xml = preset(auto, "sketch")
        xml = KppSensors.writeStrength(xml, "Scatter", .85, true)
        xml = KppXml.set(xml, "ScatterUseCurve", "true")
        xml = KppSensors.writeSensor(xml, "Scatter", KppSensors.single("pressure", "0,1;0.4,0.25;1,0;"))
        for ((key, value) in mapOf(
            "lineWidth" to "7", "offset" to "135", "probability" to ".42", "magnetify" to "0",
            "simpleMode" to "1", "randomRGB" to "true", "randomOpacity" to "true", "antiAliasing" to "true",
            "distanceDensity" to "false", "distanceOpacity" to "true", "makeConnection" to "false",
        )) xml = KppXml.set(xml, "Sketch/$key", value)
        val channels = listOf(StampChannel.LineWidth, StampChannel.Density, StampChannel.OffsetScale)
        for (channel in channels) {
            val key = channel.kppKey
            xml = KppSensors.writeStrength(xml, key, .75, true)
            xml = KppXml.set(xml, "${key}UseCurve", "true")
            xml = KppSensors.writeSensor(xml, key, KppSensors.single("pressure", "0,1;0.4,0.25;1,0;"))
        }
        val state = StudioState()
        val file = archive("Lines.zip", mapOf(mainPath to kpp(xml)))
        read(file).prepare().commit(assets, store, emptyList())(state)
        val tip = state.stamps.items.single()
        val sketch = StampSketch(7, .42f, 1.35f, true, false, false, true, true, true, false, true, .75f, .75f, .75f)
        assertEquals(sketch, tip.preset?.sketch)
        assertEquals(0f, tip.scatter)
        assertEquals(null, tip.preset?.curves?.get(StampChannel.Scatter))
        val curves = channels.associateWith { tip.preset?.curves?.get(it) }
        for (curve in curves.values) assertEquals(CurvePoint(.4f, .25f), assertNotNull(curve).points[1])
        val reopened = StudioStamps()
        val disk = DesktopStampStore(home).also { it.restore(reopened) }
        assertEquals(tip.tipSettings(), reopened.items.single().tipSettings())
        val exact = root.resolve("Sketch.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), disk).write(exact, "Sketch", reopened.items)
        assertEquals(tip.tipSettings(), read(exact).prepare().batch.entries.single().tipSettings())
        val contents = DesktopBrushArchive.read(exact).toMutableMap()
        val manifest = ReverieBrushManifest.decode(contents.remove(ReverieBrushManifest.PATH)!!)
        val record = manifest.getJSONObject(mainPath).getJSONObject("stamp")
        assertEquals(9, record.getInt("version"))
        assertTrue(record.getString("settings").startsWith(PortableStampRecord.SKETCH_PREFIX))
        val fallback = read(archive("Converted.bundle", contents)).prepare().batch.entries.single()
        assertEquals(sketch, fallback.preset?.sketch)
        assertEquals(curves, channels.associateWith { fallback.preset?.curves?.get(it) })
    }

    @Test fun sketchRejectsDamagedControlsWhilePixelBrushesIgnoreStaleSketchKeys() {
        val xml = preset(auto, "sketchbrush")
        assertEquals(StampSketch(), readKppSketch(xml))
        for ((key, value) in listOf(
            "offset" to "-1", "offset" to "201", "lineWidth" to "0", "lineWidth" to "2.5",
            "randomRGB" to "2", "probability" to "NaN", "simpleMode" to "off",
        )) error(FileError.DAMAGED) { readKppSketch(KppXml.set(xml, "Sketch/$key", value)) }
        val file = archive("Dry.zip", mapOf(mainPath to kpp(KppXml.set(preset(auto), "Sketch/lineWidth", "0"))))
        assertNull(read(file).prepare().batch.entries.single().preset?.sketch)
    }

    @Test fun tangentChannelsSurviveRestartAndTheKppRemainsUsableWithoutDesktopMetadata() {
        var xml = preset(auto, "tangent")
        for ((key, value) in mapOf(
            "directionType" to "3.0", "swizzleRed" to "5", "swizzleGreen" to "1", "swizzleBlue" to "2",
            "elevationSensitivity" to "68.75", "mixValue" to "33.3",
        )) xml = KppXml.set(xml, "Tangent/$key", value)
        xml = KppSensors.writeJitter(xml, "h", .5, true)
        val input = archive("Normal.zip", mapOf(mainPath to kpp(xml)))
        val state = StudioState()
        read(input).prepare().commit(assets, store, emptyList())(state)
        val tip = state.stamps.items.single()
        val normal = StampTangent(StampTangent.Source.Mix, 5, 1, 2, .6875f, .333f)
        assertEquals(normal, tip.preset?.tangent)
        assertEquals(StampColor.None, tip.preset?.variation?.color)
        val reopened = StudioStamps()
        val disk = DesktopStampStore(home).also { it.restore(reopened) }
        assertEquals(tip.tipSettings(), reopened.items.single().tipSettings())
        val exact = root.resolve("Normal.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), disk).write(exact, "Normal", reopened.items)
        assertEquals(tip.tipSettings(), read(exact).prepare().batch.entries.single().tipSettings())
        val contents = DesktopBrushArchive.read(exact).toMutableMap()
        val manifest = ReverieBrushManifest.decode(contents.remove(ReverieBrushManifest.PATH)!!)
        val record = manifest.getJSONObject(mainPath).getJSONObject("stamp")
        assertEquals(8, record.getInt("version"))
        assertTrue(record.getString("settings").startsWith(PortableStampRecord.TANGENT_PREFIX))
        val fallback = read(archive("Converted.bundle", contents)).prepare().batch.entries.single()
        assertEquals(normal, fallback.preset?.tangent)
    }

    @Test fun tangentDefaultsAreDistinctFromDamagedSettingsAndStalePixelBrushOptions() {
        val xml = preset(auto, "tangentnormal")
        val file = root.resolve("Normal.kpp")
        file.writeBytes(kpp(xml))
        assertEquals(StampTangent(), read(file).prepare().batch.entries.single().preset?.tangent)
        for ((key, value) in listOf(
            "directionType" to "4", "swizzleRed" to "1.2", "swizzleGreen" to "-1", "swizzleBlue" to "6",
            "elevationSensitivity" to "NaN", "mixValue" to "101", "mixValue" to "invalid",
        )) {
            file.writeBytes(kpp(KppXml.set(xml, "Tangent/$key", value)))
            error(FileError.DAMAGED) { read(file).prepare() }
        }
        file.writeBytes(kpp(KppXml.set(preset(auto), "Tangent/directionType", "1")))
        assertNull(read(file).prepare().batch.entries.single().preset?.tangent)
    }

    @Test fun legacyWetOptionsAndPressureSurviveReopenAndBothFormsOfKppExport() {
        var xml = preset(auto, "colorsmudge")
        for ((key, value) in mapOf(
            "SmudgeRateMode" to "1", "SmudgeRateSmearAlpha" to "false", "SmudgeRateUseNewEngine" to "true",
            "MergedPaint" to "true", "SmudgeRateValue" to "0", "ColorRateValue" to "0.42",
            "SmudgeRadiusValue" to "80",
        )) xml = KppXml.set(xml, key, value)
        val channels = StampChannel.entries.filter { it.family == StampChannel.Family.Smudge }
        for (channel in channels) {
            xml = KppXml.set(xml, "Pressure${channel.name}", "true")
            xml = KppSensors.writeSensor(xml, channel.name, KppSensors.single("pressure", "0,1;0.43,0.25;1,0;"))
        }
        val file = archive("Wet.zip", mapOf(mainPath to kpp(xml)))
        val state = StudioState()
        read(file).prepare().commit(assets, store, emptyList())(state)
        val tip = state.stamps.items.single()
        val parsed = assertNotNull(tip.preset)
        val expected = StampSmudge(StampSmudge.DULLING, 0f, .42f, .8f, false, true, true)
        assertEquals(expected, parsed.smudge)
        assertEquals(channels.toSet(), parsed.curves.keys)
        for (channel in channels) assertEquals(.25f, parsed.curves.getValue(channel).points[1].y)

        val reopened = StudioStamps()
        val disk = DesktopStampStore(home).also { it.restore(reopened) }
        assertEquals(tip.tipSettings(), reopened.items.single().tipSettings())
        val exact = root.resolve("Wet.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), disk).write(exact, "Wet", reopened.items)
        assertEquals(tip.tipSettings(), read(exact).prepare().batch.entries.single().tipSettings())
        val contents = DesktopBrushArchive.read(exact).toMutableMap()
        val manifest = ReverieBrushManifest.decode(contents.remove(ReverieBrushManifest.PATH)!!)
        val record = manifest.getJSONObject(mainPath).getJSONObject("stamp")
        assertEquals(5, record.getInt("version"))
        assertTrue(record.getString("settings").startsWith(PortableStampRecord.SMUDGE_PREFIX))
        val returned = archive("Converted.bundle", contents)
        val fallback = assertNotNull(read(returned).prepare().batch.entries.single().preset)
        assertEquals(expected, fallback.smudge)
        assertEquals(parsed.curves, fallback.curves)
    }

    @Test fun motionReadsSharedCurvesAndRejectsInvalidProgressFieldsBeforeInstallingTips() {
        val common = KppXml.set(preset(auto), "SizecommonCurve", "0,0.25;1,0.9;")
        val active = KppXml.set(common, "PressureSize", "true")
        val file = root.resolve("Timed.kpp")
        fun load(tag: String, checked: Boolean = true): StampPreset {
            val xml = KppSensors.writeSensor(active, "Size", tag)
            file.writeBytes(kpp(KppXml.set(xml, "SizeUseCurve", checked.toString())))
            return assertNotNull(read(file).prepare().batch.entries.single().preset)
        }
        val time = """<params periodic="1" id="time" duration="384"/>"""
        val valid = load(time).motion.single()
        assertEquals(384, valid.span)
        assertTrue(valid.periodic)
        assertEquals(.25f, valid.option.evaluate(0f))
        assertEquals(.9f, valid.option.evaluate(1f))
        assertEquals(1000, load("""<params id="fade"/>""").motion.single().span)
        assertTrue(load(time, checked = false).motion.isEmpty())
        for (bad in listOf("0", "-24", "16777217", "unknown")) {
            error(FileError.DAMAGED) { load(time.replace("384", bad)) }
        }
        val child = """<ChildSensor id="distance" length="10"/>"""
        error(FileError.DAMAGED) { load("""<params id="sensorslist">$child$child</params>""") }
    }

    @Test fun commonCurveReplacesSensorCurveAndMalformedOrExcessiveKnotsAbortImport() {
        val sensor = KppSensors.single("pressurein", "0,0.25;1,1;")
        val active = KppXml.set(KppSensors.writeSensor(preset(auto), "Size", sensor), "PressureSize", "true")
        val file = root.resolve("Ink.kpp")
        fun load(curve: String): StampPreset {
            file.writeBytes(kpp(KppXml.set(active, "SizecommonCurve", curve)))
            return assertNotNull(read(file).prepare().batch.entries.single().preset)
        }
        val selected = load("1,0;0,1;0.25,0.875;")
        assertEquals(.875f, selected.curves.getValue(StampChannel.Size).evaluate(.25f))
        val step = load("0,0;3.69583e-276,1;").curves.getValue(StampChannel.Size)
        assertEquals(0f, step.evaluate(0f))
        assertEquals(1f, step.evaluate(.00001f))
        val points = List(65) { "${it / 64f},0.5;" }
        val maximum = load(points.take(64).joinToString(""))
        assertEquals(64, maximum.curves.getValue(StampChannel.Size).points.size)
        val fields = DesktopTipSettings("Ink", .2f, 0f, 0f, true, maximum)
        val encoded = fields.encodeSettings()
        assertTrue(encoded.startsWith(PortableStampRecord.CURVE_PREFIX))
        assertEquals(fields, decodeStampSettings("Ink", encoded))
        for (bad in listOf("0,1;0,0;", "0,0;NaN,1;", "0,1;", points.joinToString(""))) {
            error(FileError.DAMAGED) { load(bad) }
        }
    }

    @Test fun androidOmitsItsDefaultSizeLimitButOlderDesktopRecordsKeepTheirManualSliderRange() {
        val xml = kpp(preset(auto))
        val data = ReverieBrushManifest.encode(JSONObject().put(mainPath, JSONObject().put("controls", JSONObject())))
        val android = archive("Default.revquill", mapOf(mainPath to xml, ReverieBrushManifest.PATH to data))
        val converted = read(android).prepare().batch.entries.single()
        assertEquals(500.0, converted.preset?.input?.maxSizeLimit)

        val state = StudioStamps()
        val source = read(root.resolve("Ink.kpp").apply { writeBytes(xml) }).prepare()
        assertNotNull(store.commitImport(emptyList(), source.batch)).invoke(state)
        val local = root.resolve("Desktop.revquill")
        bundles.write(local, "Desktop", state.items)
        val content = DesktopBrushArchive.read(local).toMutableMap()
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        manifest.getJSONObject(mainPath).put("controls", JSONObject().put("pressureEnabled", true))
        content[ReverieBrushManifest.PATH] = ReverieBrushManifest.encode(manifest)
        val legacy = read(archive("Old.revquill", content)).prepare().batch.entries.single()
        assertEquals(512.0, legacy.preset?.input?.maxSizeLimit)
    }

    @Test fun androidControlsTravelSeparatelyFromTipPixelsAndRespectAnAndroidOnlyEditAfterRestart() {
        val profile = DefaultStampInput.copy(
            streamline = .25f, taper = .375f, smoothing = BrushSmoothing(BrushSmoothing.PIXEL),
            minSizeLimit = 6.0, maxSizeLimit = 750.0, pressureCurve = 2, useLocalSlots = true,
            slots = mapOf(PresetSlider.SIZE to List(9) { null }, PresetSlider.FLOW to PresetSlider.FLOW.defaults),
        )
        val manifest = ReverieBrushManifest.encode(JSONObject().put(mainPath, profile.toBrushJson()))
        val source = archive("Android.revquill", mapOf(
            mainPath to kpp(preset(auto)), ReverieBrushManifest.PATH to manifest,
        ))
        val pending = read(source).prepare()
        val stamp = pending.batch.entries.single()
        assertEquals(profile, stamp.preset?.input)
        val local = stamp.tipSettings().encodeSettings()
        assertEquals(stamp.tipSettings(), decodeStampSettings(stamp.name, local))
        pending.commit(assets, store, emptyList())(StudioState())
        val state = StudioStamps()
        val reopened = DesktopStampStore(home).also { it.restore(state) }
        assertEquals(stamp.tipSettings(), state.items.single().tipSettings())

        val file = root.resolve("Reexport.revquill")
        DesktopStampBundle(assets, reopened).write(file, "Reexport", state.items)
        val content = DesktopBrushArchive.read(file).toMutableMap()
        val settings = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        val entry = settings.getJSONObject(mainPath)
        assertEquals(profile, readBrushInput(entry))
        val exact = assertNotNull(PortableStampRecord.decode(entry.getJSONObject("stamp")))
        assertEquals(DefaultStampInput, decodeStampSettings(exact.name, exact.settings).preset?.input)
        assertEquals(stamp.tipSettings(), read(file).prepare().batch.entries.single().tipSettings())

        // Android changes the app controls without touching the KPP or optional exact stamp.
        entry.getJSONObject("controls").put("pressureCurve", 3).put("taper", .75)
        content[ReverieBrushManifest.PATH] = ReverieBrushManifest.encode(settings)
        val edited = read(archive("Edited.revquill", content)).prepare()
        assertEquals(0, edited.approximate)
        val returned = edited.batch.entries.single()
        assertEquals(profile.copy(taper = .75f, pressureCurve = 3), returned.preset?.input)
        assertContentEquals(pending.batch.masks.getValue(stamp.id), edited.batch.masks.getValue(returned.id))
    }

    @Test fun automaticBrushReadsPressureAndSizeJitterAndConvertsAutoSpacingToAPixelStep() {
        val sensors = KppSensors.addSensor(KppSensors.single("pressure", "0,0.25;1,1;"), "fuzzy", "0,0.5;1,1;")
        var xml = KppSensors.writeSensor(preset(auto), "Size", sensors)
        xml = KppXml.set(xml, "PressureSize", "true")
        xml = KppXml.set(xml, "SizeUseCurve", "true")
        xml = KppXml.set(xml, "SizeUseSameCurve", "false")
        val file = root.resolve("Ink.KPP").apply { writeBytes(kpp(xml)) }
        val catalog = read(file)
        assertEquals(listOf(StudioBrushPackChoice("Ink", "Ink.KPP", 1, 64, StudioBrushPackKind.Pixel)), catalog.choices)
        assertTrue(home.listFiles().orEmpty().isEmpty())
        val prepared = catalog.prepare()
        val stamp = prepared.batch.entries.single()
        val params = assertNotNull(stamp.preset)
        assertEquals(1, prepared.approximate)
        assertEquals(0, prepared.skipped)
        assertEquals(.1f, stamp.spacing, .0001f)
        assertEquals(.25f, params.sizeMinimum)
        assertEquals(.5f, params.variation.sizeJitter)
        assertEquals(64f, params.diameter)
        assertEquals(512 to 256, stamp.width to stamp.height)
        val android = archive("Android.revquill", mapOf(
            mainPath to file.readBytes(), ReverieBrushManifest.PATH to settings(mainPath, pressure = false),
        ))
        val quiet = assertNotNull(read(android).prepare().batch.entries.single().preset)
        assertFalse(quiet.input.pressureEnabled)
        assertEquals(.25f, quiet.sizeMinimum)
        assertEquals(1f, quiet.forStroke().sizeMinimum)
        assertEquals(.5f, quiet.forStroke().variation.sizeJitter)
    }

    @Test fun standaloneEmbeddedTipWorksButAnAdjacentImageIsNeverLoaded() {
        val source = root.resolve("Ink.kpp")
        root.resolve("主笔尖.png").writeBytes(primary)
        source.writeBytes(kpp(preset(bitmap)))
        error(FileError.FEATURES) { read(source).prepare() }
        val embedded = """<resource type="brushes" filename="主笔尖.png">${Base64.encode(primary)}</resource>"""
        source.writeBytes(kpp(preset(bitmap, embedded = "<resources>$embedded</resources>")))
        val batch = read(source).prepare().batch
        val stamp = batch.entries.single()
        assertEquals(32f, stamp.preset?.diameter)
        assertContentEquals(byteArrayOf(-1, 0, -86, 127), batch.masks[stamp.id])
    }

    @Test fun fuzzyAndPressureCurvesUseForegroundWeightAndRespectTheGlobalPressureSwitch() {
        fun mix(id: String, pressure: Boolean, common: Boolean): StampColor {
            var xml = KppXml.set(preset(auto), "PressureMix", "true")
            xml = KppSensors.writeSensor(xml, "Mix", KppSensors.single(id, "0,0.75;1,1;"))
            if (common) xml = KppXml.set(xml, "MixcommonCurve", "0,0.875;1,1;")
            val file = archive("Mix.revquill", mapOf(
                mainPath to kpp(xml), ReverieBrushManifest.PATH to settings(mainPath, pressure = pressure),
            ))
            return read(file).prepare().batch.entries.single().preset!!.forStroke().variation.color
        }
        assertEquals(StampColor(secondaryMix = .25f), mix("fuzzy", pressure = false, common = false))
        assertEquals(StampColor(secondaryMix = .125f), mix("fuzzy", pressure = true, common = true))
        val pressureMix = StampColor(secondaryMix = .125f, pressureMix = true)
        assertEquals(pressureMix, mix("pressurein", pressure = true, common = true))
        assertEquals(StampColor.None, mix("pressure", pressure = false, common = true))
    }

    @Test fun pickerKeepsOriginalOrdinalsSkipsOtherEnginesAndAllowsMoreThanOneLibraryOfChoices() {
        val bytes = kpp(preset(auto))
        val paths = List(70) { "paintoppresets/Leaf ($it).kpp" }
        val file = archive("Mixed.zip", buildMap {
            put(mainPath, kpp(preset(auto, "hairybrush")))
            put("Manual.myb", "{}".encodeToByteArray())
            for (path in paths) put(path, bytes)
            put("paintoppresets/Manual_prev.png", preview)
        })
        val catalog = read(file, 2)
        assertEquals(70, catalog.choices.size)
        assertTrue(catalog.needsPicker)
        assertEquals(3, catalog.choices.first().ordinal)
        error(FileError.LIMIT) { catalog.prepare() }
        val picked = catalog.prepare(setOf(69, 0))
        assertEquals(listOf("Leaf (0)", "Leaf (69)"), picked.batch.entries.map { it.name })
        assertEquals(2, picked.approximate)
        assertEquals(2, picked.skipped)
        assertTrue(file.delete())
    }

    @Test fun bundleConvertsPressureJitterTextureAndMaskThenReloadsAsAnExactStamp() {
        val surface = RasterSurface(
            texture = true, pattern = "paper.png", scale = 2f, strength = .75f, invert = true,
            textureMinimum = .25f, textureMode = 2, textureSoft = true, brightness = -.5f, contrast = 1.5f,
            masking = true, maskTip = "weft.png", ratio = .5f, spacing = .2f, angle = 90f, blend = "darken",
            scatter = .25f, scatterBothAxes = false, flipY = true, fade = .75f,
        )
        val variation = StampVariation(
            roundnessMinimum = .5f, sizeJitter = .125f, angleJitter = .2f, roundnessJitter = .25f,
            opacityJitter = .5f, flowJitter = .25f, scatterPressure = true, followDirection = true,
            flipXJitter = true, color = StampColor(.25f, .5f, .75f, .25f, true),
        )
        val params = StampPreset(96f, .625f, .75f, .25f, 1f, .5f, variation, surface)
        val original = StudioStamp(
            "original", "Ink", ImageBitmap(1, 1), 2, 2, spacing = .25f, angle = -30f, scatter = .5f,
            scatterBothAxes = false, preset = params,
        )
        val images = mapOf(
            "brushes/main.png" to primary, "brushes/weft.png" to primary, "patterns/paper.png" to pattern,
        )
        val preset = stampKpp(original, "main.png", preview, images)
        val file = archive("Exchange.bundle", images + (mainPath to preset))
        val pending = read(file).prepare()
        assertEquals(1, pending.approximate)
        assertTrue(home.listFiles().orEmpty().isEmpty())
        val state = StudioState()
        pending.commit(assets, store, emptyList())(state)
        val selected = state.stamps.items.single()
        val mapped = assertNotNull(selected.preset?.surface)
        assertEquals("weft", state.presets.customMaskTips.getValue(mapped.maskTip))
        assertEquals("paper", state.presets.customPatterns.getValue(mapped.pattern))
        assertEquals(surface.copy(maskTip = mapped.maskTip, pattern = mapped.pattern), mapped)
        assertEquals(original.tipSettings().copy(preset = params.copy(surface = mapped)), selected.tipSettings())
        val restored = StudioStamps()
        val reopened = DesktopStampStore(home).also { it.restore(restored) }
        assertEquals(selected.tipSettings(), restored.items.single().tipSettings())
        val exact = root.resolve("Exact.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), reopened).write(exact, "Exact", restored.items)
        val returned = read(exact).prepare()
        assertEquals(0, returned.approximate)
        assertEquals(selected.tipSettings(), returned.batch.entries.single().tipSettings())
        val content = DesktopBrushArchive.read(exact).toMutableMap()
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        manifest.getJSONObject(mainPath).getJSONObject("controls").put("pressureEnabled", false)
        content[ReverieBrushManifest.PATH] = ReverieBrushManifest.encode(manifest)
        val fixed = read(archive("NoPressure.revquill", content)).prepare().batch.entries.single()
        val noPressure = variation.copy(
            roundnessMinimum = 1f, scatterPressure = false, color = variation.color.copy(
                secondaryMix = 0f, pressureMix = false,
            ),
        )
        assertEquals(params.copy(
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = noPressure,
            surface = mapped.copy(textureMinimum = -1f), input = DefaultStampInput.copy(pressureEnabled = false),
        ), fixed.preset?.forStroke())
        assertEquals(selected.preset, fixed.preset?.copy(input = DefaultStampInput))
    }

    @Test fun androidSelectionMayCombineAPlainStampWithAnEditedPixelPresetAndAMissingResource() {
        val dir = root.resolve("origin").also { it.mkdir() }
        val origin = DesktopStampStore(dir)
        val stamps = StudioStamps()
        val nib = ImportedTip("Nib", 2, 1, byteArrayOf(30, -1), .25f, 0f)
        assertTrue(origin.install(stamps, StampImport.prepare(listOf(nib))))
        val file = root.resolve("Mixed.revquill")
        DesktopStampBundle(DesktopBrushAssets(dir), origin).write(file, "Nib", stamps.items)
        val content = DesktopBrushArchive.read(file).toMutableMap()
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        val missing = "paintoppresets/Missing.kpp"
        val nibPath = "paintoppresets/Nib.kpp"
        manifest.getJSONObject(nibPath).getJSONObject("controls").put("pressureEnabled", false)
        val credits = JSONObject()
        for (path in listOf(mainPath, missing)) {
            manifest.put(path, JSONObject().put("controls", JSONObject()))
            credits.put(path, JSONObject())
        }
        content[mainPath] = kpp(preset(auto))
        content[missing] = kpp(preset(bitmap))
        content[ReverieBrushManifest.PATH] = ReverieBrushManifest.encode(manifest)
        content[BrushBundleArchive.CREDITS_PATH] = JSONObject().put("presets", credits).toString().encodeToByteArray()
        val catalog = read(archive(file.name, content))
        assertEquals(listOf("Nib", "Ink", "Missing"), catalog.choices.map { it.name })
        val selected = catalog.prepare()
        assertEquals(1, selected.skipped)
        assertEquals(1, selected.approximate)
        val fixed = StampPreset(2f, 1f, 1f, 1f, 1f, 1f, input = DefaultStampInput.copy(pressureEnabled = false))
        val nibSettings = assertNotNull(selected.batch.entries.first().preset)
        assertEquals(fixed, nibSettings.forStroke())
        assertNotNull(nibSettings.forStroke().nativeResponse())
        assertNull(nibSettings.copy(input = DefaultStampInput).forStroke().nativeResponse())
        assertEquals("Ink", selected.batch.entries.last().name)
        assertTrue(home.listFiles().orEmpty().isEmpty())
    }

    @Test fun changingOnlyAndroidInputControlsPreservesPlainImagePressureThroughRestartAndExport() {
        val dir = root.resolve("origin").also { it.mkdir() }
        val origin = DesktopStampStore(dir)
        val stamps = StudioStamps()
        val nib = ImportedTip("Ink", 2, 1, byteArrayOf(30, -1), .25f, 0f)
        assertTrue(origin.install(stamps, StampImport.prepare(listOf(nib))))
        val file = root.resolve("Edited.revquill")
        DesktopStampBundle(DesktopBrushAssets(dir), origin).write(file, "Ink", stamps.items)
        val content = DesktopBrushArchive.read(file).toMutableMap()
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        val entry = manifest.getJSONObject(mainPath)
        entry.getJSONObject("controls").put("streamline", .34)
        content[ReverieBrushManifest.PATH] = ReverieBrushManifest.encode(manifest)
        val selected = read(archive(file.name, content)).prepare()
        val expected = assertNotNull(selected.batch.entries.single().preset)
        assertEquals(.34f, expected.input.streamline)
        assertTrue(expected.input.pressureEnabled)
        assertEquals(.15f, expected.sizeMinimum)
        assertEquals(0f, expected.opacityMinimum)
        val curve = expected.curves.getValue(StampChannel.Opacity)
        assertEquals(.25f, curve.evaluate(.0625f))
        assertEquals(.75f, curve.evaluate(.5625f))
        assertNull(expected.nativeResponse())
        assertNotNull(expected.copy(curves = emptyMap()).nativeResponse())
        assertNotNull(expected.copy(sizeMinimum = 1f).nativeResponse())
        assertNotNull(expected.copy(eraser = true).nativeResponse())
        val override = expected.copy(smudge = StampSmudge(), input = expected.input.copy(pressureEnabled = false))
        val record = selected.batch.entries.single().tipSettings().copy(preset = override)
        val embedded = entry.getJSONObject("stamp")
        embedded.put("settings", record.encodeSettings()).put("version", 5)
        content[ReverieBrushManifest.PATH] = ReverieBrushManifest.encode(manifest)
        error(FileError.DAMAGED) { read(archive("Override.revquill", content)) }
        selected.commit(assets, store, emptyList())(StudioState())
        val restored = StudioStamps()
        val reopened = DesktopStampStore(home).also { it.restore(restored) }
        assertEquals(expected, restored.items.single().preset)
        val copy = root.resolve("Copy.revquill")
        DesktopStampBundle(DesktopBrushAssets(home), reopened).write(copy, "Ink", restored.items)
        assertEquals(expected, read(copy).prepare().batch.entries.single().preset)
        val kpp = DesktopBrushArchive.read(copy) - ReverieBrushManifest.PATH
        val decoded = assertNotNull(read(archive("Copy.bundle", kpp)).prepare().batch.entries.single().preset)
        // Generic KPPs carry explicit material flags. Plain image tips inherit the library surface.
        assertFalse(assertNotNull(decoded.surface).texture)
        assertFalse(assertNotNull(decoded.surface).masking)
        assertEquals(expected.copy(input = DefaultStampInput, surface = decoded.surface), decoded)
        assertNull(decoded.nativeResponse())
    }

    @Test fun oldTextureParameterMayContainRawOrDoubleEncodedPng() {
        val pixels = Base64.encode(pattern)
        val base = KppXml.set(preset(auto), "Texture/Pattern/Enabled", "true")
        for (encoded in listOf(pixels, Base64.encode(pixels.encodeToByteArray()))) {
            val xml = KppXml.set(base, "Texture/Pattern/Pattern", encoded)
            val file = root.resolve("Texture.kpp").apply { writeBytes(kpp(xml)) }
            val surface = assertNotNull(read(file).prepare().batch.entries.single().preset?.surface)
            assertTrue(surface.texture)
            assertTrue(surface.pattern.startsWith("rp_p_"))
        }
        assertTrue(home.listFiles().orEmpty().isEmpty())
    }

    @Test fun damagedThumbnailContainerOrLateBrokenMaterialsAbortBeforeAnyInstall() {
        val bytes = kpp(preset(auto))
        val bad = bytes.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val other = "paintoppresets/Other.kpp"
        val file = archive("CRC.zip", mapOf(mainPath to bytes, other to bad))
        error(FileError.DAMAGED) { read(file) }
        val broken = archive("Image.zip", mapOf(mainPath to bytes, other to kpp(preset(bitmap)), tipPath to bad))
        error(FileError.DAMAGED) { read(broken).prepare() }
        assertEquals("Ink", read(broken).prepare(setOf(0)).batch.entries.single().name)
    }

    @Test fun looseKppOrItsArchiveAssetsCannotBeReplacedBetweenPickerAndInstall() {
        val source = root.resolve("Ink.kpp")
        val bytes = kpp(preset(auto))
        source.writeBytes(bytes)
        val catalog = read(source)
        val time = Files.getLastModifiedTime(source.toPath())
        source.writeBytes(bytes.copyOf().also { it[it.lastIndex] = 0 })
        Files.setLastModifiedTime(source.toPath(), time)
        error(FileError.CHANGED) { catalog.prepare() }
        val zip = archive("Two.bundle", mapOf(mainPath to kpp(preset(bitmap)), tipPath to primary))
        val original = read(zip)
        val modified = Files.getLastModifiedTime(zip.toPath())
        val replacement = primary.copyOf().also { it[13] = 1 }
        archive(zip.name, mapOf(mainPath to kpp(preset(bitmap)), tipPath to replacement))
        Files.setLastModifiedTime(zip.toPath(), modified)
        error(FileError.CHANGED) { original.prepare() }
    }
}
