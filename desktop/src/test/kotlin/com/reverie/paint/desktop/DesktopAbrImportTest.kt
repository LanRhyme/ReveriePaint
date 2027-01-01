// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopAbrFixture.Tip
import com.reverie.paint.desktop.DesktopAbrFixture.computed
import com.reverie.paint.desktop.DesktopAbrFixture.guiProof
import com.reverie.paint.desktop.DesktopAbrFixture.legacy
import com.reverie.paint.desktop.DesktopAbrFixture.modern
import com.reverie.paint.desktop.DesktopAbrFixture.sampled
import com.reverie.paint.desktop.DesktopAbrFixture.unsupported
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.brushResources
import java.nio.file.Files
import kotlin.test.*

class DesktopAbrImportTest {
    private val root = Files.createTempDirectory("abr-import-").toFile()
    private val assets = DesktopBrushAssets(root)
    private val store = assets.tips
    private val nib = Tip("a", 3, byteArrayOf(0, 127, -1))

    @AfterTest fun close() {
        root.deleteRecursively()
    }

    private fun pack(bytes: ByteArray, name: String = "Signed.abr") = root.resolve(name).apply { writeBytes(bytes) }

    private fun rejected(error: FileError, block: () -> Unit) {
        assertEquals(error, assertFailsWith<FileFailure> { block() }.issue)
        assertTrue(store.restore().isEmpty())
    }

    @Test fun inclinedAbrTipsKeepIndependentFloorsAndRoundTripNextToPressureOnlyBrushes() {
        val file = pack(modern(DesktopAbrFixture.inclined(), computed()))
        val result = readAbrStamps(listOf(file), emptyList())
        val (inclined, pressure) = result.batch.entries
        val preset = assertNotNull(inclined.preset)
        val floor = mapOf(
            StampAxisChannel.Size to .2f, StampAxisChannel.Opacity to .34f,
            StampAxisChannel.Flow to .5f, StampAxisChannel.Ratio to .45f,
        )
        assertEquals(5, preset.tilt.size)
        for ((key, value) in floor) {
            val curve = preset.tilt.getValue(key)
            assertEquals(BrushSensor.TILT_ELEVATION.id, curve.sensorId)
            assertEquals(value, curve.evaluate(0f))
            assertEquals(1f, curve.evaluate(1f))
        }
        assertEquals(BrushSensor.TILT_DIRECTION.id, preset.tilt.getValue(StampAxisChannel.Rotation).sensorId)
        assertEquals(.1f, preset.variation.sizeJitter)
        assertEquals(1f, preset.sizeMinimum)
        assertEquals(1f, preset.opacityMinimum)
        assertEquals(1f, preset.flowMinimum)
        assertNotNull(DesktopStampStore(root).commitImport(emptyList(), result.batch))
        val library = StudioStamps().also(DesktopStampStore(root)::restore).items
        assertEquals(preset, library.single { it.id == inclined.id }.preset)
        assertEquals(pressure.preset, library.single { it.id == pressure.id }.preset)
    }

    @Test fun portableDabsRetainDynamicsAndUseOneStepForAllFourScatteredImpressions() {
        val file = pack(modern(DesktopAbrFixture.variation(), computed()))
        val result = readAbrStamps(listOf(file), emptyList())
        assertEquals(0, result.skipped)
        val (dynamic, plain) = result.batch.entries
        assertEquals("Breeze", dynamic.name)
        assertEquals(.46f, dynamic.spacing)
        assertEquals(.64f, dynamic.scatter)
        assertFalse(dynamic.scatterBothAxes)
        assertEquals(15f, dynamic.angle)
        val preset = assertNotNull(dynamic.preset)
        assertEquals(.2f, preset.sizeMinimum)
        assertEquals(.34f, preset.opacityMinimum)
        assertEquals(.5f, preset.flowMinimum)
        val expected = StampVariation(
            roundnessMinimum = .45f, sizeJitter = .25f, angleJitter = .14f, roundnessJitter = .24f,
            opacityJitter = .31f, flowJitter = .08f, scatterCount = 4, scatterPressure = true,
            followDirection = true, flipXJitter = true, flipYJitter = true,
        )
        assertEquals(expected, preset.variation)
        assertContentEquals(
            floatArrayOf(.45f, .25f, .14f, .24f, .31f, .08f, 4f, 1f, 1f, 1f, 1f),
            preset.variation.stampVariationPacket(),
        )
        assertNull(assertNotNull(plain.preset).variation.stampVariationPacket())
    }

