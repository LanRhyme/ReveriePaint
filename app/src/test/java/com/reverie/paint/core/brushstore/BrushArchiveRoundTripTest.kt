/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.AbrParser
import com.reverie.paint.core.AbrPresetConverter
import com.reverie.paint.core.BrushExportOptions
import com.reverie.paint.core.BrushExportSelection
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.core.KppHelper
import com.reverie.paint.core.importedBrushGroups
import com.reverie.paint.core.packBrushes
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushBundleItem
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.model.ReverieBrushManifest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.io.encoding.Base64

class BrushArchiveRoundTripTest {
    private val root = Files.createTempDirectory("brush_roundtrip").toFile()
    private val dir = ResourceDirs.presets(root).apply { mkdirs() }
    private val tips = ResourceDirs.tips(root).apply { mkdirs() }
    private val patterns = ResourceDirs.patterns(root)
    private val png = File(KppFixtures.dir.parentFile, "brushes/3_brush.png").readBytes()
    private val myb = """{"version":3,"settings":{"radius_logarithmic":{"base_value":2.1}}}""".toByteArray()

    @Before
    fun setUp() {
        BrushStoreBootstrap.resetForTest()
        BrushStoreVm.resetForTest()
        assertTrue(BrushStoreBootstrap.run(root, dir, true, "1", { emptyMap() }, migrate = { true }))
    }

    @After
    fun tearDown() {
        BrushStoreVm.resetForTest()
        BrushStoreBootstrap.resetForTest()
        AtomicFiles.flushPending()
        root.walkBottomUp().forEach { it.setWritable(true) }
        root.deleteRecursively()
    }

    private fun add(
        name: String,
        group: String,
        bytes: ByteArray = KppFixtures.bytes("Basic_circle"),
    ): BrushPresetInfo {
        val item = BrushImportPipeline.importFile(name, bytes, dir).imported.single()
        return BrushPresetInfo(0, checkNotNull(item.id), item.name, group = group)
    }

    private fun export(vararg items: BrushPresetInfo, single: Boolean = false): File =
        packBrushes(
            BrushExportSelection(BrushGroupIds.FAVORITE, items.toList()),
            BrushExportOptions("Portfolio", singleFile = single), root, File(root, "out"),
        ) { null }

    private fun read(bundle: File) =
        BrushImportPipeline.importArchive(bundle, bundle.name, dir, tips, patterns).imported

    private val key = PortableStampRecord.resourceKey(false, PortableStampRecord.hash(png), "png")
    private val presetPath = "paintoppresets/Leaf.kpp"

    private fun desktopBrush(edit: JSONObject.() -> Unit = {}): BrushPresetInfo {
        val overrides = BrushOverrideStore.Overrides(controls = mapOf("tipAsset" to key))
        val kpp = EffectivePresetBuilder.build(KppFixtures.bytes("Basic_circle"), "kpp", overrides)
        val settings = ByteBuffer.allocate(14).putFloat(.2f).putFloat(0f).putFloat(0f).put(1).put(0)
        val record = PortableStampRecord(
            "Leaf", key, emptyMap(), PortableStampRecord.hash(kpp), Base64.encode(settings.array()),
        )
        val entry = JSONObject().put("stamp", record.toJson().apply(edit)).put("controls", JSONObject())
        val file = File(root, "Desktop.revquill")
        BrushBundleArchive.write(
            file.outputStream(), "Desktop", "Desktop",
            listOf(BrushBundleItem("Leaf.kpp") { kpp.inputStream() }),
            listOf(BrushBundleItem(key) { png.inputStream() }),
            settings = ReverieBrushManifest.encode(JSONObject().put(presetPath, entry)),
        )
        val item = read(file).single()
        return BrushPresetInfo(0, checkNotNull(item.id), item.name, group = "Desktop")
    }

