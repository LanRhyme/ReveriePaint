/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushExportOptions
import com.reverie.paint.core.BrushExportSelection
import com.reverie.paint.core.BrushExportSource
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.core.KritaBundleManager
import com.reverie.paint.core.packBrushes
import com.reverie.paint.model.BrushInputProfile
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.PresetSlider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

class BrushBundleMetadataTest {
    private val root = Files.createTempDirectory("brush_bundle").toFile()
    private val dir = ResourceDirs.presets(root).apply { mkdirs() }
    private val stem = KppFixtures.all.first().first
    private val builtin = BrushPresetInfo(0, BrushIdentity.builtinId(stem), stem, group = "Basic", isBuiltIn = true)
    private val assets: (String) -> ByteArray? = { path ->
        File(KppFixtures.dir.parentFile, path).takeIf { it.isFile }?.readBytes()
    }

    @Before
    fun setUp() {
        BrushStoreBootstrap.resetForTest()
        BrushEditSession.resetForTest()
        assertTrue(BrushStoreBootstrap.run(
            root, dir, true, "1", { mapOf("$stem.kpp" to KppFixtures.bytes(stem)) }, migrate = { true },
        ))
    }

    @After
    fun tearDown() {
        BrushStoreVm.resetForTest()
        BrushStoreBootstrap.resetForTest()
        root.walkBottomUp().forEach { it.setWritable(true) }
        root.deleteRecursively()
    }

    @Test
    fun `native archive preserves profiles by path after collisions without leaking local ids`() {
        val pen = copy("Fine & Ink")
        val pencil = copy(".Pencil")
        val settings = BrushInputProfile(
            smoothing = BrushSmoothing(BrushSmoothing.STABILIZER),
            useLocalSlots = true,
            banks = PresetSlider.entries.associateWith { slider ->
                List(9) { if (it == slider.ordinal) .75 else null }
            },
        )
        val off = BrushInputProfile(smoothing = BrushSmoothing(BrushSmoothing.OFF))
        val profiles = mapOf(pen.id to settings, pencil.id to off)
        BrushOverrideStore.replace(pen.id, BrushOverrideStore.Overrides(
            controls = mapOf("streamline" to .65, "pressureEnabled" to false, "taper" to .4),
        ))
        val selection = BrushExportSelection(pen.group, listOf(pen, pencil))
        val options = BrushExportOptions("Ink.revquill", native = true, profiles = profiles)
        val out = File(root, "native")
        val file = packBrushes(selection, options, root, out, assets)
        assertEquals("Ink.revquill", file.name)
        assertEquals(BrushFileFormat.BUNDLE, BrushFileFormat.of("INK.REVQUILL"))
        ZipFile(file).use { zip ->
            fun text(path: String) = zip.getInputStream(zip.getEntry(path)).bufferedReader().use { it.readText() }
            assertEquals(ReverieBrushArchive.MIME, text("mimetype"))
            assertFalse(text(ReverieBrushArchive.PATH).contains(pen.id))
        }
        val imported = BrushImportPipeline.importArchive(
            file, file.name, dir, ResourceDirs.tips(root), ResourceDirs.patterns(root),
        ).imported.associateBy { it.wantedName }
        for (brush in selection.presets) {
            val item = imported.getValue(brush.name)
            assertNotEquals(brush.id, item.id)
            assertNotEquals(brush.name, item.name)
            assertEquals(profiles[brush.id], BrushInputProfile.decode(checkNotNull(item.inputProfile)))
        }
        val baseline = PresetReadback.baseline(checkNotNull(imported.getValue(pen.name).id))
        assertEquals(.65, baseline.streamline, 0.0)
        assertEquals(.4, baseline.taper, 0.0)
        assertFalse(baseline.pressureEnabled)
        val penId = checkNotNull(imported.getValue(pen.name).id)
        val duplicate = checkNotNull(BrushImportPipeline.duplicate(penId, "Duplicate", dir))
        val derived = checkNotNull(BrushImportPipeline.create(penId, "New brush", dir))
        for (id in listOf(duplicate, derived)) {
            assertTrue(checkNotNull(PresetSnapshotStore.source(id)).getBoolean("reverieBrush"))
            assertFalse(PresetReadback.baseline(id).pressureEnabled)
        }
        val legacy = packBrushes(selection, options.copy(native = false), root, out, assets)
        assertEquals("Ink.bundle", legacy.name)
        ZipFile(legacy).use { assertNull(it.getEntry(ReverieBrushArchive.PATH)) }
    }

