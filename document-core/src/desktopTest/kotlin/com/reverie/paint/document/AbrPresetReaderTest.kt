// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.AbrPresetReader.TipException
import com.reverie.paint.document.AbrPresetReader.TipIssue
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic Photoshop records, independent of optional brush packs and either drawing engine. */
class AbrPresetReaderTest {
    private val file = Files.createTempFile("preset", ".abr").toFile()

    @AfterTest fun close() {
        Files.deleteIfExists(file.toPath())
    }

    private fun read(
        content: ByteArray, capacity: Int = AbrPresetReader.MAX_PRESETS,
        emit: (AbrSampleReader.Sample) -> Unit = {},
    ): AbrPresetReader.Result {
        file.writeBytes(content)
        return AbrPresetReader.readFile(file, "纸", capacity, emit)
    }

    private fun rejected(content: ByteArray, issue: ProjectIssue = ProjectIssue.DAMAGED) {
        assertEquals(issue, assertFailsWith<ProjectFormatException> { read(content) }.issue)
    }

    private fun inspect() = AbrPresetReader.inspect(file, "纸")

    private fun selected(
        positions: Set<Int>, capacity: Int = 64,
        pattern: ((AbrPatternReader.Pattern) -> Unit)? = null,
        emit: (AbrSampleReader.Sample) -> Unit = {},
    ) = AbrPresetReader.readSelected(file, "纸", positions, capacity, pattern, emit)

    @Test fun legacyNamesSpacingAndBoundSamplesSurvivePassingOverComputedRecords() {
        for (version in 1..2) {
            val masks = mutableMapOf<String, ByteArray>()
            val result = read(legacy(version)) { masks[it.uuid] = it.data }
            assertEquals(1, result.skipped)
            assertFalse(result.hasDescriptor)
            val preset = result.presets.single()
            assertEquals(if (version == 1) "纸 2" else "签字笔🎨", preset.name)
            assertEquals(.42, preset.spacing)
            assertEquals(3.0, preset.diameter)
            assertEquals("v${version}_tip_2", preset.tipUuid)
            assertFalse(preset.isComputed)
            assertContentEquals(byteArrayOf(0, 91, -1), masks[preset.tipUuid])
            rejected(legacy(version).dropLast(1).toByteArray())
        }
    }

    @Test fun bareSamplesHaveUniqueReproducibleKeysAcrossSectionsForEverySupportedHeader() {
        for (version in 6..10) for (subversion in 1..2) {
            val blocks = sections(
                "samp" to sample("", subversion), "patt" to byteArrayOf(0, 1, 2),
                "samp" to (sample("", subversion) + sample("real", subversion)),
            )
            val data = modern(blocks, version, subversion)
            val ids = mutableListOf<String>()
            val result = read(data) { ids += it.uuid }
            assertEquals(listOf("tip_1", "tip_2", "real"), ids)
            assertEquals(ids, result.presets.map { it.tipUuid })
            assertEquals(listOf("纸 1", "纸 2", "纸 3"), result.presets.map { it.name })
            assertTrue(result.presets.all { it.spacing == .25 && it.diameter == 3.0 })
            assertEquals(result, read(data))
            assertFalse(result.hasDescriptor)
            assertEquals(0, result.skipped)
        }
    }

    @Test fun selectingLegacyPresetsKeepsOriginalNumbersNamesAndSkippedCount() {
        for (version in 1..2) {
            file.writeBytes(legacy(version, samples = 66))
            val all = inspect()
            assertEquals(66, all.presets.size)
            assertEquals(1, all.skipped)
            val seen = mutableListOf<AbrSampleReader.Sample>()
            val result = selected(linkedSetOf(65, 0), capacity = 2) { seen.add(it) }
            assertEquals(all.copy(presets = listOf(all.presets.first(), all.presets.last())), result)
            assertEquals(listOf(2, 67), seen.map { it.index })
            assertEquals(listOf("v${version}_tip_2", "v${version}_tip_67"), seen.map { it.uuid })
            val names = if (version == 1) listOf("纸 2", "纸 67") else List(2) { "签字笔🎨" }
            assertEquals(names, seen.map { it.name })
            assertTrue(seen.all { it.spacing == .42 })
        }
    }