    private fun native(vararg brushes: BrushPresetInfo, check: ZipFile.(JSONObject) -> Unit) {
        val file = packBrushes(
            BrushExportSelection("Return", brushes.toList()), BrushExportOptions("Return", native = true),
            root, File(root, "out"),
        ) { null }
        ZipFile(file).use { zip ->
            val bytes = zip.getInputStream(zip.getEntry(ReverieBrushManifest.PATH)).use { it.readBytes() }
            zip.check(ReverieBrushManifest.decode(bytes))
        }
    }

    @Test
    fun `restore the desktop stamp after a resource collision without changing local files or other brushes`() {
        val reserved = File(tips, key).apply { writeText("keep") }
        val brush = desktopBrush { put("local_id", "untrusted") }
        val alias = checkNotNull(KppHelper.extractTipAssetFilename(File(dir, "Leaf.kpp").readBytes()))
        assertFalse(key == alias)
        val original = checkNotNull(PresetSnapshotStore.read(brush.id))
        assertNotNull(BrushEditSession.reset(brush.id, dir))
        native(brush) { entries ->
            val stamp = entries.getJSONObject(presetPath).getJSONObject("stamp")
            assertEquals(key, stamp.getString("tip"))
            assertFalse(stamp.has("local_id"))
            assertArrayEquals(original, getInputStream(getEntry(presetPath)).readBytes())
            assertArrayEquals(png, getInputStream(getEntry("brushes/$key")).readBytes())
            assertEquals(null, getEntry("brushes/$alias"))
        }
        val other = add("Other.kpp", "Other")
        fun useTip(name: String) {
            BrushOverrideStore.replace(other.id, BrushOverrideStore.Overrides(controls = mapOf("tipAsset" to name)))
        }
        useTip(alias)
        native(brush, other) { entries ->
            assertTrue(entries.getJSONObject(presetPath).has("stamp"))
            assertNotNull(getEntry("brushes/$key"))
            assertNotNull(getEntry("brushes/$alias"))
        }
        useTip(key)
        native(brush, other) { entries ->
            assertFalse(entries.getJSONObject(presetPath).has("stamp"))
            assertEquals("keep", getInputStream(getEntry("brushes/$key")).reader().readText())
            assertNotNull(getEntry("brushes/$alias"))
        }
        assertEquals("keep", reserved.readText())
        assertArrayEquals(png, File(tips, alias).readBytes())
        assertEquals(alias, KppHelper.extractTipAssetFilename(File(dir, "Leaf.kpp").readBytes()))
    }

    @Test
    fun `a renamed desktop brush and its copy have separate display names with the same resources`() {
        val brush = desktopBrush()
        val copy = checkNotNull(BrushImportPipeline.duplicate(brush.id, "Leaf 2", dir))
        assertTrue(BrushImportPipeline.rename(brush.id, "叶片", dir))
        native(
            BrushPresetInfo(0, brush.id, "叶片", group = "Desktop"),
            BrushPresetInfo(1, copy, "Leaf 2", group = "Desktop"),
        ) { entries ->
            for (name in listOf("叶片", "Leaf 2")) {
                val record = entries.getJSONObject("paintoppresets/$name.kpp").getJSONObject("stamp")
                assertEquals(name, record.getString("name"))
                assertEquals(key, record.getString("tip"))
            }
            assertEquals(1, entries().asSequence().count { it.name.startsWith("brushes/") })
        }
    }

    @Test
    fun `edited preset and replaced assets never carry stale desktop settings`() {
        val brush = desktopBrush()
        native(brush) { assertTrue(it.getJSONObject(presetPath).has("stamp")) }
        val saved = BrushOverrideStore.get(brush.id)
        BrushOverrideStore.replace(brush.id, saved.copy(controls = mapOf("spacing" to 0.55)))
        native(brush) { assertFalse(it.getJSONObject(presetPath).has("stamp")) }
        BrushOverrideStore.replace(brush.id, saved)
        File(tips, key).writeText("changed")
        native(brush) { assertFalse(it.getJSONObject(presetPath).has("stamp")) }
    }

