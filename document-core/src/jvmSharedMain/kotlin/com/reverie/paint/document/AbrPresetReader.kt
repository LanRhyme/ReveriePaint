// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.EOFException
import java.io.File
import java.nio.charset.CharacterCodingException

/** Read a Photoshop brush collection without creating files or retaining its full-resolution samples. */
object AbrPresetReader {
    const val MAX_PRESETS = 1024
    private const val MAX_FILE_BYTES = 384L * 1024 * 1024

    data class Result(val presets: List<AbrPresetInfo>, val skipped: Int, val hasDescriptor: Boolean)

    enum class TipIssue { DUPLICATE, MISSING }

    class TipException(val issue: TipIssue) : IllegalArgumentException(issue.name)

    /** List supported presets in source order without decoding tip pixels or textures. */
    fun inspect(file: File, basePackName: String): Result = withSource(file, basePackName) { source ->
        directory(source, basePackName).result
    }

    /**
     * Reopen the collection and select zero-based positions in [inspect]'s supported preset list.
     * Unselected entries do not count as skipped. Each required primary or dual sample is staged
     * once in file order. As with [readFile], publish the staged assets only after this returns.
     */
    fun readSelected(
        file: File,
        basePackName: String,
        selection: Set<Int>,
        maxPresets: Int,
        onPattern: ((AbrPatternReader.Pattern) -> Unit)?,
        emit: (AbrSampleReader.Sample) -> Unit,
    ): Result {
        if (selection.size !in 1..minOf(maxPresets, AbrSampleReader.MAX_TIPS)) fail(ProjectIssue.LIMIT)
        val positions = selection.toSet()
        return withSource(file, basePackName) { source ->
            val directory = directory(source, basePackName, collectPatterns = onPattern != null)
            val all = directory.result
            valid(positions.all { it in all.presets.indices })
            val presets = all.presets.filterIndexed { index, _ -> index in positions }
            val needed = buildSet<String> {
                for (preset in presets) {
                    preset.tipUuid?.let { add(it) }
                    preset.dualBrush?.tipUuid?.let { add(it) }
                }
            }
            val samples = directory.samples.values.filter { it.id in needed }
            if (samples.size != needed.size) throw TipException(TipIssue.MISSING)
            if (samples.sumOf { it.pixels } > AbrSampleReader.MAX_TOTAL_PIXELS) fail(ProjectIssue.LIMIT)
            for (sample in samples) sample.decode(emit)
            directory.readPatterns(source, presets, onPattern)
            all.copy(presets = presets)
        }
    }

    /**
     * [emit] is a staging callback, not a commit. A later section may invalidate the batch.
     * Bind every non-computed preset by its exact tipUuid, never by preset or emission order.
     * An unsupported tool is counted in [Result.skipped] and may leave an empty result.
     */
    fun readFile(
        file: File,
        basePackName: String,
        maxPresets: Int = MAX_PRESETS,
        emit: (AbrSampleReader.Sample) -> Unit,
    ): Result = readWithPatterns(file, basePackName, maxPresets, null, emit)

    /**
     * Like [readFile], with a staging callback for optional textures. Only decode patterns
     * requested by supported presets after validating the descriptor and the collection size.
     * Missing, ambiguous or malformed patterns are omitted. Callback failures propagate.
     */
    fun readWithPatterns(
        file: File,
        basePackName: String,
        maxPresets: Int = MAX_PRESETS,
        onPattern: ((AbrPatternReader.Pattern) -> Unit)?,
        emit: (AbrSampleReader.Sample) -> Unit,
    ): Result {
        if (maxPresets <= 0) fail(ProjectIssue.LIMIT)
        return withSource(file, basePackName) { source ->
            val directory = directory(source, basePackName, collectPatterns = onPattern != null, emit = emit)
            val presets = directory.result.presets
            if (presets.size > maxPresets) fail(ProjectIssue.LIMIT)
            directory.readPatterns(source, presets, onPattern)
            directory.result
        }
    }