    @Test
    fun `single native share always packs and rejects unknown versions before import`() {
        val brush = copy("Solo")
        val options = BrushExportOptions("Solo", native = true, singleFile = true)
        val file = packBrushes(BrushExportSelection.single(brush), options, root, File(root, "solo"), assets)
        assertEquals("Solo.revquill", file.name)
        val imported = BrushImportPipeline.importArchive(
            file, file.name, dir, ResourceDirs.tips(root), ResourceDirs.patterns(root),
        ).imported.single()
        assertNull(imported.inputProfile)
        val future = """{"version":2,"presets":{}}""".toByteArray()
        val invalid = """{"version":1.5,"presets":{}}""".toByteArray()
        assertTrue(runCatching { ReverieBrushArchive.decode(invalid) }.isFailure)
        assertTrue(runCatching { ReverieBrushArchive.decode(future) }.isFailure)
        assertTrue(runCatching { ReverieBrushArchive.decode(ByteArray(ReverieBrushArchive.MAX_BYTES + 1)) }.isFailure)
    }

    private fun copy(name: String): BrushPresetInfo {
        val id = checkNotNull(BrushImportPipeline.duplicate(builtin.id, name, dir))
        return BrushPresetInfo(4, id, name, group = "Ink & Wash")
    }

    @Test
    fun `locked authors and factory presets cannot be overwritten and reset keeps credits`() {
        assertNull(BrushStoreVm.saveMetadata(builtin, "Other", "2", "Notes"))
        val brush = copy("Copy")
        val original = BrushMetadata("Artist", "1", "Original", true)
        BrushOverrideStore.replace(brush.id, BrushOverrideStore.Overrides(
            controls = original.controls() + ("spacing" to 0.7), dirty = setOf("spacing"),
        ))
        val expected = original.copy(version = "2", description = "New notes")
        assertEquals(expected, BrushStoreVm.saveMetadata(brush, "Other", "2", "New notes"))
        assertTrue("spacing" in BrushOverrideStore.get(brush.id).dirty)
        assertNull(BrushStoreVm.saveMetadata(brush, "Other", "", "Invalid"))
        BrushEditSession.reset(brush.id, dir)
        assertEquals(expected, BrushMetadata.forPreset(brush))
        assertFalse(PresetReadback.hasTuning(BrushOverrideStore.get(brush.id).controls))
    }

