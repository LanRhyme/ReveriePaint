// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.reverie.paint.desktop.DesktopAbrFixture.colorful
import com.reverie.paint.desktop.DesktopAbrFixture.material
import com.reverie.paint.desktop.DesktopAbrFixture.modern
import com.reverie.paint.desktop.DesktopAbrFixture.paper
import com.reverie.paint.desktop.DesktopAbrFixture.split
import com.reverie.paint.desktop.DesktopAbrFixture.variation
import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.kpp.KppHelper
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.*
import java.awt.EventQueue
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.json.JSONObject

class DesktopStampBundleTest {
    private val root = createTempDirectory("stamp-bundle-").toFile()
    private val local = Library(root.resolve("local"))
    private val remote = Library(root.resolve("remote"))
    private val file = root.resolve("Cloud.REVQUILL")

    private fun DesktopStampBundle.read(files: List<File>, capacity: Int) = inspect(files, capacity).prepare()

    private class Library(val directory: File) {
        val assets = DesktopBrushAssets(directory.also { it.mkdirs() })
        val store = DesktopStampStore(directory)
        val bundle = DesktopStampBundle(assets, store)
        val state = StudioState()
        val items get() = state.stamps.items
        fun install(batch: PreparedStamps) = batch.commit(assets, store, items)(state)
        fun import(file: File) = install(bundle.inspect(listOf(file), StudioStamps.MAX_STAMPS - items.size).prepare())
        fun export(file: File, selection: List<StudioStamp> = items) = bundle.write(
            file, "Travel", selection, state.presets.customMaskTips, state.presets.customPatterns,
        )
    }

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun woven() {
        val bytes = modern(
            material(), material(name = "Weave"), variation(), colorful(2),
            tips = listOf(split), patterns = listOf(paper),
        )
        val source = root.resolve("Travel.abr").apply { writeBytes(bytes) }
        local.install(readAbrStamps(listOf(source), emptyList()))
        assertTrue(source.delete())
    }

    private fun Library.plain(name: String = "Nib") {
        val tip = ImportedTip(name, 3, 2, byteArrayOf(-1, 0, 26, 0, 1, -128), .27f, -34f)
        assertTrue(store.install(state.stamps, StampImport.prepare(listOf(tip))))
    }

    private fun error(issue: FileError, action: () -> Unit) {
        assertEquals(issue, assertFailsWith<FileFailure>(block = action).issue)
    }