    private inline fun withSource(file: File, basePackName: String, read: (AbrSampleInput) -> Result): Result {
        if (basePackName.length > 1024) fail(ProjectIssue.LIMIT)
        valid(file.isFile)
        file.inputStream().channel.use { channel ->
            val size = channel.size()
            if (size > MAX_FILE_BYTES) fail(ProjectIssue.LIMIT)
            valid(size >= 4)
            return read(AbrSampleInput.paged(channel, size))
        }
    }

    /** Records are only valid during [withSource]. The public result retains no file handles. */
    private class Directory(
        val result: Result,
        val samples: Map<String, AbrSampleReader.Record>,
        private val patternSections: List<LongRange>,
    ) {
        fun readPatterns(
            source: AbrSampleInput, presets: List<AbrPresetInfo>, emit: ((AbrPatternReader.Pattern) -> Unit)?,
        ) {
            if (emit == null || patternSections.isEmpty()) return
            val needed = presets.mapNotNullTo(mutableSetOf()) {
                it.texture?.patternUuid?.takeIf(String::isNotBlank)
            }
            AbrPatternReader(source).readReferenced(patternSections, needed, emit)
        }
    }

    private fun directory(
        source: AbrSampleInput, basePackName: String, collectPatterns: Boolean = false,
        emit: ((AbrSampleReader.Sample) -> Unit)? = null,
    ): Directory {
        val version = source.u16(0)
        val legacyCount = if (version == 1 || version == 2) source.u16(2) else 0
        if (legacyCount > MAX_PRESETS) fail(ProjectIssue.LIMIT)
        val samples = linkedMapOf<String, AbrSampleReader.Record>()
        val declared = mutableMapOf<String, Int>()
        var descriptor: LongRange? = null
        val patternSections = if (collectPatterns) mutableListOf<LongRange>() else null
        // Whole-pack reads retain their original streaming callbacks and 64-sample cap.
        val maxTips = if (emit == null) MAX_PRESETS else AbrSampleReader.MAX_TIPS
        AbrSampleReader.scanPresets(source, basePackName, maxTips, visit = { sample ->
            if (samples.put(sample.id, sample) != null) throw TipException(TipIssue.DUPLICATE)
            // Anonymous samples can form standalone brushes, never descriptor references.
            if (sample.uuid.isNotEmpty()) declared[sample.uuid] = sample.index
            if (emit != null) sample.decode(emit)
        }, descriptor = { start, end ->
            valid(descriptor == null && end > start)
            if (end - start > AbrDescriptorCursor.MAX_RAW_BYTES) fail(ProjectIssue.LIMIT)
            descriptor = start until end
        }, patternSections = patternSections)

        val section = descriptor
        val result = if (section == null) {
            supported(legacyCount > 0 || samples.isNotEmpty())
            val presets = samples.values.map { sample ->
                AbrPresetInfo(
                    name = sample.name.ifBlank { "$basePackName ${sample.index}" },
                    tipUuid = sample.id, tipIndex = sample.index,
                    diameter = maxOf(sample.width, sample.height).toDouble(), spacing = sample.spacing,
                )
            }
            Result(presets, (legacyCount - presets.size).coerceAtLeast(0), false)
        } else {
            val root = readDescriptor(source, section)
            val count = root.brushes().size
            valid(count > 0)
            if (count > MAX_PRESETS) fail(ProjectIssue.LIMIT)
            val presets = AbrPresetMapping(strict = true).extract(root, declared, basePackName)
            Result(presets, count - presets.size, true)
        }
        return Directory(result, samples, patternSections.orEmpty())
    }

    private fun readDescriptor(source: AbrSampleInput, section: LongRange): AbrDescriptorNode {
        val cursor = AbrDescriptorCursor(source, section.first, section.last + 1, strict = true)
        return try {
            supported(cursor.readInt32() == 16)
            cursor.readDescriptor().also { valid(cursor.pos == cursor.limit) }
        } catch (_: EOFException) {
            fail(ProjectIssue.DAMAGED)
        } catch (_: CharacterCodingException) {
            fail(ProjectIssue.DAMAGED)
        }
    }
}