    @Test
    fun `invalid optional desktop digest cannot block Android import or leak into the next bundle`() {
        val brush = desktopBrush { put("kpp_sha256", "0".repeat(64)) }
        assertFalse(checkNotNull(PresetSnapshotStore.source(brush.id)).has("stamp"))
        native(brush) { assertFalse(it.getJSONObject(presetPath).has("stamp")) }
    }

    @Test
    fun `external masking tip survives a single share and a clean import without the original tip`() {
        val brush = add("Mask.kpp", "Art")
        val controls = mapOf("maskingEnabled" to true, "maskingTipAsset" to "Mask.png")
        BrushOverrideStore.replace(brush.id, BrushOverrideStore.Overrides(controls = controls))
        val tip = File(tips, "Mask.png").apply { writeBytes(png) }
        val bundle = export(brush, single = true)
        assertEquals("bundle", bundle.extension)
        ZipFile(bundle).use { assertNotNull(it.getEntry("brushes/Mask.png")) }
        assertTrue(tip.delete())
        val imported = read(bundle).single()
        val bytes = File(dir, "${imported.name}.kpp").readBytes()
        val xml = checkNotNull(KppHelper.readPresetXml(bytes))
        val maskDef = checkNotNull(KppXml.get(xml, KppXml.MASK_BRUSH_DEF))
        val asset = checkNotNull(KppXml.tagAttr(maskDef, "Brush", "filename"))
        assertArrayEquals(png, File(tips, asset).readBytes())
    }

    @Test
    fun `bundle includes main and mask tips once even when several brushes share a tip`() {
        val a = add("A.kpp", "Art")
        val b = add("B.kpp", "Art")
        for (name in listOf("Main.png", "Extra.png")) File(tips, name).writeBytes(png)
        for (brush in listOf(a, b)) {
            val controls = mapOf(
                "tipAsset" to "Main.png", "maskingEnabled" to true,
                "maskingTipAsset" to if (brush == a) "Extra.png" else "Main.png",
            )
            BrushOverrideStore.replace(brush.id, BrushOverrideStore.Overrides(controls = controls))
        }
        ZipFile(export(a, b)).use { zip ->
            val resources = zip.entries().asSequence().map { it.name }.filter { it.startsWith("brushes/") }
            assertEquals(listOf("brushes/Extra.png", "brushes/Main.png"), resources.sorted().toList())
        }
    }

    @Test
    fun `mixed archive preserves MyPaint icon credits and selection across group boundaries`() {
        val ink = add("Line.myb", "Lines", myb)
        val color = add("Color.kpp", "Colors")
        val credits = BrushStoreVm.saveMetadata(ink, "InkArtist", "2", "Thin")
        File(dir, "Line_prev.png").writeBytes(png)
        val bundle = export(ink, color)
        val imports = read(bundle)
        val groups = importedBrushGroups(imports, null, "Portfolio")
        assertEquals(listOf("Lines", "Colors"), groups)
        assertEquals("Line", imports.first().wantedName)
        assertEquals("Lines", groups.first())
        assertEquals(2, groups.toSet().size)
        assertEquals(listOf("Forced", "Forced"), importedBrushGroups(imports, "Forced", "Portfolio"))
        val first = imports.first()
        assertEquals(credits, BrushMetadata.forPreset(ink.copy(id = checkNotNull(first.id))))
        assertArrayEquals(png, File(dir, "${first.name}_prev.png").readBytes())
        assertArrayEquals(myb, File(dir, "${first.name}.myb").readBytes())
        val missing = listOf(first.copy(tag = null))
        assertEquals(listOf(BrushGroupIds.IMPORTED), importedBrushGroups(missing, null, BrushGroupIds.ALL))
    }

    @Test
    fun `MyPaint icon alone requires a bundle while plain MyPaint still shares raw bytes`() {
        val ink = add("Plain.myb", "Lines", myb)
        val raw = export(ink, single = true)
        assertEquals("myb", raw.extension)
        assertArrayEquals(myb, raw.readBytes())
        File(dir, "Plain_prev.png").writeBytes(png)
        ZipFile(export(ink, single = true)).use { zip ->
            assertNotNull(zip.getEntry("paintoppresets/Plain_prev.png"))
        }
    }

