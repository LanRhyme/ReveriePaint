// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.core.brushstore.AtomicFiles
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushImportPipeline
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.core.brushstore.KppXml
import com.reverie.paint.core.brushstore.PresetSnapshotStore
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.core.brushstore.ResourceStore
import com.reverie.paint.document.AbrPatternReader
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AbrBrushImportTest {
    private val root = Files.createTempDirectory("abr-install").toFile()
    private val dir = ResourceDirs.presets(root).apply { mkdirs() }
    private val store get() = BrushStoreBootstrap.resourceStore(root)
    private val policy = AbrBlendModes.Policy.COMPAT_SAFE

    @Before
    fun open() {
        AtomicFiles.flushPending()
        BrushStoreBootstrap.resetForTest()
        assertTrue(BrushStoreBootstrap.run(root, dir, "1", { emptyMap() }, migrate = { true }))
    }

    @After
    fun close() {
        AtomicFiles.flushPending()
        BrushStoreBootstrap.resetForTest()
        root.deleteRecursively()
    }

    /** Three v1 sampled records. Identical two-byte density arrays, first and last share the same shape. */
    private fun stream(batch: AbrBrushImport): AbrParser.AbrParseResult {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeShort(1)
            data.writeShort(3)
            for (width in listOf(2, 1, 2)) {
                data.writeShort(2)
                data.writeInt(36)
                data.writeInt(0)
                data.writeShort(25)
                data.write(ByteArray(9))
                data.writeInt(0)
                data.writeInt(0)
                data.writeInt(2 / width)
                data.writeInt(width)
                data.writeShort(8)
                data.writeByte(0)
                data.writeShort(0x134d)
            }
        }
        return AbrParser.parse(out.toByteArray().inputStream(), batch.group, batch::registerTip)
    }

    private fun tipFile(entry: BrushIdentity.Entry): String? {
        val xml = checkNotNull(KppHelper.readPresetXml(File(dir, "${entry.name}.kpp").readBytes()))
        return KppXml.brushAttr(xml, "filename")
    }

    @Test
    fun `only identical dimensions and density reuse a PNG across imports and restart`() = runBlocking {
        val pack = "测试".repeat(44) + ".abr"
        val batch = AbrBrushImport(pack, null, store)
        val first = batch.install(stream(batch), dir, policy)
        assertEquals(3, first.size)
        val tips = first.map { checkNotNull(tipFile(it)) }
        assertEquals(tips[0], tips[2])
        assertNotEquals(tips[0], tips[1])
        val dimensions = tips.map {
            val png = ByteBuffer.wrap(File(ResourceDirs.tips(root), it).readBytes())
            png.getInt(16) to png.getInt(20)
        }
        assertEquals(listOf(2 to 1, 1 to 2, 2 to 1), dimensions)
        open()
        val again = AbrBrushImport(pack, null, store)
        val repeated = again.install(stream(again), dir, policy)
        assertEquals(tips, repeated.map(::tipFile))
        assertEquals(2, store.all().count { it.kind == ResourceStore.Kind.TIP })
        val all = first + repeated
        assertEquals(6, all.distinctBy { it.name.lowercase() }.size)
        open()
        all.forEach { assertEquals(it, BrushIdentity.entryForName(it.name)) }
        assertEquals(tips, first.map(::tipFile))
    }

    @Test
    fun `missing tips and failed writes cannot select a wrong brush or inflate the count`() = runBlocking {
        val batch = AbrBrushImport("Mixed.abr", null, store)
        val parsed = stream(batch)
        val blocked = File(dir, "Blocked.kpp.tmp").also { it.writeText("keep") }
        val round = AbrParser.AbrPresetInfo("Round", isComputed = true)
        val list = listOf(
            parsed.presets[0].copy(tipUuid = "missing"),
            parsed.presets[0].copy(name = "NoId", tipUuid = null),
            parsed.presets[0].copy(name = "BlankId", tipUuid = " "),
            parsed.presets[1].copy(name = "First"),
            round.copy(name = "Blocked"),
            round.copy(name = "NoMask", dualBrush = AbrParser.AbrDualBrushInfo(tipUuid = "missing")),
            round,
        )
        val progress = mutableListOf<Int>()
        val installed = batch.install(parsed.copy(presets = list), dir, policy) { progress.add(it) }
        assertEquals((1..list.size).toList(), progress)
        assertEquals(listOf("First", "Round"), installed.map { it.name })
        assertTrue(tipFile(installed.first()).orEmpty().isNotEmpty())
        assertTrue(tipFile(installed.last()).isNullOrEmpty())
        assertEquals("keep", blocked.readText())
        assertTrue(batch.install(parsed.copy(presets = listOf(list.first())), dir, policy).isEmpty())
        open()
        assertEquals(installed.toSet(), BrushIdentity.all().toSet())
    }

    @Test
    fun `conflicting sample ids cannot select the last shape for either brush`() = runBlocking {
        val batch = AbrBrushImport("Conflict.abr", null, store)
        val pixels = byteArrayOf(7, 99)
        val tip = AbrParser.AbrDecodedTip("conflict", 1, 2, 1, data = pixels, sha256 = AbrParser.computeSha256(pixels))
        val same = tip.copy(uuid = "same", index = 2)
        val alternate = tip.copy(width = 1, height = 2, index = 3)
        val tips = listOf(tip, same, alternate, same.copy(index = 4), tip.copy(index = 5))
        tips.forEach(batch::registerTip)
        val good = AbrParser.AbrPresetInfo("Good", tipUuid = same.uuid)
        val presets = listOf(
            good.copy(name = "Wrong", tipUuid = tip.uuid),
            good.copy(name = "Mask", dualBrush = AbrParser.AbrDualBrushInfo(tipUuid = tip.uuid)),
            good,
        )
        val result = batch.install(AbrParser.AbrParseResult(6, 2, tips, presets), dir, policy)
        assertEquals(listOf("Good"), result.map { it.name })
        assertTrue(tipFile(result.single()).orEmpty().isNotEmpty())
    }

    @Test
    fun `the same pattern id may repeat but conflicting densities cannot replace an earlier texture`() {
        val resources = AbrPatternResources(store, "Pack")
        val a = AbrPatternReader.Pattern("p", "Paper", 1, 1, byteArrayOf(15))
        resources.register(a)
        val ref = resources.refs.getValue("p")
        resources.register(AbrParser.AbrPatternResource("p", "Same", store.fileFor(ref).readBytes()))
        assertEquals(mapOf("p" to ref), resources.refs)
        resources.register(AbrPatternReader.Pattern("p", "Paper", 1, 1, byteArrayOf(16)))
        resources.register(a)
        resources.register(AbrPatternReader.Pattern("", "No id", 1, 1, byteArrayOf(17)))
        assertTrue(resources.refs.isEmpty())
        resources.register(AbrPatternReader.Pattern("second", "Paper", 1, 1, byteArrayOf(15)))
        assertEquals(mapOf("second" to ref), resources.refs)
    }

    @Test
    fun `long and unsafe names reserve safe unique filenames without losing custom groups`() = runBlocking {
        assertEquals(BrushGroupIds.IMPORTED, AbrBrushImport("Favorites.abr", null, store).group)
        assertEquals(BrushGroupIds.IMPORTED, AbrBrushImport("最近.abr", null, store).group)
        val batch = AbrBrushImport("A/B?.abr", " 我的画笔 ", store)
        assertEquals("我的画笔", batch.group)
        val name = "字".repeat(66) + "🖌".repeat(30)
        val presets = listOf(name, name, "线/条\u0000", "线:条?").map {
            AbrParser.AbrPresetInfo(it, isComputed = true)
        }
        val installed = batch.install(AbrParser.AbrParseResult(6, 2, emptyList(), presets), dir, policy)
        assertEquals(4, installed.distinctBy { it.name }.size)
        assertEquals("线_条_", installed[2].name)
        assertEquals("线_条_ (A_B_)", installed[3].name)
        installed.forEach {
            assertFalse(it.name.contains('\ufffd'))
            assertTrue("${it.name}.kpp.tmp".toByteArray().size <= 255)
            assertTrue(File(dir, "${it.name}.kpp").isFile)
        }
        open()
        installed.forEach { assertEquals(it, BrushIdentity.entry(it.id)) }
    }

    @Test
    fun `rejected imports never replace a target or leave a new identity or snapshot`() {
        val converted = AbrPresetConverter.convert(AbrParser.AbrPresetInfo("A"), "A", null, "", emptyMap(), "A")
        fun install(name: String, data: ByteArray = converted.kppBytes) =
            BrushImportPipeline.importAbr(name, data, JSONObject(), AbrPresetConverter.CONVERTER_VERSION, "A.abr", dir)
        val id = install("Original")
        val target = File(dir, "Original.kpp")
        val before = target.readBytes()
        val snapshots = PresetSnapshotStore.importedDir(id).parentFile!!
        val directories = snapshots.list()!!.toSet()
        assertThrows(IOException::class.java) { install("Invalid", byteArrayOf(1, 2)) }
        assertThrows(IOException::class.java) { install("../Outside") }
        assertThrows(IOException::class.java) { install("Original") }
        // The original identity still owns this name even on a case-sensitive filesystem.
        assertThrows(IOException::class.java) { install("ORIGINAL") }
        assertArrayEquals(before, target.readBytes())
        assertEquals(directories, snapshots.list()!!.toSet())
        assertEquals(setOf("Original.kpp"), dir.list()!!.toSet())
        open()
        assertEquals(id, BrushIdentity.all().single().id)
        assertArrayEquals(before, PresetSnapshotStore.read(id))
    }
}