    @Test fun portableBatchKeepsPressureMinimaAndBuildsAnUnrotatedEllipticalMask() {
        val file = pack(guiProof())
        val result = readAbrStamps(listOf(file), listOf("Slanted Ink", "Twin Stamp"))
        assertEquals(0, result.skipped)
        val stamps = result.batch.entries
        assertEquals(listOf("Slanted Ink (2)", "Twin Nib", "Twin Stamp (2)"), stamps.map { it.name })
        assertEquals(stamps.map { it.id }.toSet(), result.batch.masks.keys)
        val (slant, nib, stamp) = stamps
        assertEquals(512 to 256, slant.width to slant.height)
        assertEquals(-35f, slant.angle)
        assertEquals(.1f, slant.spacing)
        assertEquals(StampPreset(64f, .85f, .7f, .2f, .3f, .4f), slant.preset)
        val ellipse = result.batch.masks.getValue(slant.id)
        assertEquals(512 * 256, ellipse.size)
        assertEquals(0, ellipse.first().toInt())
        assertEquals(255, ellipse[128 * 512 + 256].toInt() and 255)
        assertEquals(24 to 16, nib.width to nib.height)
        assertEquals(StampPreset(48f, 1f, 1f, 1f, 1f, 1f), nib.preset)
        assertEquals(.12f, nib.spacing)
        assertEquals(36f, assertNotNull(stamp.preset).diameter)
        assertEquals(1.5f, stamp.spacing)
        assertEquals(90f, stamp.angle)
        assertNotEquals(nib.id, stamp.id)
        val mask = result.batch.masks.getValue(nib.id)
        assertContentEquals(mask, result.batch.masks.getValue(stamp.id))
        assertEquals(listOf(255, 0, 168), listOf(3, 8, 12).map { mask[24 * it + 16].toInt() and 255 })
        assertEquals(listOf(file), root.listFiles()?.toList())
    }

    @Test fun descriptorOrderWinsOverStorageOrderAndOnlyReferencedDistinctImagesAreInstalled() {
        // Byte-identical 3x1 and 1x3 images are different tips. One more UUID aliases the 3x1 image.
        val vertical = nib.copy(id = "b", width = 1)
        val ignored = Tip("ignored", 2, byteArrayOf(-1, 0))
        val file = pack(modern(
            sampled("First", "b"), computed(), sampled("Second", "a"), sampled("Alias", "c"), unsupported(),
            tips = listOf(nib, ignored, nib.copy(id = "c"), vertical),
        ))
        val transfer = readAbrBrushes(file, 4, assets)
        assertEquals(1, transfer.skipped)
        assertEquals(listOf("First", "Slanted Ink", "Second", "Alias"), transfer.brushes.map { it.copy.name })
        val settings = transfer.brushes.map {
            assertEquals(ABR_FACTORY_PRESET, it.copy.source)
            assertEquals(it.importedDefaults, it.settings)
            assertNotNull(it.settings)
        }
        val resources = settings.map { it.preset.dynamics.brushResources() }
        assertTrue(resources[1].isEmpty())
        assertEquals(resources[2], resources[3])
        assertNotEquals(resources[0], resources[2])
        assertEquals(2, transfer.tips.size)
        assertEquals(transfer.tips, store.restore())
        assertEquals(transfer.tips.keys, resources.flatten().map { it.removePrefix("brushes/") }.toSet())
        for ((index, tip) in listOf(0 to vertical, 2 to nib)) {
            val filename = resources[index].single().removePrefix("brushes/")
            val decoded = readImageTip(store.image(filename), filename)
            assertEquals(tip.width, decoded.width)
            assertContentEquals(tip.pixels, decoded.mask)
        }
        val round = settings[1]
        assertEquals(64f, round.size)
        assertEquals(.85f, round.opacity)
        assertEquals(.7f, round.preset.flow)
        assertEquals(-35f, round.preset.angle)
        val curves = round.preset.dynamics.options
        assertEquals(.2f, curves.getValue("Size").evaluate(0f))
        assertEquals(.3f, curves.getValue("Opacity").evaluate(0f))
        assertEquals(.4f, curves.getValue("Flow").evaluate(0f))
    }