    @Test
    fun `group export keeps brush credits separate from bundle author even after import name collisions`() {
        val first = copy("First & Fine")
        val second = copy("Second")
        val info = checkNotNull(BrushStoreVm.saveMetadata(first, "A & B", "2.1", "Line 1\nLine 2 ✨"))
        val other = checkNotNull(BrushStoreVm.saveMetadata(second, "C", "1.0", "Test"))
        val source = File(dir, "${first.name}.kpp")
        val before = source.readBytes()
        val selection = BrushExportSelection.fromGroup(
            first.group, listOf(first, second, builtin), emptySet(), emptyList(),
        )
        val out = File(root, "out")
        val file = packBrushes(selection, BrushExportOptions("A/B.bundle", "Editor & Co", "<Tips>"), root, out, assets)
        assertEquals(File(out, "A_B.bundle"), file)
        assertArrayEquals(before, source.readBytes())
        ZipFile(file).use { zip ->
            val meta = zip.getInputStream(zip.getEntry("meta.xml")).use {
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it)
            }
            assertEquals("Editor & Co", meta.getElementsByTagName("dc:creator").item(0).textContent)
            assertEquals("<Tips>", meta.getElementsByTagName("dc:description").item(0).textContent)
            assertArrayEquals(before, zip.getInputStream(zip.getEntry("paintoppresets/${first.name}.kpp")).readBytes())
            assertNull(zip.getEntry("paintoppresets/$stem.kpp"))
        }
        val imports = BrushImportPipeline.importArchive(
            file, file.name, dir, ResourceDirs.tips(root), ResourceDirs.patterns(root),
        ).imported.associateBy { it.wantedName }
        assertEquals(setOf(first.name, second.name), imports.keys)
        for ((preset, expected) in listOf(first to info, second to other)) {
            val imported = imports.getValue(preset.name)
            assertNotEquals(preset.name, imported.name)
            assertEquals(preset.group, imported.tag)
            assertEquals(expected, BrushMetadata.forPreset(preset.copy(id = checkNotNull(imported.id))))
        }
    }

    @Test
    fun `single share uses the native format until credits need a bundle`() {
        val brush = copy("Copy")
        val selection = BrushExportSelection(brush.group, listOf(brush))
        val options = BrushExportOptions(brush.name, singleFile = true)
        val out = File(root, "share")
        val raw = packBrushes(selection, options, root, out) { null }
        assertEquals("Copy.kpp", raw.name)
        assertArrayEquals(KppFixtures.bytes(stem), raw.readBytes())
        val info = BrushStoreVm.saveMetadata(brush, "Artist", "2.0", "Draw lightly")
        val bundle = packBrushes(selection, options, root, out) { null }
        assertEquals("Copy.bundle", bundle.name)
        ZipFile(bundle).use { zip ->
            val credits = zip.getInputStream(zip.getEntry(BrushMetadata.PATH)).use {
                BrushMetadata.decode(it.readBytes())
            }
            assertEquals(info, credits.getValue("paintoppresets/Copy.kpp"))
            val xml = zip.getInputStream(zip.getEntry("meta.xml")).bufferedReader().use { it.readText() }
            assertTrue(xml.contains("<dc:creator>Artist</dc:creator>"))
            assertTrue(xml.contains("<dc:description>Draw lightly</dc:description>"))
        }
    }

    @Test
    fun `export includes pending slider edits without flushing the active preset`() {
        val host = object : BrushStoreVm.FlushHost {
            override val scope = CoroutineScope(Dispatchers.Default)
            override fun strokeActive() = true
            override fun activeId() = builtin.id
            override fun reload(id: String) = error("Unexpected reload")
            override fun notifyBrushModified() = Unit
        }
        try {
            val controls = mapOf(ControlId.SPACING.key to 0.74)
            BrushStoreVm.stage(builtin.id, ControlId.SPACING, 0.74, host)
            val export = checkNotNull(BrushExportSource.effective(builtin.id, dir, assets))
            val expected = EffectivePresetBuilder.build(
                KppFixtures.bytes(stem), "kpp", BrushOverrideStore.Overrides(controls = controls),
            )
            assertFalse(expected.contentEquals(KppFixtures.bytes(stem)))
            assertArrayEquals(expected, export.bytes)
            assertTrue(BrushStoreVm.hasPending(builtin.id))
            assertTrue(BrushOverrideStore.get(builtin.id).isEmpty())
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun `virtual groups use stable ids and skip missing recent brushes`() {
        val a = copy("A")
        val b = copy("B")
        val all = listOf(builtin, a, b)
        fun members(group: String) = BrushExportSelection.fromGroup(
            group, all, setOf(a.id), listOf(b.id, "missing", a.id, b.id),
        ).presets
        assertEquals(listOf(a), members(BrushGroupIds.FAVORITE))
        assertEquals(listOf(b, a), members(BrushGroupIds.RECENT))
        assertEquals(all, members(BrushGroupIds.ALL))
        assertTrue(members("Unknown").isEmpty())
    }

    @Test
    fun `unsafe titles stay in the output directory and malformed metadata is ignored`() {
        val tips = ResourceDirs.tips(root)
        assertNull(BrushExportSource.tipFile("../outside.png", File(root, "staging"), tips) { error(it) })
        assertEquals("bundle.bundle", KritaBundleManager.bundleFileName("..."))
        assertFalse(KritaBundleManager.bundleFileName("../a/b").contains('/'))
        assertTrue(BrushMetadata.decode("not-json".toByteArray()).isEmpty())
        assertTrue(BrushMetadata.decode("""{"schema":99,"presets":{}}""".toByteArray()).isEmpty())
    }
}