    @Test
    fun `ABR source restores author lock on older snapshots without discarding later metadata`() {
        val preset = AbrParser.AbrPresetInfo(name = "Sample", isComputed = true)
        val converted = AbrPresetConverter.convert(preset, preset.name, null, "", emptyMap(), "My.Pack")
        val id = BrushImportPipeline.importAbr(
            preset.name, converted.kppBytes, AbrPresetConverter.abrParamsJson(preset),
            AbrPresetConverter.CONVERTER_VERSION, "My.Pack.abr", dir, PresetReadback.baselineJson(converted.bp),
        )
        val brush = BrushPresetInfo(0, id, preset.name, group = "My.Pack")
        val original = BrushMetadata.forPreset(brush)
        assertTrue(original.isAuthorLocked)
        assertEquals(converted.bp.author, original.author)
        assertEquals(converted.bp.description, original.description)
        assertTrue(checkNotNull(BrushStoreVm.readback(id)).first.isAuthorLocked)
        assertEquals(original.author, checkNotNull(BrushStoreVm.readback(id)).first.author)
        val copied = read(export(brush, single = true)).single()
        assertEquals(original, BrushMetadata.forPreset(brush.copy(id = checkNotNull(copied.id))))
        val edited = original.copy(version = "2", description = "Notes")
        assertEquals(edited, BrushStoreVm.saveMetadata(brush, "Wrong", "2", "Notes"))
        assertNotNull(BrushEditSession.reset(id, dir))
        assertEquals(edited, BrushMetadata.forPreset(brush))
        val existing = BrushMetadata("Existing artist", "3", "Saved", false)
        BrushOverrideStore.replace(id, BrushOverrideStore.Overrides(controls = existing.controls()))
        assertEquals(existing, BrushMetadata.forPreset(brush))
    }

    @Test
    fun `bulk import only registers presets and credits whose files were successfully written`() {
        val first = add("First.myb", "One", myb)
        val second = add("Second.myb", "Two", myb)
        val bundle = export(first, second)
        val before = BrushOverrideStore.ids()
        assertTrue(File(dir, "First (Portfolio).myb.tmp").mkdir())
        val result = read(bundle)
        assertEquals("Second", result.single().wantedName)
        assertEquals("Two", importedBrushGroups(result, null, "Portfolio").single())
        assertEquals(3, BrushIdentity.all().size)
        assertEquals(before + checkNotNull(result.single().id), BrushOverrideStore.ids())
        assertFalse(File(dir, "First (Portfolio).myb").exists())
    }

    @Test
    fun `bulk import persists every identity and override on reopen without replacing existing brushes`() {
        val items = (0 until 48).map { index -> add("B$index.myb", "G${index % 3}", myb) }
        val changes = items.associate { item ->
            val info = BrushMetadata("Artist ${item.name}", "1", "Notes", false)
            item.id to BrushOverrideStore.Overrides(controls = info.controls())
        }
        BrushOverrideStore.replaceAll(changes)
        val imports = read(export(*items.toTypedArray()))
        assertEquals(items.size, imports.size)
        val store = checkNotNull(BrushStoreBootstrap.storeRootDir)
        BrushIdentity.open(store)
        BrushOverrideStore.open(store)
        assertEquals(items.size * 2, BrushIdentity.all().size)
        for ((item, imported) in items.zip(imports)) {
            val id = checkNotNull(imported.id)
            assertEquals(imported.name, BrushIdentity.entry(id)?.name)
            assertEquals(item.group, imported.tag)
            assertFalse(BrushOverrideStore.get(id).isEmpty())
            assertEquals(changes[item.id], BrushOverrideStore.get(item.id))
            assertEquals(changes[item.id], BrushOverrideStore.get(id))
        }
    }
}
