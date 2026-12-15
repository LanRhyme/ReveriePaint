/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** MyPaint 笔刷 zip: 子目录 .myb + order.conf 分组 + `_prev.png` 图标 */
class MyPaintZipImportTest {
    private lateinit var root: File
    private lateinit var presetDir: File
    private lateinit var brushDir: File
    private lateinit var patternDir: File

    private val myb = """{"version":3,"setting":{"radius_logarithm":{"base_value":2.1}}}""".toByteArray()
    private val icon = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGP4z8DwHwAFAAH/iZk9HQAAAABJRU5ErkJggg==",
    )

    @Before
    fun setUp() {
        root = Files.createTempDirectory("mypaint_zip").toFile()
        presetDir = File(root, "paintoppresets").apply { mkdirs() }
        brushDir = File(root, "brushes").apply { mkdirs() }
        patternDir = File(root, "patterns").apply { mkdirs() }
        BrushStoreBootstrap.resetForTest()
        BrushStoreBootstrap.run(root, presetDir, true, "1", { emptyMap() }, migrate = { true })
    }

    @After
    fun tearDown() {
        BrushStoreBootstrap.resetForTest()
        root.walkBottomUp().forEach { it.setWritable(true) }
        root.deleteRecursively()
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((n, b) in entries) {
                z.putNextEntry(ZipEntry(n))
                z.write(b)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun myPaintPackage(): ByteArray = zip(
        "order.conf" to """
            # this file saves brush groups and order
            Group: Tone
            pencils/Pencil A
            pencils/Pencil B
            Group: Inks
            inks/Ink 1
        """.trimIndent().toByteArray(),
        "pencils/Pencil A.myb" to myb,
        "pencils/Pencil A_prev.png" to icon,
        "pencils/Pencil B.myb" to myb,
        "pencils/Pencil B_prev.png" to icon,
        "inks/Ink 1.myb" to myb,
        "inks/Ink 1_prev.png" to icon,
        "extra/Unlisted.myb" to myb,
        "extra/Unlisted.png" to icon,
    )

    @Test
    fun `imports nested myb files with order conf groups and prev png icons`() {
        val result = BrushImportPipeline.importArchive(
            "MyPaint Pack.zip", myPaintPackage(), presetDir, brushDir, patternDir,
        )
        assertEquals(4, result.imported.size)
        val tags = result.imported.associate { it.wantedName to it.tag }
        assertEquals("Tone", tags["Pencil A"])
        assertEquals("Tone", tags["Pencil B"])
        assertEquals("Inks", tags["Ink 1"])
        assertNull("未在 order.conf 中列出的笔刷回落到默认分组", tags["Unlisted"])
        assertTrue(result.imported.all { it.id != null })

        for (name in listOf("Pencil A", "Pencil B", "Ink 1")) {
            assertTrue("$name 预设应落盘", File(presetDir, "$name.myb").isFile)
            assertArrayEquals("$name 应带 _prev.png 图标", icon, File(presetDir, "${name}_prev.png").readBytes())
        }
        // 无 order.conf 提及的笔刷也可用同目录同名 .png 作为图标
        assertTrue(File(presetDir, "Unlisted.myb").isFile)
        assertArrayEquals(icon, File(presetDir, "Unlisted_prev.png").readBytes())
    }

    @Test
    fun `parseArchive also exposes groups for preview consumers`() {
        val parsed = BrushImportPipeline.parseArchive(myPaintPackage(), "MyPaint Pack.zip")
        assertEquals(4, parsed.presets.size)
        val tags = parsed.presets.associate { it.wantedName to it.tag }
        assertEquals("Tone", tags["Pencil A"])
        assertEquals("Tone", tags["Pencil B"])
        assertEquals("Inks", tags["Ink 1"])
        assertNull(tags["Unlisted"])
        assertTrue(parsed.resources.isEmpty())
    }

    @Test
    fun `collision rename keeps the icon sidecar in sync with the final name`() {
        BrushImportPipeline.importFile("Pencil A.myb", myb, presetDir)
        val result = BrushImportPipeline.importArchive(
            "MyPaint Pack.zip", myPaintPackage(), presetDir, brushDir, patternDir,
        )
        val renamed = result.imported.first { it.wantedName == "Pencil A" }
        assertEquals("Pencil A (MyPaint Pack)", renamed.name)
        assertTrue(File(presetDir, "Pencil A (MyPaint Pack).myb").isFile)
        assertArrayEquals(
            icon,
            File(presetDir, "Pencil A (MyPaint Pack)_prev.png").readBytes(),
        )
        // 原预设不被覆盖：保留原有文件，也没有凭空多出图标
        assertTrue(File(presetDir, "Pencil A.myb").isFile)
        assertTrue(!File(presetDir, "Pencil A_prev.png").exists())
    }

    @Test
    fun `mypaint package without order conf still imports myb and icon`() {
        val bytes = zip(
            "brushes/Plain.myb" to myb,
            "brushes/Plain_prev.png" to icon,
        )
        val result = BrushImportPipeline.importArchive(
            "Plain.zip", bytes, presetDir, brushDir, patternDir,
        )
        val imported = result.imported.single()
        assertEquals("Plain", imported.name)
        assertNull(imported.tag)
        assertNotNull(File(presetDir, "Plain.myb").takeIf { it.isFile })
        assertArrayEquals(icon, File(presetDir, "Plain_prev.png").readBytes())
    }
}
