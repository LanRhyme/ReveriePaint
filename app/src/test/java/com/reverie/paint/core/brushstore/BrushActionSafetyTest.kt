/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.BrushStoreVm
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BrushActionSafetyTest {
    private val root = Files.createTempDirectory("brush_action").toFile()
    private val dir = ResourceDirs.presets(root).apply { mkdirs() }
    private val bytes = KppFixtures.bytes("Basic_circle")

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

    private fun addPreset(name: String): BrushPresetInfo {
        val item = BrushImportPipeline.importFile("$name.kpp", bytes, dir).imported.single()
        return BrushPresetInfo(0, checkNotNull(item.id), item.name)
    }

    @Test
    fun `studio snapshot cannot be reverted on a replacement at the same native index`() {
        val a = addPreset("Old")
        val b = addPreset("Other")
        BrushStoreVm.saveMetadata(a, "A", "1", "A notes")
        val initial = checkNotNull(BrushStoreVm.captureStudio(a.id, null, emptyMap(), "brush"))
        assertEquals(a.id, BrushImportPipeline.delete(a.id, dir))

        val credits = BrushMetadata("B", "2", "B notes", true)
        val original = BrushOverrideStore.Overrides(controls = credits.controls() + ("spacing" to 0.68))
        BrushOverrideStore.replace(b.id, original)
        val file = checkNotNull(EffectivePresetBuilder.materialize(b.id, dir)).file
        val before = file.readBytes()
        assertFalse(BrushStoreVm.studioChanged(b.id, initial, emptyMap()))
        assertNull(BrushStoreVm.revertStudio(b.id, initial, emptyMap()))
        assertEquals(original, BrushOverrideStore.get(b.id))
        assertArrayEquals(before, file.readBytes())

        val own = checkNotNull(BrushStoreVm.captureStudio(b.id, null, emptyMap(), "brush"))
        BrushStoreVm.saveMetadata(b, "Other", "3", "Changed")
        assertTrue(BrushStoreVm.studioChanged(b.id, own, emptyMap()))
        assertNotNull(BrushStoreVm.revertStudio(b.id, own, emptyMap()))
        assertEquals(credits, BrushMetadata.forPreset(b))
    }

    @Test
    fun `reset and revert keep edits on IO failure and can be retried`() {
        val preset = addPreset("Reset")
        val id = preset.id
        val saved = BrushStoreVm.saveMetadata(preset, "B", "2", "Notes")
        val initial = checkNotNull(BrushStoreVm.captureStudio(id, null, emptyMap(), "brush"))
        val edited = initial.overrides.copy(controls = initial.overrides.controls + ("spacing" to 0.73))
        BrushOverrideStore.replace(id, edited)
        val file = checkNotNull(EffectivePresetBuilder.materialize(id, dir)).file
        val before = file.readBytes()
        assertFalse(before.contentEquals(bytes))
        val blocked = File(dir, "Reset.kpp.tmp")
        assertTrue(blocked.mkdir())
        assertFalse(BrushStoreVm.restorePreset(id))
        assertNull(BrushStoreVm.revertStudio(id, initial, emptyMap()))
        assertEquals(edited, BrushOverrideStore.get(id))
        assertArrayEquals(before, file.readBytes())
        BrushOverrideStore.open(checkNotNull(BrushStoreBootstrap.storeRootDir))
        assertEquals(edited, BrushOverrideStore.get(id))

        assertTrue(blocked.delete())
        assertTrue(BrushStoreVm.restorePreset(id))
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(saved, BrushMetadata.forPreset(preset))
    }

    @Test
    fun `failed deletion retains identity credits and snapshot while another deletion can succeed`() {
        val first = addPreset("Blocked")
        val second = addPreset("Removable")
        val saved = BrushStoreVm.saveMetadata(first, "Author", "2", "Notes")
        val blocked = File(dir, "Blocked.kpp")
        assertTrue(blocked.delete())
        assertTrue(blocked.mkdir())
        val deleted = listOf(first, second).mapNotNull { BrushImportPipeline.delete(it.id, dir) }
        assertEquals(listOf(second.id), deleted)
        assertNotNull(BrushStoreBootstrap.managedEntry(first.id))
        assertEquals(saved, BrushMetadata.forPreset(first))
        assertNull(BrushIdentity.entry(second.id))
        assertFalse(File(dir, "Removable.kpp").exists())
        assertTrue(blocked.delete())
        assertNotNull(EffectivePresetBuilder.materialize(first.id, dir))
        assertEquals(first.id, BrushImportPipeline.delete(first.id, dir))
        assertNull(BrushImportPipeline.delete(first.id, dir))
    }
}