    @Test fun largeSampleOnlyPacksHaveBoundedDirectoriesAndKeepAnonymousIdsAcrossSections() {
        val record = sample("")
        fun records(count: Int) = bytes { repeat(count) { write(record) } }
        val data = modern(sections("samp" to records(64), "samp" to records(960)))
        rejected(data, ProjectIssue.LIMIT)
        val all = inspect()
        assertEquals(1024, all.presets.size)
        val seen = mutableListOf<AbrSampleReader.Sample>()
        val result = selected(linkedSetOf(1023, 64, 63), 3) { seen.add(it) }
        assertEquals(listOf("tip_64", "tip_65", "tip_1024"), seen.map { it.uuid })
        assertEquals(listOf("纸 64", "纸 65", "纸 1024"), seen.map { it.name })
        assertEquals(seen.map { it.uuid }, result.presets.map { it.tipUuid })
        assertEquals(0, result.skipped)
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            AbrSampleReader.readFile(file, "mask") {}
        }.issue)
        for (overflow in listOf(data + section("samp", record), legacy(1, samples = 1024))) {
            file.writeBytes(overflow)
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { inspect() }.issue)
        }
    }

    @Test fun selectedDescriptorEntriesKeepSourceOrderAndOnlyStageTheirOwnDependencies() {
        val desc = collection(
            brush("skip", obj("computedBrush"), "toolOptions" to obj("MixB")),
            sampled("unused", "unselected"),
            dual("main", "aux", "pair", "useTexture" to bool(true), "Txtr" to obj("pattern", "Idnt" to text("ink"))),
            brush("circle", obj("computedBrush")), sampled("main", "alias"), textured("paper"),
        )
        val data = modern(sections(
            "samp" to sample("aux", highDepth = true) + sample("unused"),
            "Pat3" to pattern("paper") + pattern("ink"), "desc" to desc, "samp" to sample("main"),
        ))
        val all = read(data)
        assertEquals(all, inspect())
        val tips = mutableListOf<AbrSampleReader.Sample>()
        val patterns = mutableListOf<String>()
        val result = selected(linkedSetOf(3, 2, 1), 3, { patterns.add(it.uuid) }) { tips.add(it) }
        assertEquals(all.copy(presets = all.presets.subList(1, 4)), result)
        assertEquals(1, result.skipped)
        assertEquals(listOf("pair", "circle", "alias"), result.presets.map { it.name })
        assertEquals(3, result.presets.first().tipIndex)
        assertEquals("aux", result.presets.first().dualBrush?.tipUuid)
        assertEquals(listOf("aux", "main"), tips.map { it.uuid })
        assertContentEquals(byteArrayOf(0, -128, -1), tips.first().data)
        assertEquals(listOf("ink"), patterns)
        assertTrue(selected(setOf(2), 1, { error("No texture") }) { error("No tip") }.presets.single().isComputed)
    }

    @Test fun sixtyFourSelectedPresetsCanEachHaveAnIndependentSecondaryTip() {
        val samples = bytes {
            repeat(65) { write(sample("m$it")) }
            repeat(65) { write(sample("d$it")) }
        }
        val desc = collection(*Array(65) { dual("m$it", "d$it", "brush $it") })
        file.writeBytes(modern(sections("desc" to desc, "samp" to samples)))
        val all = inspect()
        val seen = mutableListOf<String>()
        val result = selected((1..64).toSet()) { seen += it.uuid }
        assertEquals(all.copy(presets = all.presets.drop(1)), result)
        assertEquals((1..64).map { "m$it" } + (1..64).map { "d$it" }, seen)
        for ((positions, limit) in listOf(
            emptySet<Int>() to 1, setOf(0) to 0, setOf(0, 1) to 1, (0..64).toSet() to 1024,
        )) {
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
                selected(positions, limit) { error("Invalid selection") }
            }.issue)
        }
        file.writeBytes(modern(section("samp", sample("new"))))
        for (position in listOf(-1, 64)) {
            assertEquals(ProjectIssue.DAMAGED, assertFailsWith<ProjectFormatException> {
                selected(setOf(position)) { error("Stale index") }
            }.issue)
        }
        assertEquals("new", selected(setOf(0)).presets.single().tipUuid)
    }

    @Test fun damagedCompressedTipsAreDecodedOnlyWhenReferencedAndNeverBorrowFollowingPixels() {
        val desc = collection(sampled("good", "good"), sampled("bad", "bad"), dual("good", "bad", "pair"))
        for (body in listOf(byteArrayOf(0, 2, -5, 8), byteArrayOf(0, 6, -2, 8))) {
            val records = sample("bad", plane = packedPlane(3, 1, body)) + sample("good")
            val data = modern(sections("samp" to records, "desc" to desc))
            rejected(data)
            assertEquals(3, inspect().presets.size)
            val seen = mutableListOf<String>()
            selected(setOf(0)) { seen += it.uuid }
            assertEquals(listOf("good"), seen)
            for (position in 1..2) {
                assertEquals(ProjectIssue.DAMAGED, assertFailsWith<ProjectFormatException> {
                    selected(setOf(position))
                }.issue)
            }
        }
        val truncated = sample("bad").dropLast(4).toByteArray()
        file.writeBytes(modern(sections("samp" to truncated, "samp" to sample("outside"))))
        assertEquals(ProjectIssue.DAMAGED, assertFailsWith<ProjectFormatException> { inspect() }.issue)
    }

    @Test fun onlySelectedUniqueTipsSpendTheCumulativePixelBudget() {
        val packed = bytes {
            repeat(2048) { writeShort(128) }
            repeat(2048 * 64) { writeByte(-127); writeByte(63) }
        }
        val plane = packedPlane(8192, 2048, packed)
        val samples = bytes {
            repeat(9) { write(sample("large$it", plane = plane)) }
            write(sample("tiny"))
        }
        file.writeBytes(modern(section("samp", samples)))
        assertEquals(10, inspect().presets.size)
        selected(setOf(9)) { assertEquals("tiny", it.uuid) }
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
            selected((0..8).toSet()) { error("Budget must be checked before the first allocation") }
        }.issue)
        val oversized = sample("large", plane = packedPlane(8192, 2049, packed))
        file.writeBytes(modern(section("samp", oversized)))
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { inspect() }.issue)
    }

    @Test fun computedOnlyAndMixedCollectionsBindExactIdentifiersWithoutUsingPositions() {
        val circle = brush("圆", obj("computedBrush", "Dmtr" to unit(32.5), "Hrdn" to number(47)))
        val desc = section("desc", collection(circle))
        val computed = read(modern(desc)) { error("Calculated brushes have no sample") }
        assertTrue(computed.hasDescriptor)
        assertNull(computed.presets.single().tipUuid)
        assertTrue(computed.presets.single().isComputed)
        assertEquals(.47, computed.presets.single().hardness)
        assertEquals(32.5, computed.presets.single().diameter)
        val order = collection(sampled("B", "β"), circle, sampled("A", "甲"), sampled("B", "second"))
        val samples = sections("samp" to sample("A"), "samp" to sample("B"))
        for (blocks in listOf(section("desc", order) + samples, samples + section("desc", order))) {
            val ids = mutableListOf<String>()
            val result = read(modern(blocks)) { ids += it.uuid }
            assertEquals(listOf("A", "B"), ids)
            assertEquals(listOf("β", "圆", "甲", "second"), result.presets.map { it.name })
            assertEquals(listOf("B", null, "A", "B"), result.presets.map { it.tipUuid })
            assertEquals(2, result.presets.first().tipIndex)
            assertEquals(64.0, result.presets.first().diameter)
        }
    }

    @Test fun highDepthRleUsesTheSameCoverageAsTheMaskOnlyReader() {
        val compressed = sample("packed", highDepth = true)
        val data = modern(sections("samp" to compressed, "desc" to collection(sampled("packed", "16 bit"))))
        val masks = mutableListOf<AbrSampleReader.Sample>()
        val result = read(data) { masks.add(it) }
        val sample = masks.single()
        assertEquals("packed", result.presets.single().tipUuid)
        assertEquals(16, sample.depth)
        assertContentEquals(byteArrayOf(0, -128, -1), sample.data)
        AbrSampleReader.readFile(file, "mask") { assertContentEquals(sample.data, it.data) }
    }

    @Test fun rawPhotoshopControlsRetainTheirMeaningAndFlagSubstitutedBlendModes() {
        val tip = obj(
            "computedBrush", "Dmtr" to unit(222.0), "Spcn" to number(7), "Angl" to number(-42),
            "Hrdn" to number(68), "Rndn" to number(40), "flipX" to bool(true),
        )
        fun record(rawMode: String) = brush(
            "压力", tip,
            "toolOptions" to obj(
                "PbTl", "brushPreset" to bool(true), "Opct" to number(90), "flow" to number(40),
                "Md  " to mode(rawMode),
            ),
            "useTipDynamics" to bool(true),
            "szVr" to obj("brVr", "bVTy" to number(2), "Mnm " to number(0), "jitter" to number(20)),
            "minimumDiameter" to number(70),
            "useScatter" to bool(true), "Cnt " to number(3), "bothAxes" to bool(true),
            "scatterDynamics" to obj("brVr", "jitter" to number(50)),
            "useTexture" to bool(true), "textureScale" to unit(198.0),
            "useDualBrush" to bool(true), "dualBrush" to obj("dual", "Brsh" to tip),
        )
        val desc = collection(record("Mltp"), record("notKnown"))
        val (first, second) = read(modern(section("desc", desc))).presets
        assertEquals(222.0, first.diameter)
        assertEquals(.07, first.spacing)
        assertEquals(-42.0, first.angle)
        assertEquals(.68, first.hardness)
        assertEquals(.4, first.roundness)
        assertTrue(first.flipX)
        assertFalse(first.flipXJitter)
        assertTrue(first.pressureSize)
        assertEquals(.7, first.minDiameterRatio)
        assertEquals(.2, first.sizeJitter)
        assertEquals("PbTl", first.toolClass)
        assertEquals(.9, first.toolOpacity)
        assertEquals(.4, first.toolFlow)
        assertEquals(.5, first.scatter)
        assertEquals(3, first.scatterCount)
        assertTrue(first.scatterBothAxes)
        assertEquals(1.98, first.texture?.scale)
        assertEquals(-42.0, first.dualBrush?.angle)
        assertEquals("multiply", first.compositeOp)
        assertFalse(first.compositeApproximate)
        assertEquals("normal", second.compositeOp)
        assertTrue(second.compositeApproximate)
    }

    @Test fun unsupportedToolsAndTipKindsAreCountedWithoutInventingAnotherBrush() {
        val tip = obj("computedBrush")
        val unsupported = arrayOf(
            brush("mixer", tip, "toolOptions" to obj("MixB")),
            brush("smudge", tip, "toolOptions" to obj("SmTl")),
            brush("bristles", obj("bristleBrush")),
        )
        fun records(vararg entries: ByteArray) = modern(section("desc", collection(*entries)))
        val empty = read(records(*unsupported))
        assertEquals(3, empty.skipped)
        assertTrue(empty.presets.isEmpty())
        val mixed = read(records(*unsupported, brush("usable", tip)), 1)
        assertEquals(3, mixed.skipped)
        assertEquals("usable", mixed.presets.single().name)
    }

    @Test fun referencesFailDistinctlyForDuplicatesMissingAndFabricatedIds() {
        fun check(expected: TipIssue, vararg sections: Pair<String, ByteArray>) {
            val data = modern(sections(*sections))
            assertEquals(expected, assertFailsWith<TipException> { read(data) }.issue)
            assertEquals(expected, assertFailsWith<TipException> { inspect() }.issue)
            assertEquals(expected, assertFailsWith<TipException> { selected(setOf(0)) }.issue)
        }
        val one = "samp" to sample("id")
        check(TipIssue.DUPLICATE, one, one)
        check(TipIssue.DUPLICATE, "samp" to sample("") + sample("tip_1"))
        check(TipIssue.MISSING, one, "desc" to collection(sampled("other", "bad")))
        check(TipIssue.MISSING, one, "desc" to collection(brush("missing", obj("sampledBrush"))))
        check(TipIssue.MISSING, "samp" to sample(""), "desc" to collection(sampled("tip_1", "invented")))
        check(TipIssue.MISSING, "desc" to collection(sampled("id", "unbound")))
    }

    @Test fun malformedDescriptorsNeverSilentlyDowngradeAndMaskReadersStillSkipThem() {
        val sample = section("samp", sample("ok"))
        val desc = collection(sampled("ok", "one"))
        fun test(body: ByteArray, issue: ProjectIssue = ProjectIssue.DAMAGED) {
            val data = modern(sample + section("desc", body))
            rejected(data, issue)
            val ids = mutableListOf<String>()
            AbrSampleReader.readFile(file, "mask") { ids.add(it.uuid) }
            assertEquals(listOf("ok"), ids)
        }
        test(byteArrayOf(0, 1))
        test(desc.copyOf(desc.size - 1))
        test(desc + byteArrayOf(0))
        test(collection(brush("bad", obj("computedBrush", "Dmtr" to text("12")))))
        test(collection(brush("bad", obj("computedBrush", "Dmtr" to unit(Double.NaN)))))
        test(collection(brush("dup", obj("computedBrush"), "Nm  " to text("also"))))
        test(collection(brush("bad", obj("computedBrush", "sampledData" to text("ok")))))
        test(collection(brush("bad", obj("computedBrush"), "airbrush" to tag("bool", byteArrayOf(2)))))
        test(collection(tag("????", byteArrayOf())), ProjectIssue.FEATURES)
        test(collection(text("wrong type")))
        test(collection(obj("brushPreset", "Nm  " to text("no brush"))))
        test(collection())
        test(desc.copyOf().apply { this[3] = 17 }, ProjectIssue.FEATURES)
        rejected(modern(sample + section("desc", desc) + section("desc", desc)))
    }

    @Test fun enforcesNestedAndAggregateBudgetsWithoutTrustingSignedCounts() {
        var nested = text("data")
        repeat(34) { nested = list(nested) }
        rejected(modern(section("desc", collection(nested))), ProjectIssue.LIMIT)
        val impossible = tag("VlLs", bytes { writeInt(-1) })
        rejected(modern(section("desc", collection(impossible))), ProjectIssue.LIMIT)
        val hugeString = tag("TEXT", bytes { writeInt(65_537) })
        rejected(modern(section("desc", collection(hugeString))), ProjectIssue.LIMIT)
        val many = collection(*Array(1025) { brush("x", obj("computedBrush")) })
        rejected(modern(section("desc", many)), ProjectIssue.LIMIT)
        assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { inspect() }.issue)
        val two = collection(brush("one", obj("computedBrush")), brush("two", obj("computedBrush")))
        val data = modern(section("desc", two))
        for (capacity in 0..1) {
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> { read(data, capacity) }.issue)
        }
        val samples = bytes { repeat(64) { write(sample("")) } }
        rejected(modern(sections("samp" to samples, "samp" to sample(""))), ProjectIssue.LIMIT)
        val sections = bytes { repeat(4097) { write(section("patt", byteArrayOf())) } }
        rejected(modern(sections), ProjectIssue.LIMIT)
    }

    @Test fun callerFailuresAreNotSwallowedAndChannelsCloseImmediately() {
        val data = modern(section("samp", sample("test")))
        val error = IllegalStateException("cancelled")
        assertTrue(error === assertFailsWith<IllegalStateException> { read(data) { throw error } })
        assertTrue(error === assertFailsWith<IllegalStateException> { selected(setOf(0)) { throw error } })
        assertTrue(file.delete())
        var staged = 0
        assertFailsWith<ProjectFormatException> { read(data + byteArrayOf(0)) { staged++ } }
        assertEquals(1, staged)
        assertTrue(file.delete())
    }

    @Test fun patternSectionsOnEitherSideOfTheDescriptorBindOnceByIdIncludingWordAlignedBlocks() {
        val descriptor = section("desc", collection(
            textured("paper"), textured("paper"), textured("missing"), textured("unused", "SmTl"),
        ))
        for (key in listOf("patt", "Patt", "Pat ", "Pat2", "Pat3")) {
            val patternBlock = section(key, pattern("PAPER") + pattern("paper") + pattern("unused"))
            for (blocks in listOf(patternBlock + descriptor, descriptor + patternBlock)) {
                val content = modern(section("misc", byteArrayOf(1)) + blocks)
                val expected = read(content)
                val seen = mutableListOf<AbrPatternReader.Pattern>()
                val result = AbrPresetReader.readWithPatterns(file, "纸", onPattern = { seen.add(it) }) {}
                assertEquals(expected, result)
                assertEquals(3, result.presets.size)
                assertEquals(1, result.skipped)
                val p = seen.single()
                assertEquals("paper", p.uuid)
                assertEquals("纹纸🎨", p.name)
                assertEquals(1, p.width)
                assertEquals(1, p.height)
                assertContentEquals(byteArrayOf(91), p.data)
            }
        }
    }

    @Test fun patternsReuseGrayAndPackBitsConversionAtBothDepths() {
        val gray = byteArrayOf(0, -128, -1)
        val shortGray = byteArrayOf(0, 0, 64, 0, -128, 0)
        val desc = collection(textured("8"), textured("16"), textured("8r"), textured("16r"))
        val rows = byteArrayOf(0, 4, 0, 2, 2) + gray + byteArrayOf(-2, 56)
        val input = sections(
            "patt" to pattern("8", gray, width = 3),
            "Pat2" to pattern("16", shortGray, width = 3, depth = 16),
            "desc" to desc,
            "Pat3" to pattern("8r", rows, width = 3, height = 2, rle = true),
            "Patt" to pattern("16r", byteArrayOf(0, 7, 5) + shortGray, width = 3, depth = 16, rle = true),
        )
        val seen = patterns(input).associateBy { it.uuid }
        assertEquals(setOf("8", "16", "8r", "16r"), seen.keys)
        for (id in listOf("8", "16", "16r")) {
            val entry = seen.getValue(id)
            assertEquals(3, entry.width)
            assertEquals(1, entry.height)
            assertContentEquals(gray, entry.data)
        }
        val repeated = seen.getValue("8r")
        assertEquals(2, repeated.height)
        assertContentEquals(gray + byteArrayOf(56, 56, 56), repeated.data)
    }

    @Test fun ambiguousAndDamagedTexturesLeaveOtherPatternsAndPrimaryBrushesUsable() {
        val ids = listOf("duplicate", "short", "run", "literal", "over", "bounds", "unbound", "valid")
        val descriptor = collection(*ids.map { textured(it) }.toTypedArray())
        val damaged = pattern("short", depth = 16) +
            pattern("run", byteArrayOf(0, 2, -1, 11), rle = true) +
            pattern("literal", byteArrayOf(0, 2, 0, 12), width = 2, rle = true) +
            pattern("over", extraLength = 4) +
            pattern("bounds", left = Int.MAX_VALUE)
        val body = sections(
            "patt" to pattern("duplicate"),
            "desc" to descriptor,
            "Pat2" to damaged + pattern("duplicate") + pattern("valid"),
            "Pat3" to pattern("duplicate"),
        )
        assertEquals(listOf("valid"), patterns(body).map { it.uuid })
        assertEquals(ids, read(modern(body)).presets.map { it.texture?.patternUuid })
    }

    @Test fun optionalPatternLimitsPreventExpansionAndIncompleteDuplicateIndexes() {
        // 64 run pairs per row describe 8192 pixels. The last row crosses the 16 Mi-pixel limit.
        val h = 2049
        val packed = bytes {
            repeat(h) { writeShort(128) }
            repeat(h * 64) { writeByte(-127); writeByte(8) }
        }
        val desc = section("desc", collection(textured("large"), textured("tiny")))
        val large = pattern("large", packed, width = 8192, height = h, rle = true)
        val tiny = pattern("tiny")
        assertEquals(listOf("tiny"), patterns(desc + section("patt", large + tiny)).map { it.uuid })
        val unneeded = pattern("other")
        val tooMany = bytes {
            write(tiny)
            repeat(4095) { write(unneeded) }
            write(tiny)
        }
        assertTrue(patterns(desc + section("patt", tooMany)).isEmpty())
        val brokenIndex = tiny + bytes { writeInt(Int.MAX_VALUE) } + tiny
        assertTrue(patterns(desc + section("patt", brokenIndex)).isEmpty())
    }

    @Test fun noTextureEmissionBeforeValidationOrForMaskImportsAndCallerFailuresPropagate() {
        val record = section("patt", pattern("id"))
        val sample = section("samp", sample("ok"))
        assertTrue(patterns(record + sample).isEmpty())
        val desc = section("desc", collection(textured("id"), sampled("ok", "ink")))
        val body = modern(record + sample + desc)
        file.writeBytes(body)
        var calls = 0
        assertFailsWith<ProjectFormatException> {
            AbrPresetReader.readWithPatterns(file, "pack", 1, { calls++ }) {}
        }
        assertEquals(0, calls)
        val error = IllegalStateException("cancelled")
        assertTrue(error === assertFailsWith<IllegalStateException> {
            AbrPresetReader.readWithPatterns(file, "pack", onPattern = { throw error }) {}
        })
        val masks = mutableListOf<String>()
        AbrSampleReader.readFile(file, "mask") { masks.add(it.uuid) }
        assertEquals(listOf("ok"), masks)
        assertTrue(file.delete())
    }

    private fun patterns(blocks: ByteArray): List<AbrPatternReader.Pattern> {
        file.writeBytes(modern(blocks))
        val seen = mutableListOf<AbrPatternReader.Pattern>()
        AbrPresetReader.readWithPatterns(file, "pack", onPattern = { seen.add(it) }) {}
        return seen
    }

    private fun textured(id: String, tool: String = "PbTl") = brush(
        "paper", obj("computedBrush"), "toolOptions" to obj(tool), "useTexture" to bool(true),
        "Txtr" to obj("pattern", "Nm  " to text("纹纸🎨"), "Idnt" to text(id)),
    )

    private fun pattern(
        id: String, payload: ByteArray = byteArrayOf(91), width: Int = 1, height: Int = 1,
        depth: Int = 8, rle: Boolean = false, extraLength: Int = 0, left: Int = 0,
    ) = bytes {
        val channels = bytes {
            writeInt(0)
            writeInt(0)
            writeInt(height)
            writeInt(width)
            writeInt(2)
            writeInt(0) // Absent first channel.
            writeInt(1)
            writeInt(23 + payload.size + extraLength)
            writeInt(depth)
            writeInt(0)
            writeInt(left)
            writeInt(height)
            writeInt(left + width)
            writeShort(depth)
            writeBoolean(rle)
            write(payload)
        }
        val body = bytes {
            writeInt(1)
            writeInt(if (depth == 16) 2 else 1)
            writeShort(height)
            writeShort(width)
            string("纹纸🎨")
            writeByte(id.length)
            writeBytes(id)
            writeInt(3)
            writeInt(channels.size)
            write(channels)
        }
        writeInt(body.size)
        write(body)
        repeat((4 - body.size % 4) % 4) { writeByte(0) }
    }

    private fun bytes(block: DataOutputStream.() -> Unit): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use(block)
        return buffer.toByteArray()
    }

    private fun DataOutputStream.string(value: String) {
        writeInt(value.length + 1)
        writeChars(value)
        writeShort(0)
    }

    private fun DataOutputStream.id(value: String) {
        writeInt(if (value.length == 4) 0 else value.length)
        writeBytes(value)
    }

    private fun DataOutputStream.mask(highDepth: Boolean = false) {
        writeInt(0)
        writeInt(0)
        writeInt(1)
        writeInt(3)
        if (highDepth) {
            writeShort(16)
            writeByte(1)
            write(byteArrayOf(0, 7, 5, 0, 0, 0x40, 0, -128, 0))
        } else {
            writeShort(8)
            writeByte(0)
            write(byteArrayOf(0, 91, -1))
        }
    }

    private fun legacy(version: Int, samples: Int = 1) = bytes {
        writeShort(version)
        writeShort(samples + 1)
        writeShort(1)
        writeInt(4)
        writeInt(0)
        val sampled = bytes {
            writeInt(0)
            writeShort(42)
            if (version == 2) string("签字笔🎨")
            write(ByteArray(9))
            mask()
        }
        repeat(samples) {
            writeShort(2)
            writeInt(sampled.size)
            write(sampled)
        }
    }

    private fun modern(blocks: ByteArray, version: Int = 10, subversion: Int = 2) = bytes {
        writeShort(version)
        writeShort(subversion)
        write(blocks)
    }

    private fun sections(vararg entries: Pair<String, ByteArray>) = bytes {
        for ((key, value) in entries) write(section(key, value))
    }

    private fun section(key: String, body: ByteArray) = bytes {
        writeBytes("8BIM$key")
        writeInt(body.size)
        write(body)
        if (body.size % 2 == 1) writeByte(0)
    }

    private fun packedPlane(width: Int, height: Int, data: ByteArray) = bytes {
        writeInt(0)
        writeInt(0)
        writeInt(height)
        writeInt(width)
        writeShort(8)
        writeByte(1)
        write(data)
    }

    private fun sample(
        uuid: String, subversion: Int = 2, highDepth: Boolean = false, plane: ByteArray? = null,
    ) = bytes {
        val record = bytes {
            writeByte(uuid.length)
            writeBytes(uuid)
            write(ByteArray((if (subversion == 1) 46 else 300) - uuid.length))
            if (plane == null) mask(highDepth) else write(plane)
        }
        writeInt(record.size)
        write(record)
        repeat((4 - record.size % 4) % 4) { writeByte(0) }
    }

    private fun descriptor(name: String, vararg fields: Pair<String, ByteArray>) = bytes {
        string("")
        id(name)
        writeInt(fields.size)
        for ((key, value) in fields) {
            id(key)
            write(value)
        }
    }

    private fun tag(type: String, content: ByteArray) = type.encodeToByteArray() + content

    private fun number(n: Int) = tag("long", bytes { writeInt(n) })

    private fun bool(on: Boolean) = tag("bool", bytes { writeBoolean(on) })

    private fun text(value: String) = tag("TEXT", bytes { string(value) })

    private fun unit(value: Double) = tag("UntF", bytes {
        writeBytes("#Pxl")
        writeDouble(value)
    })

    private fun mode(code: String) = tag("enum", bytes {
        id("BlnM")
        id(code)
    })

    private fun obj(name: String, vararg fields: Pair<String, ByteArray>) = tag("Objc", descriptor(name, *fields))

    private fun list(vararg values: ByteArray) = tag("VlLs", bytes {
        writeInt(values.size)
        for (v in values) write(v)
    })

    private fun brush(name: String, tip: ByteArray, vararg fields: Pair<String, ByteArray>) =
        obj("brushPreset", "Nm  " to text(name), "Brsh" to tip, *fields)

    private fun sampled(id: String, name: String) =
        brush(name, obj("sampledBrush", "sampledData" to text(id), "Dmtr" to unit(64.0)))

    private fun dual(primary: String, secondary: String, name: String, vararg fields: Pair<String, ByteArray>) =
        brush(
            name, obj("sampledBrush", "sampledData" to text(primary)), "useDualBrush" to bool(true),
            "dualBrush" to obj("dual", "Brsh" to obj("sampledBrush", "sampledData" to text(secondary))),
            *fields,
        )

    private fun collection(vararg presets: ByteArray) = bytes {
        writeInt(16)
        write(descriptor("root", "Brsh" to list(*presets)))
    }
}
