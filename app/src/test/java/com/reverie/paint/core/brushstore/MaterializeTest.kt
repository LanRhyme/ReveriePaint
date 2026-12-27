/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.core.KppHelper
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** materialize / 启动编排（W-04）：快照不变、有效文件随覆盖变化、清空覆盖后回到快照字节 */
class MaterializeTest {
    private lateinit var tmp: File
    private lateinit var presetDir: File
    private val stems = listOf("b)_Basic-5_Size_Opacity", "c)_Pencil-3_Large_4B", "y)_Texture_Reptile")

    @Before
    fun setUp() {
        tmp = Files.createTempDirectory("mat").toFile()
        presetDir = File(tmp, "paintoppresets").apply { mkdirs() }
        BrushStoreBootstrap.resetForTest()
    }

    @After
    fun tearDown() {
        tmp.walkBottomUp().forEach { it.setWritable(true) }
        tmp.deleteRecursively()
        BrushStoreBootstrap.resetForTest()
    }

    private fun assets(): Map<String, ByteArray> = stems.associate { "$it.kpp" to KppFixtures.bytes(it) }

    @Test
    fun `启动编排安装出厂快照、注册内置并生成有效文件`() {
        val ok = BrushStoreBootstrap.run(tmp, presetDir, installStamp = "1", readAssets = ::assets, migrate = { true })
        assertTrue(ok)
        for (s in stems) {
            assertEquals("builtin:$s", BrushIdentity.idForName(s))
            assertArrayEquals(KppFixtures.bytes(s), File(presetDir, "$s.kpp").readBytes())
        }
        // 再次启动：stamp 未变不读资产
        val ok2 = BrushStoreBootstrap.run(tmp, presetDir, "1", readAssets = { error("不应读资产") }, migrate = { true })
        assertTrue(ok2)
    }

    @Test
    fun `迁移未完成时不进入就绪`() {
        assertFalse(BrushStoreBootstrap.run(tmp, presetDir, "1", ::assets, migrate = { false }))
    }

    @Test
    fun `覆盖改变有效文件不改快照，清空覆盖回到快照字节，未变时不重写`() {
        BrushStoreBootstrap.run(tmp, presetDir, "1", ::assets, migrate = { true })
        val id = "builtin:${stems[0]}"
        val snapMd5 = BrushDiagnostics.md5(PresetSnapshotStore.read(id)!!)
        val xml = com.reverie.paint.core.KppHelper.readPresetXml(PresetSnapshotStore.read(id)!!, true)!!
        BrushOverrideStore.replace(id, OverrideFixtures.overrides(OverrideFixtures.editsFor(xml)))
        val r1 = EffectivePresetBuilder.materialize(id, presetDir)!!
        assertTrue(r1.written)
        assertNotEquals(snapMd5, r1.md5)
        assertEquals(snapMd5, BrushDiagnostics.md5(PresetSnapshotStore.read(id)!!))
        assertFalse(EffectivePresetBuilder.materialize(id, presetDir)!!.written)
        BrushOverrideStore.clear(id)
        val r2 = EffectivePresetBuilder.materialize(id, presetDir)!!
        assertTrue(r2.written)
        assertEquals(snapMd5, r2.md5)
        assertEquals(snapMd5, BrushDiagnostics.md5(File(presetDir, "${stems[0]}.kpp").readBytes()))
        assertFalse(File(presetDir, "${stems[0]}.kpp.tmp").exists())
    }

    @Test
    fun `快照与目标文件 mtime 与 size 一致时命中快检且不重算 md5`() {
        BrushStoreBootstrap.run(tmp, presetDir, "1", ::assets, migrate = { true })
        val id = "builtin:${stems[0]}"
        val target = File(presetDir, "${stems[0]}.kpp")
        val snap = PresetSnapshotStore.snapshotFile(id)!!
        // 首次物化必须把目标 mtime 对齐快照，否则下次启动命中不了快检
        assertEquals(snap.length(), target.length())
        assertEquals(snap.lastModified(), target.lastModified())

        val res = EffectivePresetBuilder.materialize(id, presetDir)!!
        assertFalse(res.written)
        // 快检命中不构建字节、不计算 md5，以此与"构建后发现字节未变"区分开
        assertTrue(res.md5.isEmpty())
    }