    @Test fun kritaDropsSeparatePortableStampsAndKeepFactoryPresetsInOrder() {
        local.plain("细线")
        local.export(file)
        val other = file.copyTo(root.resolve("Second.revquill"))
        val manifest = ReverieBrushManifest.PATH
        val original = DesktopBrushArchive.read(file)
        val settings = ReverieBrushManifest.decode(original.getValue(manifest))
        val key = settings.keys().next()
        settings.getJSONObject(key).remove("stamp")
        val library = root.resolve("Standard.revquill")
        ZipOutputStream(library.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(manifest))
            out.write(ReverieBrushManifest.encode(settings))
            out.closeEntry()
        }
        val preset = root.resolve("Native.kpp")
        val broken = root.resolve("Incomplete.revquill").apply { writeText("bad zip") }
        val groups = groupDroppedBrushes(listOf(file, library, preset, other, broken), krita = true)
        assertEquals(listOf(BrushDropFormat.StampBundle, BrushDropFormat.Library), groups.map { it.format })
        assertEquals(listOf(file, other), groups.first().files)
        assertEquals(listOf(library, preset, broken), groups.last().files)
        assertTrue(remote.directory.listFiles().orEmpty().isEmpty())
        assertTrue(other.delete()) // No open ZIP handles, including on Windows.
        remote.import(file)
        assertEquals("细线", remote.items.single().name)
    }

    @Test fun galleryDropInstallsTheFirstPresetAndReopensItWithoutTheSource() {
        woven()
        local.export(file, local.items.take(2))
        val state = remote.state
        lateinit var controller: DesktopController
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            session = DesktopSession(
                state, "Layer", "Paper", "Copy", recovery = RecoveryStore(root.resolve("copies")),
            )
            controller = DesktopController(
                session, DesktopPreferences(remote.directory), WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) {}
            controller.completeSetup(true, 1f, 1f, state.style, true)
        }
        try {
            val (presets, documents) = splitHomeDrop(listOf(file))
            assertTrue(documents.isEmpty())
            for (krita in listOf(false, true)) {
                assertEquals(BrushDropFormat.StampBundle, groupDroppedBrushes(presets, krita).single().format)
            }
            val offer = controller.stageStampImport(emptyList(), offerSubset = true) {
                remote.bundle.inspect(presets, StudioStamps.MAX_STAMPS)
            }
            EventQueue.invokeAndWait { offer() }
            val manual = assertIs<Modal.StampPicker>(controller.modal)
            assertEquals(2, manual.catalog.choices.size)
            EventQueue.invokeAndWait { controller.finishStampImport(manual, null) }
            assertTrue(state.stamps.items.isEmpty())
            assertTrue(state.presets.customMaskTips.isEmpty())
            assertTrue(state.presets.customPatterns.isEmpty())
            EventQueue.invokeAndWait {
                state.tool = StudioTool.Eraser
                controller.importStampBundles("Import", presets)
            }
            state.awaitDocumentIo()
            assertNull(session.error)
            assertEquals(2, assertIs<Modal.StampBundleReport>(controller.modal).count)
            assertFalse(controller.painting)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals("Woven", state.stamps.current?.name)
            assertEquals(local.items.first().preset?.opacity, state.brushOpacity)
            assertEquals(1, state.presets.customMaskTips.size)
            assertEquals(1, state.presets.customPatterns.size)
            EventQueue.invokeAndWait {
                controller.modal = null
                val many = List(StudioStamps.MAX_STAMPS - 3) {
                    ImportedTip("Old $it", 1, 1, byteArrayOf(-1), .5f, 0f)
                }
                assertTrue(controller.prefs.stampStore.install(state.stamps, StampImport.prepare(many)))
                controller.importStampBundles("Import", presets)
            }
            state.awaitDocumentIo()
            val picker = assertIs<Modal.StampPicker>(controller.modal)
            assertEquals(1, picker.catalog.capacity)
            assertEquals(StudioStamps.MAX_STAMPS - 1, remote.items.size)
            EventQueue.invokeAndWait { controller.finishStampImport(picker, setOf(1)) }
            state.awaitDocumentIo()
            assertEquals(1, assertIs<Modal.StampBundleReport>(controller.modal).count)
            assertEquals(StudioStamps.MAX_STAMPS, remote.items.size)
            assertEquals("Weave", state.stamps.current?.name)
            assertTrue(file.delete())
            val delete = listOf(remote.items.first(), remote.items.last())
            val tips = state.presets.customMaskTips
            val patterns = state.presets.customPatterns
            EventQueue.invokeAndWait {
                controller.modal = null
                controller.removeStamps(delete)
            }
            state.awaitDocumentIo()
            assertNull(session.error)
            assertNull(state.stamps.current)
            assertEquals(StudioStamps.MAX_STAMPS - 2, remote.items.size)
            assertEquals("Weave", remote.items.first().name)
            assertEquals(tips, state.presets.customMaskTips)
            assertEquals(patterns, state.presets.customPatterns)
            for (tip in delete) assertNull(controller.prefs.stampStore.mask(tip.id))
        } finally {
            EventQueue.invokeAndWait {
                controller.dispose()
                session.close()
            }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
        val restored = StudioStamps()
        DesktopStampStore(remote.directory).restore(restored)
        assertEquals(remote.items.map { it.id }, restored.items.map { it.id })
        assertEquals(remote.items.map { it.tipSettings() }, restored.items.map { it.tipSettings() })
    }

    @Test fun subsetExchangePreservesEditedSettingsMasksAndInactiveDependenciesThroughRestart() {
        woven()
        local.plain("Cloud / Moon")
        val first = local.items.first()
        val preset = assertNotNull(first.preset)
        val disabled = assertNotNull(preset.surface).copy(texture = false, masking = false)
        val color = StampColor(.9f, .3f, .7f, .55f, pressureMix = true)
        val updated = preset.copy(variation = preset.variation.copy(color = color), surface = disabled)
        val selected = listOf(
            first.copy(name = "Cloud / Moon", angle = 54.3f, scatter = .72f, scatterBothAxes = false, preset = updated),
            local.items[2], local.items[3], local.items.last(),
        )
        local.export(file, selected)
        val content = DesktopBrushArchive.read(file)
        val manifest = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
        assertEquals(ReverieBrushManifest.MIME, content.getValue("mimetype").decodeToString())
        assertEquals(4, manifest.length())
        val names = content.keys.filter { it.endsWith(".kpp") }
        assertEquals(4, names.size)
        assertEquals(1, content.keys.count { it.startsWith("patterns/") })
        for (path in names) {
            assertEquals(1, path.count { it == '/' })
            val entry = manifest.getJSONObject(path)
            assertTrue(ReverieBrushManifest.baseline(entry).getBoolean("pressureEnabled"))
            val key = entry.getJSONObject("stamp").getString("tip")
            val xml = assertNotNull(KppHelper.readPresetXml(content.getValue(path)))
            assertContains(xml, key)
            assertTrue("brushes/$key" in content)
            assertTrue(selected.none { it.id in entry.toString() })
        }
        val staged = remote.bundle.read(listOf(file), 4)
        assertTrue(remote.directory.listFiles().orEmpty().isEmpty())
        remote.install(staged)
        assertEquals(selected.map { it.tipSettings() }, remote.items.map { it.tipSettings() })
        assertEquals(local.state.presets.customMaskTips, remote.assets.tips.restore())
        assertEquals(local.state.presets.customPatterns, remote.assets.patterns.restore())
        val restarted = Library(remote.directory)
        restarted.store.restore(restarted.state.stamps)
        assertEquals(selected.map { it.tipSettings() }, restarted.items.map { it.tipSettings() })
        for ((original, copy) in selected.zip(restarted.items)) {
            assertNotEquals(original.id, copy.id)
            assertContentEquals(local.store.mask(original.id), restarted.store.mask(copy.id))
        }
        assertNull(restarted.items.last().preset)
    }

    @Test fun animatedSecondTipKeepsEveryFrameAndReimportReusesItsStoredResource() {
        local.plain()
        val source = root.resolve("Marks.gih")
        DataOutputStream(source.outputStream()).use { out ->
            out.writeBytes("Pair\n2 ncells:2 cellwidth:2 cellheight:1 dim:1 rank0:2 sel0:incremental\n")
            for (pixels in listOf(byteArrayOf(0, -1), byteArrayOf(80, 0))) {
                for (word in listOf(30, 2, 2, 1, 1, 0x47494d50, 25)) out.writeInt(word)
                out.write(byteArrayOf(65, 0))
                out.write(pixels)
            }
        }
        val piped = local.assets.tips.install(source)
        local.state.presets.customMaskTips = mapOf(piped.filename to "Mark:blue")
        val surface = RasterSurface(masking = true, maskTip = piped.filename)
        val preset = StampPreset(60f, .6f, .8f, .27f, .14f, .2f, surface = surface)
        local.export(file, listOf(local.items.single().copy(preset = preset)))
        repeat(2) { remote.import(file) }
        assertEquals(2, remote.items.size)
        assertEquals(listOf(preset, preset), remote.items.map { it.preset })
        assertContentEquals(source.readBytes(), remote.assets.tips.archive(piped.filename))
        assertEquals(local.state.presets.customMaskTips, remote.assets.tips.restore())
    }

    @Test fun partialImportDoesNotOpenUnselectedPackagesOrInstallUnrelatedImages() {
        woven()
        local.plain("Nib")
        val other = root.resolve("Extras.revquill")
        local.export(other, local.items.take(1))
        local.export(file)
        val catalog = remote.bundle.inspect(listOf(other, file), 2)
        assertTrue(catalog.needsPicker)
        assertEquals(listOf(1, 1, 2, 3, 4, 5), catalog.choices.map { it.ordinal })
        assertEquals(listOf("Extras.revquill", "Cloud.REVQUILL"), catalog.choices.take(2).map { it.pack })
        assertEquals(StudioBrushPackKind.Preset, catalog.choices.first().kind)
        assertEquals(StudioBrushPackKind.Tip, catalog.choices.last().kind)
        assertNull(catalog.choices.last().diameter)
        error(FileError.LIMIT) { catalog.prepare() }
        error(FileError.LIMIT) { catalog.prepare(emptySet()) }
        error(FileError.DAMAGED) { catalog.prepare(setOf(-1)) }
        assertTrue(other.delete())
        error(FileError.CHANGED) { catalog.prepare(setOf(0)) }
        remote.install(catalog.prepare(linkedSetOf(5, 3)))
        assertEquals(listOf("Breeze", "Nib"), remote.items.map { it.name })
        assertEquals("Breeze", remote.state.stamps.current?.name)
        assertTrue(remote.assets.tips.restore().isEmpty())
        assertTrue(remote.assets.patterns.restore().isEmpty())
    }

    @Test fun sameSizeAndTimestampCannotSubstituteADifferentChoice() {
        local.plain("Ink")
        local.plain("Sky")
        local.export(file)
        val entries = DesktopBrushArchive.read(file).toMutableMap()
        val path = entries.keys.first { it.endsWith(".kpp") }
        val key = ReverieBrushManifest.PATH
        val manifest = ReverieBrushManifest.decode(entries.getValue(key))
        fun replace(name: String) {
            manifest.getJSONObject(path).getJSONObject("stamp").put("name", name)
            entries[key] = ReverieBrushManifest.encode(manifest)
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((entry, bytes) in entries) {
                    zip.putNextEntry(ZipEntry(entry).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                    })
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }
        replace("Ink")
        val catalog = remote.bundle.inspect(listOf(file), 1)
        val size = file.length()
        val modified = Files.getLastModifiedTime(file.toPath())
        replace("Red")
        Files.setLastModifiedTime(file.toPath(), modified)
        assertEquals(size, file.length())
        error(FileError.CHANGED) { catalog.prepare(setOf(0)) }
        assertTrue(remote.items.isEmpty())
    }

    @Test fun twoBundlesShareOneCommitAndFailureAfterImageStagingLeavesTheOriginalLibrary() {
        woven()
        local.export(file, local.items.take(2))
        val other = root.resolve("Cold.revquill")
        local.export(other, local.items.takeLast(2))
        remote.plain()
        remote.store.save(remote.state.stamps)
        val original = remote.items.single()
        val before = remote.directory.resolve("tips.dat").readBytes()
        val both = listOf(other, file)
        error(FileError.LIMIT) { remote.bundle.read(both, 3) }
        val staged = remote.bundle.read(both, 4)
        withLibraryLock(remote.directory.resolve("tips.lock")) {
            assertFailsWith<FileFailure> { remote.install(staged) }
        }
        assertEquals(listOf(original), remote.items)
        assertTrue(remote.assets.tips.restore().isEmpty())
        assertTrue(remote.assets.patterns.restore().isEmpty())
        assertContentEquals(before, remote.directory.resolve("tips.dat").readBytes())
        remote.install(staged)
        assertEquals(listOf("Nib", "Breeze", "Chromatic 2", "Woven", "Weave"), remote.items.map { it.name })
        assertEquals(remote.items[1].id, remote.state.stamps.selectedId)
        assertEquals(1, remote.assets.tips.restore().size)
        assertEquals(1, remote.assets.patterns.restore().size)
    }

    @Test fun malformedManifestStaleKppAndForgedResourceNamesFailBeforePublishingAnything() {
        woven()
        local.export(file, local.items.take(2))
        val content = DesktopBrushArchive.read(file)
        val copy = root.resolve("Bad.revquill")
        val path = content.keys.first { it.endsWith(".kpp") }
        fun corrupt(issue: FileError = FileError.DAMAGED, change: MutableMap<String, ByteArray>.() -> Unit) {
            val changed = content.toMutableMap().apply(change)
            ZipOutputStream(copy.outputStream()).use { out ->
                for ((key, bytes) in changed) {
                    out.putNextEntry(ZipEntry(key))
                    out.write(bytes)
                    out.closeEntry()
                }
            }
            error(issue) { remote.bundle.read(listOf(file, copy), 6) }
            assertTrue(remote.directory.listFiles().orEmpty().isEmpty())
        }
        fun MutableMap<String, ByteArray>.changeStamp(change: (JSONObject) -> Unit) {
            val manifest = ReverieBrushManifest.decode(getValue(ReverieBrushManifest.PATH))
            change(manifest.getJSONObject(path))
            put(ReverieBrushManifest.PATH, ReverieBrushManifest.encode(manifest))
        }
        corrupt { remove(path) }
        corrupt { put(path, getValue(path) + 0.toByte()) }
        corrupt { put("../tips.dat", byteArrayOf(1)) }
        corrupt { put(path.uppercase(), getValue(path)) }
        corrupt { remove(keys.first { it.startsWith("patterns/") }) }
        corrupt { put(keys.first { it.startsWith("patterns/") }, byteArrayOf(1)) }
        corrupt { changeStamp { it.getJSONObject("stamp").put("settings", "AAAA") } }
        corrupt { changeStamp { it.getJSONObject("stamp").put("tip", "../tips.dat") } }
        corrupt(FileError.FEATURES) { changeStamp { it.remove("stamp") } }
        corrupt(FileError.FEATURES) { changeStamp { it.getJSONObject("stamp").put("version", 2) } }
        copy.writeBytes(file.readBytes().copyOf(file.length().toInt() - 16))
        error(FileError.DAMAGED) { remote.import(copy) }
        assertTrue(remote.directory.listFiles().orEmpty().isEmpty())
    }

    @Test fun missingLinkedAssetsCannotReplaceTheChosenDestination() {
        woven()
        local.export(file)
        val before = file.readBytes()
        val source = local.items.first()
        val preset = assertNotNull(source.preset)
        val surface = assertNotNull(preset.surface).copy(pattern = "rp_p_" + "0".repeat(64) + ".png")
        error(FileError.FEATURES) { local.export(file, listOf(source.copy(preset = preset.copy(surface = surface)))) }
        error(FileError.FEATURES) { local.export(file, listOf(source.copy(id = "stale"))) }
        assertContentEquals(before, file.readBytes())
        error(FileError.LIMIT) { remote.bundle.read(listOf(file), 0) }
    }
}
