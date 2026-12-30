// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.LayerComp
import java.nio.file.Files
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.test.*

class LayerCompExportTest {
    private val directory = Files.createTempDirectory("paint-comp").toFile()
    private val png = directory.resolve("one.PNG")
    private val zip = directory.resolve("all.Zip")
    private val author = AuthorProfile(name = "Artist 李")
    private val blue = LayerComp("../A\\B", mapOf("upper" to CompLayer(true, CompStyle(128, "normal"))))
    private val red = LayerComp(blue.name, mapOf("lower" to CompLayer(true)))
    private val items = listOf(blue, red)

    @BeforeTest fun open() {
        val layers = listOf(
            LayerInfo(0, "Ink", true, 255, uuid = "lower"),
            LayerInfo(0, "Ink", false, 255, uuid = "upper"),
        )
        val pixels = arrayOf(IntArray(18) { 0xffff0000.toInt() }, IntArray(18) { if (it == 0) 0 else 0xff0000ff.toInt() })
        assertTrue(Core.replaceDocument(6, 3, layers, pixels, 0))
        assertTrue(Core.setSelection(1, 0, 2, 1))
    }

    @AfterTest fun close() {
        Core.closeDocument()
        directory.deleteRecursively()
    }

    private fun verifyPng(bytes: ByteArray, isBlue: Boolean, signed: Boolean) {
        val image = ImageIO.read(bytes.inputStream())
        assertEquals(6, image.width)
        assertEquals(3, image.height)
        val expected = if (isBlue) 0x800000ff.toInt() else 0xffff0000.toInt()
        assertEquals(if (isBlue) 0 else expected, image.getRGB(0, 0))
        assertEquals(expected, image.getRGB(5, 2))
        MemoryCacheImageInputStream(bytes.inputStream()).use { assertEquals(600, it.physicalDpi(true)) }
        assertEquals(signed, author.name in bytes.decodeToString())
    }

    @Test fun singleFileSuggestionsProtectWindowsDeviceNamesAndMultibyteSuffixes() {
        assertEquals("_A_B.png", blue.suggestedPngName())
        assertEquals("comp.png", blue.copy(name = " ... ").suggestedPngName())
        assertEquals("Company.png", blue.copy(name = "Company").suggestedPngName())
        for (name in listOf("CON", "aux", "Lpt9..red", "COM1", "NUL .old", "prn", "com²")) {
            assertEquals("_$name.png", blue.copy(name = name).suggestedPngName())
        }
        val long = blue.copy(name = "🎨".repeat(80)).suggestedPngName()
        assertEquals("🎨".repeat(62) + ".png", long)
        assertTrue(long.encodeToByteArray().size <= 255)
    }

    @Test fun singlePngUsesTheRequestedCompAndRespectsAuthorOptOut() {
        val before = Core.info()
        val progress = mutableListOf<Int>()
        png.writeText("replace me")
        assertTrue(exportLayerComps(
            png, FileVersion.observe(png), listOf(blue), false, 600, author.copy(enabled = false),
            { progress.add(it) }, { false },
        ))
        verifyPng(png.readBytes(), isBlue = true, signed = false)
        assertEquals(listOf(1), progress)
        assertEquals(before, Core.info())
        assertEquals(0xffff0000.toInt(), Core.pick(5, 2))
    }

    @Test fun archiveRetainsOrderDpiAndAuthorWithoutLeakingPixelsOrChangingTheLiveCanvas() {
        val before = Core.info()
        val progress = mutableListOf<Int>()
        val all = items + blue.copy(name = "CON. ") + red.copy(name = "🎨".repeat(80))
        assertTrue(exportLayerComps(zip, null, all, true, 600, author, { progress.add(it) }, { false }))
        assertEquals(listOf(1, 2, 3, 4), progress)
        ZipFile(zip).use { archive ->
            val entries = archive.entries().asSequence().toList()
            assertEquals(
                listOf("001__A_B.png", "002__A_B.png", "003_CON.png", "004_" + "🎨".repeat(61) + ".png"),
                entries.map { it.name },
            )
            entries.forEachIndexed { index, entry ->
                assertTrue(entry.name.encodeToByteArray().size <= 255)
                verifyPng(archive.getInputStream(entry).use { it.readBytes() }, index % 2 == 0, signed = true)
            }
        }
        assertEquals(before, Core.info())
        assertEquals(0xffff0000.toInt(), Core.pick(5, 2))
    }

    @Test fun cancellationAndUnmatchedCompKeepExistingFilesAndDiscardPartialArchives() {
        val before = Core.info()
        zip.writeText("old")
        val version = FileVersion.observe(zip)
        var position = 0
        assertFalse(exportLayerComps(zip, version, items, true, 300, null, { position = it }, { position == 2 }))
        assertEquals(2, position)
        assertFalse(exportLayerComps(png, null, listOf(blue), false, 300, null, { fail("cancelled") }, { true }))
        val invalid = LayerComp("Removed", mapOf("missing" to CompLayer(true)))
        assertEquals(FileError.TRANSFER, assertFailsWith<FileFailure> {
            exportLayerComps(zip, version, listOf(blue, invalid), true, 300, null, {}, { false })
        }.issue)
        assertEquals("old", zip.readText())
        assertEquals(listOf(zip), directory.listFiles()!!.toList())
        assertEquals(before, Core.info())
    }

    @Test fun lateDestinationAndConcurrentEditsCannotBeOverwritten() {
        val selected = FileVersion.observe(zip)
        zip.writeText("late")
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            exportLayerComps(zip, selected, items, true, 300, null, { fail("stale") }, { false })
        }.issue)
        val updated = FileVersion.observe(zip)
        assertEquals(FileError.CHANGED, assertFailsWith<FileFailure> {
            exportLayerComps(zip, updated, items, true, 300, null, { if (it == 2) zip.writeText("edited") }, { false })
        }.issue)
        assertEquals("edited", zip.readText())
        assertEquals(listOf(zip), directory.listFiles()!!.toList())
    }

    @Test fun mismatchedExtensionInvalidDpiAndInvalidCountsAreFailuresNotCancellation() {
        assertEquals(FileError.EXTENSION, assertFailsWith<FileFailure> {
            exportLayerComps(png, null, items, true, 300, null, {}, { false })
        }.issue)
        for (bad in listOf(emptyList(), items)) {
            assertEquals(FileError.TRANSFER, assertFailsWith<FileFailure> {
                exportLayerComps(png, null, bad, false, 300, null, {}, { false })
            }.issue)
        }
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> {
            exportLayerComps(png, null, listOf(blue), false, 0, null, {}, { false })
        }.issue)
        assertTrue(directory.listFiles()!!.isEmpty())
    }
}
