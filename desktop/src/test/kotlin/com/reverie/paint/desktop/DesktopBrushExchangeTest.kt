// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.model.*
import com.reverie.paint.studio.*
import java.awt.image.BufferedImage
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.json.JSONObject

class DesktopBrushExchangeTest {
    private val root = createTempDirectory("brush-exchange-").toFile()
    private val assets = DesktopBrushAssets(root.resolve("local"))
    private val exchange = DesktopBrushExchange(assets)
    private val file = root.resolve("my pack.revquill")
    private val factory = "b)_Basic-6_Details.kpp"
    private val source get() = checkNotNull(javaClass.getResourceAsStream("/krita/paintoppresets/$factory")).use {
        it.readBytes()
    }

    @AfterTest fun cleanup() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun image(name: String, shift: Int) = root.resolve(name).also { file ->
        val image = BufferedImage(16, 12, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until image.width) for (y in 0 until image.height) {
            image.setRGB(x, y, if ((x + y + shift) % 4 < 2) -1 else 0xff000000.toInt())
        }
        assertTrue(ImageIO.write(image, "png", file))
    }

    private fun archive(vararg entries: Pair<String, ByteArray>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((path, bytes) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    @Test fun nativeBrushRoundTripPreservesCustomMainAndMaskTipsTextureAndInput() {
        if (!Core.hasKritaBrushes()) return
        val main = assets.tips.install(image("Pencil.png", 1))
        val mask = assets.tips.install(image("Screen.png", 2))
        val paper = assets.patterns.install(image("Paper.png", 3))
        val encoded = "mask=1\n@Tip=${main.filename}\n@MaskTip=${mask.filename}\n@Pattern=${paper.filename}" +
            "\n@Texture=1\n@TipFlipX=1\n@MaskFlipY=1\n@Composite=multiply"
        val smoothing = BrushSmoothing(BrushSmoothing.STABILIZER, .28)
        val preset = StudioPreset(
            "local-id.kpp", .45f, -14f, .29f, PresetDynamics.restore(encoded), .42f, .25f, smoothing,
        )
        val credits = BrushCredits("Illustrator", "1.2", "Nib & paper", true)
        val copy = BrushCopy("Ink / clouds", factory, credits = credits)
        val icon = assets.icons.install(image("Icon.png", 2))
        val limits = BrushSizeLimits(6.25, 109.0)
        val brush = PortableBrush(copy, StudioPresetSettings(preset, 44f, .79f), "Inks", icon, limits)
        val pack = BrushTransfer(listOf(brush), assets.tips.restore(), assets.patterns.restore())
        exchange.write(file, BrushBundleDetails("Drawing & Ink"), pack)
        ZipFile(file).use { zip ->
            assertEquals("mimetype", zip.entries().nextElement().name)
            assertEquals(ZipEntry.STORED, zip.getEntry("mimetype").method)
            val data = zip.getInputStream(zip.getEntry(ReverieBrushManifest.PATH)).use { it.readBytes() }
            assertFalse(data.decodeToString().contains("local-id.kpp"))
            val entry = ReverieBrushManifest.decode(data).getJSONObject("paintoppresets/Ink _ clouds.kpp")
            assertEquals(BrushCopyInput(.42f, .25f, smoothing, 6.25, 109.0), readBrushInput(entry))
            val xml = zip.getInputStream(zip.getEntry("META-INF/manifest.xml")).reader().readText()
            assertContains(xml, "<manifest:tag>Inks</manifest:tag>")
            assertContains(xml, "manifest:md5sum=\"")
        }

        val other = DesktopBrushAssets(root.resolve("remote"))
        val imported = DesktopBrushExchange(other).read(file, 1)
        assertEquals(pack.tips, imported.tips)
        assertEquals(pack.patterns, imported.patterns)
        assertEquals(imported.tips, other.tips.restore())
        assertEquals(imported.patterns, other.patterns.restore())
        val record = imported.brushes.single()
        assertEquals(copy, record.copy)
        assertEquals(icon, record.icon)
        assertEquals(limits, record.limits)
        assertContentEquals(assets.icons.archivePng(icon), other.icons.archivePng(icon))
        val settings = assertNotNull(record.settings)
        assertEquals(brush.settings?.copy(preset = preset.copy(filename = factory)), settings)
        assertTrue(Core.newDocument(128, 64, 0))
        val loaded = assertNotNull(
            loadDesktopPreset(factory, settings.preset, imported.patterns.keys, imported.tips.keys),
        )
        for (resource in listOf(main, mask, paper)) assertContains(loaded.preset.dynamics.encoded, resource.filename)
        assertTrue(Core.setPresetDynamics(loaded.preset.dynamics.encoded))
        assertNotNull(Core.renderPresetPreview(factory, floatArrayOf(), loaded.preset.dynamics.encoded))
    }

    @Test fun animatedMaskRoundTripKeepsEveryFrameAndRejectsTamperingBeforeTheFirstAsset() {
        if (!Core.hasKritaBrushes()) return
        val raw = assertNotNull(javaClass.getResourceAsStream("/krita/brushes/vegetal_stylised.gih"))
            .use { it.readBytes() }
        val mask = assets.tips.install(root.resolve("Leaf.gih").also { it.writeBytes(raw) })
        val main = assets.tips.install(image("Nib.png", 1))
        val dynamics = PresetDynamics.restore("mask=1\n@Tip=${main.filename}\n@MaskTip=${mask.filename}")
        val preset = StudioPreset(factory, .8f, 0f, .2f, dynamics)
        val brush = PortableBrush(BrushCopy("Leaves", factory), StudioPresetSettings(preset, 35f, .9f), "Ink")
        val transfer = BrushTransfer(listOf(brush), assets.tips.restore(), emptyMap())
        exchange.write(file, BrushBundleDetails("Foliage"), transfer)
        val path = "brushes/${mask.filename}"
        val content = ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { entry ->
                entry.name to zip.getInputStream(entry).use { it.readBytes() }
            }
        }
        assertContentEquals(raw, content.getValue(path))
        val remote = DesktopBrushAssets(root.resolve("import"))
        val imported = DesktopBrushExchange(remote).read(file, 1)
        assertEquals(transfer.tips, imported.tips)
        assertContentEquals(raw, remote.tips.archive(mask.filename))
        assertEquals(5, remote.tips.pipe(mask.filename).frames)
        val settings = assertNotNull(imported.brushes.single().settings)
        assertEquals(dynamics, settings.preset.dynamics)
        assertTrue(Core.newDocument(128, 64, 0))
        val loaded = assertNotNull(loadDesktopPreset(factory, settings.preset, emptySet(), imported.tips.keys))
        assertContains(loaded.preset.dynamics.encoded, mask.filename)
        assertTrue(Core.setPresetDynamics(loaded.preset.dynamics.encoded))
        assertNotNull(Core.renderPresetPreview(factory, floatArrayOf(), loaded.preset.dynamics.encoded))

        val forged = content + (path to raw.copyOf(raw.size - 1))
        archive(*forged.toList().toTypedArray())
        val rejected = DesktopBrushAssets(root.resolve("rejected"))
        assertFailsWith<FileFailure> { DesktopBrushExchange(rejected).read(file, 1) }
        assertTrue(rejected.tips.restore().isEmpty())
    }

    @Test fun slotOverridesTravelToAndroidSeparatelyFromTheOriginalDesktopDefaults() {
        val slots = BrushSliderSlots(
            local = true, banks = mapOf(PresetSlider.FLOW to List(9) { if (it == 3) .42 else null }),
        )
        val path = "paintoppresets/Fine.kpp"
        val input = BrushCopyInput(.37f, .1f, BrushSmoothing(), pressureEnabled = false)
        for (base in listOf(null, input)) {
            val brush = PortableBrush(BrushCopy("Fine", factory, base), null, "ink", slotOverride = slots)
            val manifest = JSONObject().put(path, brush.effectiveInput().toBrushJson())
            val entry = ReverieBrushManifest.decode(ReverieBrushManifest.encode(manifest)).getJSONObject(path)
            val effective = readBrushInput(entry)
            assertEquals(slots, effective.sliderSlots)
            assertEquals(slots, effective.slotOverride(base))
            assertEquals(base?.smoothing, effective.smoothing)
            assertEquals(base?.pressureEnabled ?: true, effective.pressureEnabled)
            assertNull(effective.slotOverride(effective))
        }
    }

    @Test fun androidManifestPreservesInputWithoutReplacingFactoryDefaults() {
        if (!Core.hasKritaBrushes()) return
        val input = BrushCopyInput(
            .72f, .27f, BrushSmoothing(BrushSmoothing.WEIGHTED, .4), minSizeLimit = 4.0, maxSizeLimit = 750.0,
            pressureEnabled = false, pressureCurve = 2, useLocalSlots = true,
            slots = mapOf(
                PresetSlider.SIZE to List(9) { if (it == 2) 11.0 else null },
                PresetSlider.FLOW to List(9) { null },
            ),
        )
        val path = "paintoppresets/Fine.kpp"
        archive(
            ReverieBrushManifest.PATH to ReverieBrushManifest.encode(JSONObject().put(path, input.toBrushJson())),
            path to source,
        )
        val copy = exchange.read(file, 1).brushes.single().copy
        assertEquals(input, copy.input)
        assertEquals(factory, copy.source)
        assertTrue(Core.newDocument(64, 64, 0))
        val base = assertNotNull(loadDesktopPreset(factory)).defaults
        val imported = assertNotNull(loadDesktopPreset(factory, base = copy.input)).defaults
        assertEquals(base.size, imported.size)
        assertEquals(base.opacity, imported.opacity)
        assertEquals(input.smoothing, imported.preset.smoothing)
        assertEquals(BrushPressure(false, 2), imported.preset.pressure)
        assertEquals(.72f, imported.preset.streamline)
        assertEquals(.27f, imported.preset.taper)
        val catalog = BrushCatalog(copies = mapOf("brush_0000000011111111.kpp" to copy))
        assertEquals(catalog, readBrushCatalog(catalog.toCatalogJson()))
        val transfer = BrushTransfer(listOf(PortableBrush(copy, imported, "ink")))
        exchange.write(file, BrushBundleDetails("Android"), transfer)
        ZipFile(file).use { zip ->
            val data = zip.getInputStream(zip.getEntry(ReverieBrushManifest.PATH)).use { it.readBytes() }
            assertEquals(input, readBrushInput(ReverieBrushManifest.decode(data).getJSONObject(path)))
        }
        val edited = imported.copy(preset = imported.preset.copy(pressure = BrushPressure(curve = 3)))
        exchange.write(file, BrushBundleDetails("Edited"), BrushTransfer(listOf(PortableBrush(copy, edited, "ink"))))
        ZipFile(file).use { zip ->
            val data = zip.getInputStream(zip.getEntry(ReverieBrushManifest.PATH)).use { it.readBytes() }
            val controls = readBrushInput(ReverieBrushManifest.decode(data).getJSONObject(path))
            assertEquals(input.copy(pressureEnabled = true, pressureCurve = 3), controls)
        }
        val restored = exchange.read(file, 1).brushes.single()
        assertEquals(input, restored.copy.input)
        assertEquals(edited.preset.pressure, restored.settings?.preset?.pressure)
    }

    @Test fun myPaintCopiesCarryTheirRenamedPreviewsAndKeepTheOriginalEngineSource() {
        if (!Core.hasKritaBrushes()) return
        val myPaint = Core.presetNames.first { it.endsWith(".myb") }
        val brush = PortableBrush(BrushCopy("My ink", myPaint), null, "ink")
        exchange.write(file, BrushBundleDetails("Drawing"), BrushTransfer(listOf(brush)))
        ZipFile(file).use { zip ->
            assertNotNull(zip.getEntry("paintoppresets/My ink.myb"))
            assertNotNull(zip.getEntry("paintoppresets/My ink_prev.png"))
        }
        assertEquals(myPaint, exchange.read(file, 1).brushes.single().copy.source)
    }

    @Test fun onlyIdenticalFactoryBytesCanBeImportedFromRawFilesAndKritaBundles() {
        if (!Core.hasKritaBrushes()) return
        val external = root.resolve("Renamed.kpp")
        external.writeBytes(source)
        val renamed = exchange.read(external, 1).brushes.single()
        assertEquals(factory, renamed.copy.source)
        assertEquals("Renamed", renamed.copy.name)
        external.appendBytes(byteArrayOf(0))
        assertFailsWith<FileFailure> { exchange.read(external, 1) }
        val bundle = root.resolve("Drawing.bundle")
        BrushBundleArchive.write(
            bundle.outputStream(), "Drawing", "Basic", listOf(BrushBundleItem("Renamed.kpp") { source.inputStream() }),
        )
        assertEquals(renamed, exchange.read(bundle, 1).brushes.single())
        val archive = bundle.copyTo(root.resolve("Drawing.zip"))
        assertEquals(renamed, exchange.read(archive, 1).brushes.single())
    }

    @Test fun rejectsTraversalDuplicatePathsMissingResourcesAndForgedPresetsBeforeInstallation() {
        if (!Core.hasKritaBrushes()) return
        val path = "paintoppresets/Fine.kpp"
        val item = BrushCopyInput(.5f, 0f, null).toBrushJson()
        val desktop = JSONObject().put("name", "Fine").put("source", factory).put("group", "ink")
        val metadata = JSONObject().put(path, item.put("desktop", desktop))
        fun manifest() = ReverieBrushManifest.PATH to ReverieBrushManifest.encode(metadata)
        archive(manifest(), path to source, "../bad" to byteArrayOf(1))
        assertFailsWith<FileFailure> { exchange.read(file, 1) }
        archive(manifest(), path to source, path.lowercase() to source)
        assertFailsWith<FileFailure> { exchange.read(file, 2) }
        archive(manifest(), path to source + byteArrayOf(0))
        assertFailsWith<FileFailure> { exchange.read(file, 1) }
        val missing = "rp_b_${"a".repeat(64)}.png"
        desktop.put("settings", "15,0.3,0.8,0,0.1\nmask=-1\n@Tip=$missing")
        desktop.put("labels", JSONObject().put("brushes/$missing", "Missing"))
        archive(manifest(), path to source)
        assertFailsWith<FileFailure> { exchange.read(file, 1) }
        archive(manifest(), path to source, "brushes/$missing" to byteArrayOf(0))
        assertFailsWith<FileFailure> { exchange.read(file, 1) }
        assertTrue(assets.tips.restore().isEmpty())
        assertFalse(root.resolve("bad").exists())
        assertFailsWith<IOException> { exchange.read(file, 0) }
    }
}
