/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BrushAssetManifestAndFastBootTest {
    private lateinit var root: File
    private lateinit var presetDir: File
    private lateinit var storeRoot: File
    private lateinit var brushesDir: File
    private lateinit var patternsDir: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("brush_fastboot").toFile()
        presetDir = File(root, "paintoppresets").apply { mkdirs() }
        storeRoot = BrushStoreBootstrap.storeRoot(root).apply { mkdirs() }
        brushesDir = ResourceDirs.tips(root).apply { mkdirs() }
        patternsDir = ResourceDirs.patterns(root).apply { mkdirs() }
        BrushStoreBootstrap.resetForTest()
        BrushEditSession.resetForTest()
    }

    @After
    fun tearDown() {
        BrushStoreBootstrap.resetForTest()
        root.walkBottomUp().forEach { it.setWritable(true) }
        root.deleteRecursively()
    }

    @Test
    fun `manifest parse round-trip and section diff detect only deltas`() {
        val old = BrushAssetManifest(
            hash = "h1",
            brushes = mapOf("a.gbr" to "111", "b.png" to "222", "removed.gbr" to "333"),
            patterns = mapOf("p1.pat" to "aaa"),
            paintoppresets = mapOf("k1.kpp" to "x1"),
        )
        val parsed = BrushAssetManifest.parse(BrushAssetManifest.toJson(old))
        assertNotNull(parsed)
        assertEquals(old, parsed)

        val curBrushes = mapOf(
            "a.gbr" to "111",          // unchanged
            "b.png" to "222_MODIFIED", // changed
            "added.svg" to "444",      // added
        )
        val diff = BrushAssetManifest.diffSection(old.brushes, curBrushes)
        assertEquals(listOf("added.svg", "b.png"), diff.addedOrChanged)
        assertEquals(listOf("removed.gbr"), diff.removed)
    }

    @Test
    fun `registerBatch persists resources json once and skips intact entries`() {
        val rs = ResourceStore(storeRoot, brushesDir, patternsDir, pngTranscoder = { it })
        val bytesA = "tip-alpha".toByteArray()
        val bytesB = "pat-beta".toByteArray()
        val md5A = BrushDiagnostics.md5(bytesA).lowercase()
        val md5B = BrushDiagnostics.md5(bytesB).lowercase()

        var readsFirstPass = 0
        val count1 = rs.registerBatch(
            entries = listOf(
                ResourceStore.BatchEntry(ResourceStore.Kind.TIP, "alpha.gbr", md5A),
                ResourceStore.BatchEntry(ResourceStore.Kind.PATTERN, "beta.pat", md5B),
            ),
            readBytes = { e ->
                readsFirstPass++
                if (e.kind == ResourceStore.Kind.TIP) bytesA else bytesB
            },
        )
        assertEquals(2, count1)
        assertEquals(2, readsFirstPass)
        AtomicFiles.flushPending()
        assertTrue(rs.indexFile.exists())
        assertTrue(rs.isRegisteredAndIntact(ResourceStore.Kind.TIP, "alpha.gbr", md5A))
        assertTrue(rs.isRegisteredAndIntact(ResourceStore.Kind.PATTERN, "beta.pat", md5B))

        // Second pass with same expectedMd5 skips reading bytes entirely
        val rsReloaded = ResourceStore(storeRoot, brushesDir, patternsDir, pngTranscoder = { it })
        var readsSecondPass = 0
        val bytesC = "tip-gamma".toByteArray()
        val md5C = BrushDiagnostics.md5(bytesC).lowercase()
        val count2 = rsReloaded.registerBatch(
            entries = listOf(
                ResourceStore.BatchEntry(ResourceStore.Kind.TIP, "alpha.gbr", md5A),
                ResourceStore.BatchEntry(ResourceStore.Kind.PATTERN, "beta.pat", md5B),
                ResourceStore.BatchEntry(ResourceStore.Kind.TIP, "gamma.gbr", md5C),
            ),
            readBytes = { e ->
                readsSecondPass++
                when (e.fileName) {
                    "gamma.gbr" -> bytesC
                    else -> error("unchanged intact entry should not be read: ${e.fileName}")
                }
            },
        )
        assertEquals(1, count2)
        assertEquals(1, readsSecondPass)
        assertNotNull(rsReloaded.resolveByName("gamma.gbr", ResourceStore.Kind.TIP))
    }

    @Test
    fun `incremental factory install preserves mtime of unchanged presets`() {
        val stems = KppFixtures.all.take(2).map { it.first }
        val bytes0 = KppFixtures.bytes(stems[0])
        val bytes1 = KppFixtures.bytes(stems[1])

        PresetSnapshotStore.open(storeRoot)
        PresetSnapshotStore.installFactory("v1", mapOf("${stems[0]}.kpp" to bytes0, "${stems[1]}.kpp" to bytes1))
        val f0Old = File(PresetSnapshotStore.factoryDir("v1"), "${stems[0]}.kpp")
        val f1Old = File(PresetSnapshotStore.factoryDir("v1"), "${stems[1]}.kpp")
        val customPastTime = System.currentTimeMillis() - 120_000L
        f0Old.setWritable(true)
        f0Old.setLastModified(customPastTime)
        f0Old.setReadOnly()

        PresetSnapshotStore.installFactory(
            version = "v2",
            files = mapOf(
                "${stems[0]}.kpp" to bytes0, // unchanged
                "${stems[1]}.kpp" to (bytes1 + byteArrayOf(1)), // modified
            ),
            prevVersion = "v1",
        )
        val f0New = File(PresetSnapshotStore.factoryDir("v2"), "${stems[0]}.kpp")
        val f1New = File(PresetSnapshotStore.factoryDir("v2"), "${stems[1]}.kpp")
        assertEquals(f0Old.lastModified(), f0New.lastModified())
        assertTrue(f1New.lastModified() >= f1Old.lastModified())
    }

    @Test
    fun `overridden preset hits stamp fast check and recovers when tampered`() {
        val stem = KppFixtures.all.first().first
        val bytes = KppFixtures.bytes(stem)
        assertTrue(
            BrushStoreBootstrap.run(root, presetDir, "1", { mapOf("$stem.kpp" to bytes) }, migrate = { true }),
        )

        val id = "builtin:$stem"
        BrushOverrideStore.replace(id, BrushOverrideStore.Overrides(controls = mapOf("opacity" to 0.42)))
        val r1 = EffectivePresetBuilder.materialize(id, presetDir)!!
        assertTrue(r1.written)
        val target = File(presetDir, "$stem.kpp")
        val expected = target.readBytes()

        // Unchanged inputs + intact target hits stamp fast-check (empty md5, written=false)
        val r2 = EffectivePresetBuilder.materialize(id, presetDir)!!
        assertFalse(r2.written)
        assertEquals("", r2.md5)

        // Clean repeated boot skips full reconcile and keeps file intact
        assertTrue(
            BrushStoreBootstrap.run(root, presetDir, "1", { error("should not read assets") }, migrate = { true }),
        )
        assertArrayEquals(expected, target.readBytes())

        // External tampering alters target size/mtime -> caught and rebuilt
        target.writeBytes(byteArrayOf(7, 8, 9))
        assertNotEquals(expected.size, target.readBytes().size)
        assertTrue(
            BrushStoreBootstrap.run(root, presetDir, "1", { error("should not read assets") }, migrate = { true }),
        )
        assertArrayEquals(expected, target.readBytes())
    }
}
