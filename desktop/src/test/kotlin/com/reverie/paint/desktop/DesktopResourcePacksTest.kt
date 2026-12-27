// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.plugin.PluginPackageLimits
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.ResourcePackArchive
import com.reverie.paint.studio.StudioPalettes
import com.reverie.paint.studio.StudioState
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.*

class DesktopResourcePacksTest {
    private val root = Files.createTempDirectory("plugin-test").toFile()
    private val store = DesktopResourcePacks(root)
    private val catalog = root.resolve("resource-packs.json")
    private val sample = listOf(File("."), File("..")).map { it.resolve("plugin-samples/sample-palette") }
        .first { it.isDirectory }

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    /** Use the shipped Android example, including both palette and gradient resources. */
    private fun archive(
        manifest: JSONObject.() -> Unit = {},
        change: MutableMap<String, ByteArray>.() -> Unit = {},
    ): ResourcePackArchive {
        val entries = sample.walkTopDown().filter { it.isFile }
            .associate { it.relativeTo(sample).invariantSeparatorsPath to it.readBytes() }.toMutableMap()
        val json = JSONObject(entries.getValue("manifest.json").decodeToString()).apply(manifest)
        entries["manifest.json"] = json.toString().encodeToByteArray()
        entries.change()
        val file = root.resolve("sample.revplugin")
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return ResourcePackArchive.read(file, desktopHostVersion)
    }

    @Test fun permissionEnablesBothResourcesAndCopiesSurviveUninstall() {
        val pack = archive()
        val pending = store.install(emptyList(), pack)
        val id = setOf(pack.pack.id)
        assertTrue(pending.single().needsPermission)
        assertFalse(pending.single().enabled)
        assertFailsWith<IllegalArgumentException> { pending.single().copyPalettes(StudioPalettes()) }
        assertFailsWith<IllegalArgumentException> { store.setEnabled(pending, id, true) }
        assertEquals(pending, store.restore())
        val approved = store.setEnabled(pending, id, true, confirmPermission = true)
        root.resolve("sample.revplugin").delete()
        val restored = StudioState()
        val prefs = DesktopPreferences(root)
        prefs.restore(restored)
        assertEquals(approved, restored.resourcePacks)
        val active = restored.resourcePacks.single()
        assertTrue(active.enabled)
        assertEquals(setOf(PluginPermission.PALETTE_READ, PluginPermission.PALETTE_WRITE), active.auth.granted)
        assertEquals(2, active.gradients.size)
        assertEquals(0xff8fa3bf.toInt(), active.gradients.first().stops.first().colorArgb)
        restored.gradient = restored.gradient.copy(stops = active.gradients.first().stops)
        val staged = active.copyPalettes(restored.palettes)
        assertTrue(restored.palettes.users.isEmpty())
        assertEquals(staged.users, active.copyPalettes(staged).users)
        prefs.paletteStore.save(staged)
        restored.palettes.restore(staged.users, staged.selectedId, emptyList())
        prefs.save(restored)
        assertTrue(store.uninstall(approved, active.id).isEmpty())
        val restart = StudioState()
        DesktopPreferences(root).restore(restart)
        assertTrue(restart.resourcePacks.isEmpty())
        assertEquals("Sample Morandi", restart.palettes.users.single().name)
        assertEquals(restored.gradient.stops, restart.gradient.stops)
    }

    @Test fun changedPermissionsRevokeConsentAndStaleDialogsCannotWrite() {
        val original = archive()
        val pending = store.install(emptyList(), original)
        val id = setOf(original.pack.id)
        val approved = store.setEnabled(pending, id, true, confirmPermission = true)
        val disabled = store.setEnabled(approved, id, false)
        val update = archive(manifest = { put("version", "1.2.0") })
        val upgraded = store.install(disabled, update)
        assertFalse(upgraded.single().enabled)
        assertFalse(upgraded.single().needsPermission)
        assertFailsWith<IllegalArgumentException> { store.uninstall(disabled, original.pack.id) }
        assertEquals(upgraded, store.restore())
        val changed = archive(manifest = { put("permissions", JSONArray().put("palette_write")) })
        val revoked = store.install(upgraded, changed).single()
        assertTrue(revoked.needsPermission)
        assertTrue(revoked.auth.granted.isEmpty())
        assertFalse(revoked.enabled)
    }

    @Test fun unsupportedCapabilitiesAndUntrustedArchivesCannotReplaceTheCatalog() {
        val pending = store.install(emptyList(), archive())
        val previous = catalog.readBytes()
        assertFailsWith<UnsupportedOperationException> {
            archive(manifest = { put("permissions", JSONArray().put("palette_write").put("network")) })
        }
        assertFailsWith<UnsupportedOperationException> {
            archive(manifest = { put("permissions", JSONArray().put("palette_read")) })
        }
        assertFailsWith<UnsupportedOperationException> {
            archive(manifest = { put("pattern", "patterns.json") })
        }
        assertFailsWith<UnsupportedOperationException> { archive { put("extra.wasm", byteArrayOf()) } }
        assertFailsWith<ResourcePackArchive.IncompatibleVersion> {
            archive(manifest = { put("minAppVersion", "999.0.0") })
        }
        assertFails { archive { put("../escape", byteArrayOf()) } }
        assertFails { archive { put("MANIFEST.json", byteArrayOf()) } }
        assertFails { archive { put("oversized", ByteArray(256 * 1024)) } }
        assertFails { archive { remove("gradients.json") } }
        assertFails { archive { put("gradients.json", "[".repeat(5000).encodeToByteArray()) } }
        assertFails { archive { put("palette/colors.json", byteArrayOf(-1)) } }
        assertFails { archive { repeat(PluginPackageLimits.MAX_ENTRIES) { put("item-$it", byteArrayOf()) } } }
        assertFalse(root.resolve("escape").exists())
        assertContentEquals(previous, catalog.readBytes())
        assertEquals(pending, store.restore())
    }

    @Test fun malformedCatalogAndFullPaletteLibrariesRemainUnchanged() {
        val sample = archive()
        val pending = store.install(emptyList(), sample)
        val active = store.setEnabled(pending, setOf(sample.pack.id), true, confirmPermission = true)
        val palettes = StudioPalettes()
        repeat(StudioPalettes.MAX_PALETTES) { assertTrue(palettes.create("Existing $it")) }
        val old = palettes.users
        assertFailsWith<IllegalArgumentException> { active.single().copyPalettes(palettes) }
        assertEquals(old, palettes.users)
        catalog.writeText("{")
        assertFails { store.install(active, sample) }
        assertEquals("{", catalog.readText())
        val prefs = DesktopPreferences(root)
        val state = StudioState().apply { resourcePacks = active }
        prefs.restore(state)
        assertTrue(prefs.resourcePackLoadError)
        assertEquals(active, state.resourcePacks)
    }
}