    @Test fun unsupportedToolsDoNotConsumeCapacityOrManufactureMasksForTheComputedPaintop() {
        val file = pack(modern(unsupported(), computed()))
        val existing = List(StudioStamps.MAX_STAMPS - 1) { "Old $it" }
        val stamps = readAbrStamps(listOf(file), existing)
        assertEquals(1, stamps.skipped)
        assertEquals("Slanted Ink", stamps.batch.entries.single().name)
        val transfer = readAbrBrushes(file, 1, assets)
        assertEquals(1, transfer.skipped)
        assertTrue(transfer.tips.isEmpty())
        assertTrue(assertNotNull(transfer.brushes.single().settings).preset.dynamics.brushResources().isEmpty())
        assertTrue(store.restore().isEmpty())
    }

    @Test fun numericNamesKeepTheirPackAcrossLibraryEditsRestartAndReimport() {
        val pens = pack(modern(
            sampled(" 1 ", "a"), sampled("星芒笔刷", "a"), tips = listOf(nib),
        ), "Pens.abr")
        val ink = pack(modern(
            sampled("1", "a"), sampled("4ever", "a"), tips = listOf(nib),
        ), "Ink.ABR")
        val names = listOf("Pens_1", "星芒笔刷", "Ink_1", "4ever")
        val first = readAbrStamps(listOf(pens, ink), emptyList()).batch
        assertEquals(names, first.entries.map { it.name })
        assertEquals(names, listOf(pens, ink).flatMap { file ->
            readAbrBrushes(file, 2, assets).brushes.map { it.copy.name }
        })

        val writer = DesktopStampStore(root)
        val stamps = StudioStamps()
        assertNotNull(writer.commitImport(emptyList(), first)).invoke(stamps)
        assertTrue(stamps.setScatter(.75f))
        writer.save(stamps)
        val reader = DesktopStampStore(root)
        val restored = StudioStamps().also(reader::restore)
        val existing = restored.items.map { it.name }
        assertEquals(names, existing)
        val again = readAbrStamps(listOf(pens), existing).batch
        assertNotNull(reader.commitImport(restored.items, again)).invoke(restored)
        assertEquals(names + listOf("Pens_1 (2)", "星芒笔刷 (2)"), restored.items.map { it.name })
        assertEquals(.75f, restored.items.first().scatter)
        assertEquals(0f, restored.current?.scatter)
    }

    @Test fun aNumericPackNameIsNotRepeatedOnAnUnnamedBrush() {
        val file = pack(modern(sampled("", "a"), sampled("2", "a"), tips = listOf(nib)), "2026.abr")
        val names = listOf("2026 1", "2026_2")
        assertEquals(names, readAbrStamps(listOf(file), emptyList()).batch.entries.map { it.name })
        assertEquals(names, readAbrBrushes(file, 2, assets).brushes.map { it.copy.name })
    }

    @Test fun legacyNamesAndSpacingSurviveBothImportPaths() {
        for (version in 1..2) {
            val file = pack(legacy(version), "Graphite.ABR")
            val name = if (version == 1) "Graphite 1" else "石墨🎨"
            val stamps = readAbrStamps(listOf(file), emptyList()).batch
            val stamp = stamps.entries.single()
            assertEquals(name, stamp.name)
            assertEquals(.42f, stamp.spacing)
            assertEquals(3f, assertNotNull(stamp.preset).diameter)
            assertContentEquals(nib.pixels, stamps.masks.getValue(stamp.id))
            val brush = readAbrBrushes(file, 1, assets).brushes.single()
            assertEquals(name, brush.copy.name)
            val settings = assertNotNull(brush.settings)
            assertEquals(.42f, settings.preset.spacing)
            assertEquals(3f, settings.size)
            val key = settings.preset.dynamics.brushResources().single().removePrefix("brushes/")
            assertContentEquals(nib.pixels, readImageTip(store.image(key), name).mask)
        }
    }