    @Test
    fun `目标 mtime 漂移时绕过快检并重新对齐时间戳`() {
        BrushStoreBootstrap.run(tmp, presetDir, "1", ::assets, migrate = { true })
        val id = "builtin:${stems[0]}"
        val target = File(presetDir, "${stems[0]}.kpp")
        val snap = PresetSnapshotStore.snapshotFile(id)!!
        assertTrue(target.setLastModified(snap.lastModified() - 60_000L))

        val res = EffectivePresetBuilder.materialize(id, presetDir)!!
        assertFalse(res.written) // 有效字节本来就和快照一致
        assertTrue(res.md5.isNotEmpty()) // 走了完整构建（md5 非空）
        assertArrayEquals(snap.readBytes(), target.readBytes())
        // 构建后重新对齐 mtime，下一次启动才能继续命中快检
        assertEquals(snap.lastModified(), target.lastModified())
    }

    @Test
    fun `texture followed by masking keeps the enabled flag through Krita preset cleanup`() {
        val edits = BrushOverrideStore.Overrides(
            controls = mapOf(
                ControlId.TEXTURE_ENABLED.key to true,
                ControlId.TEXTURE_PATTERN.key to "InkPaw.png",
                ControlId.MASKING_ENABLED.key to true,
                ControlId.MASKING_TIP_ASSET.key to "Fireworks.png",
            ),
        )
        val bytes = EffectivePresetBuilder.build(KppFixtures.bytes("Basic_circle"), "kpp", edits)
        val xml = requireNotNull(KppHelper.readPresetXml(bytes))
        val loaded = kritaPatternCleanup(xml)
        assertEquals(xml, loaded)
        val params = PresetPropertyMap.readParams(loaded)
        assertTrue(params.maskingEnabled)
        assertEquals("Fireworks.png", params.maskingTipAsset)
        assertTrue(params.textureEnabled)
        assertEquals("InkPaw.png", params.texturePattern)
    }

    @Test
    fun `imported and restored snapshots with empty pattern digests are repaired once on reload`() {
        BrushStoreBootstrap.run(tmp, presetDir, "1", ::assets, migrate = { true })
        val id = BrushIdentity.newImportedId()
        BrushIdentity.register(BrushIdentity.Entry(id, "Legacy", "kpp", BrushIdentity.Kind.IMPORTED))
        val xml = """<Preset name="Legacy" paintopid="paintbrush">
            <param type="string" name="Texture/Pattern/PatternMD5"><![CDATA[]]></param>
            <param type="string" name="MaskingBrush/Enabled"><![CDATA[true]]></param>
            <param type="string" name="Other"><![CDATA[]]></param>
        </Preset>""".trimIndent()
        assertFalse(KppXml.getBool(kritaPatternCleanup(xml), "MaskingBrush/Enabled", false))
        val legacy = KppHelper.replacePresetXml(KppFixtures.bytes("Basic_circle"), xml)
        PresetSnapshotStore.putImported(id, "kpp", legacy, JSONObject())
        val restoredId = BrushIdentity.builtinId(stems.first())
        PresetSnapshotStore.replaceForRestore(restoredId, "kpp", legacy)
        assertRepairsOnce(id, legacy)
        assertRepairsOnce(restoredId, legacy)
    }

    private fun assertRepairsOnce(id: String, legacy: ByteArray) {
        val target = EffectivePresetBuilder.targetFile(presetDir, BrushIdentity.entry(id)!!)
        target.writeBytes(legacy)
        assertTrue(target.setLastModified(PresetSnapshotStore.snapshotFile(id)!!.lastModified()))
        val repaired = EffectivePresetBuilder.materialize(id, presetDir)!!
        assertTrue(repaired.written)
        val loaded = kritaPatternCleanup(KppHelper.readPresetXml(target.readBytes())!!)
        assertTrue(KppXml.getBool(loaded, "MaskingBrush/Enabled", false))
        assertEquals("", KppXml.get(loaded, "Texture/Pattern/PatternMD5"))
        assertTrue(loaded.contains("""name="Other"><![CDATA[]]>"""))
        assertArrayEquals(legacy, PresetSnapshotStore.read(id))
        assertTrue(EffectivePresetBuilder.materialize(id, presetDir)!!.md5.isEmpty())
    }

    // QImageReader flattens the XML before KisPaintOpPreset::loadFromDevice removes broken pattern digests.
    private fun kritaPatternCleanup(xml: String): String {
        val pattern = Regex(
            """<param (?:type="string" )?name="Texture/Pattern/PatternMD5"(?: type="string")?>""" +
                """<!\[CDATA\[(.+?)\]\]></param>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        val match = pattern.find(xml) ?: return xml
        if (match.groupValues[1].all { it.isLetterOrDigit() || it in "+/=" }) return xml
        return xml.removeRange(match.range)
    }
}