    @Test fun limitsCountPresetsAcrossFilesEvenWhenAllOfThemReuseOneSample() {
        val count = StudioStamps.MAX_STAMPS
        val file = pack(modern(*Array(count) { sampled("Nib $it", "a") }, tips = listOf(nib)))
        val extra = pack(legacy(1), "Extra.abr")
        val full = readAbrStamps(listOf(file), emptyList()).batch
        assertEquals(count, full.entries.size)
        assertEquals(count, full.masks.size)
        rejected(FileError.LIMIT) { readAbrStamps(listOf(file), listOf("Existing")) }
        rejected(FileError.LIMIT) { readAbrStamps(listOf(extra, file), emptyList()) }
        rejected(FileError.LIMIT) { readAbrBrushes(file, count - 1, assets) }
        assertEquals(setOf(file, extra), root.listFiles()?.toSet())
    }

    @Test fun onlyReferencedSamplesMustDepositInkAndAnEmptyOneRejectsTheWholeSelection() {
        val empty = Tip("empty", 2, ByteArray(4))
        val file = pack(modern(computed(), tips = listOf(empty)))
        assertEquals("Slanted Ink", readAbrStamps(listOf(file), emptyList()).batch.entries.single().name)
        assertTrue(readAbrBrushes(file, 1, assets).tips.isEmpty())
        val broken = pack(modern(
            sampled("First", "a"), sampled("Blank", "empty"), tips = listOf(nib, empty),
        ))
        rejected(FileError.FEATURES) { readAbrStamps(listOf(broken), emptyList()) }
        rejected(FileError.FEATURES) { readAbrBrushes(broken, 2, assets) }
        assertEquals(listOf(broken), root.listFiles()?.toList())
    }

    @Test fun duplicateUnicodeNamesAndOutOfRangeGeometryRespectBothEngineLimits() {
        // Cutting four characters to add " (2)" must never leave half a surrogate pair.
        val prefix = "X".repeat(BrushCatalog.MAX_NAME - 5)
        val name = prefix + "🎨abc"
        val file = pack(modern(
            sampled(name, "a", diameter = 900, spacing = 1, angle = 270),
            sampled(name, "a", spacing = 400, angle = -225), tips = listOf(nib),
        ))
        val stamps = readAbrStamps(listOf(file), emptyList()).batch.entries
        val expected = listOf(name, prefix + " (2)")
        assertEquals(expected, stamps.map { it.name })
        assertEquals(listOf(.05f, 2f), stamps.map { it.spacing })
        assertEquals(listOf(-90f, 135f), stamps.map { it.angle })
        assertEquals(900f, assertNotNull(stamps.first().preset).diameter)
        val transfer = readAbrBrushes(file, 2, assets)
        assertEquals(expected, transfer.brushes.map { it.copy.name })
        assertEquals(2, transfer.approximate)
        val settings = transfer.brushes.map { assertNotNull(it.settings) }
        assertEquals(listOf(.04f, 2.5f), settings.map { it.preset.spacing })
        assertEquals(listOf(-90f, 135f), settings.map { it.preset.angle })
        assertEquals(900f, settings.first().size)
    }

    @Test fun invalidReferencesAndLateCorruptionNeverPublishEarlierTips() {
        val single = sampled("Real", "a")
        val good = pack(legacy(1), "Good.abr")
        for (bad in listOf(
            modern(single, sampled("Missing", "b"), tips = listOf(nib)),
            modern(single, tips = listOf(nib, nib)),
            modern(single, tips = listOf(nib)) + byteArrayOf(0),
        )) {
            val broken = pack(bad)
            rejected(FileError.DAMAGED) { readAbrStamps(listOf(good, broken), emptyList()) }
            rejected(FileError.DAMAGED) { readAbrBrushes(broken, 8, assets) }
        }
        val unusable = pack(modern(unsupported(), tips = listOf(nib)))
        rejected(FileError.FEATURES) { readAbrStamps(listOf(unusable), emptyList()) }
        rejected(FileError.FEATURES) { readAbrBrushes(unusable, 1, assets) }
        assertEquals(setOf(good, unusable), root.listFiles()?.toSet())
    }
}
