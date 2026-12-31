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
        if (maxPresets <= 0 || basePackName.length > 1024) fail(ProjectIssue.LIMIT)
        valid(file.isFile)
        file.inputStream().channel.use { channel ->
            val size = channel.size()
            if (size > MAX_FILE_BYTES) fail(ProjectIssue.LIMIT)
            valid(size >= 4)
            val source = AbrSampleInput.paged(channel, size)
            val version = source.u16(0)
            val legacyCount = if (version == 1 || version == 2) source.u16(2) else 0
            if (legacyCount > MAX_PRESETS) fail(ProjectIssue.LIMIT)
            val candidates = mutableListOf<AbrPresetInfo>()
            val declared = mutableMapOf<String, Int>()
            val identifiers = mutableSetOf<String>()
            var descriptor: LongRange? = null
            val patternSections = if (onPattern != null) mutableListOf<LongRange>() else null

            AbrSampleReader.scanPresets(source, basePackName, emit = { sample ->
                val id = sample.uuid.ifEmpty { "tip_${sample.index}" }
                if (!identifiers.add(id)) throw TipException(TipIssue.DUPLICATE)
                // An anonymous record can make its own standalone preset. A descriptor must
                // never match a fabricated id, even if its sampledData happens to look like one.
                if (sample.uuid.isNotEmpty()) declared[id] = sample.index
                val name = sample.name.ifBlank { "$basePackName ${sample.index}" }
                candidates += AbrPresetInfo(
                    name = name, tipUuid = id, tipIndex = sample.index,
                    diameter = maxOf(sample.width, sample.height).toDouble(), spacing = sample.spacing,
                )
                if (id == sample.uuid) emit(sample) else emit(
                    AbrSampleReader.Sample(
                        id, sample.index, sample.width, sample.height, sample.depth, sample.data, name, sample.spacing,
                    ),
                )
            }, descriptor = { start, end ->
                valid(descriptor == null && end > start)
                if (end - start > AbrDescriptorCursor.MAX_RAW_BYTES) fail(ProjectIssue.LIMIT)
                descriptor = start until end
            }, patternSections = patternSections)

            val section = descriptor
            if (section == null) {
                supported(legacyCount > 0 || candidates.isNotEmpty())
                if (candidates.size > maxPresets) fail(ProjectIssue.LIMIT)
                return Result(candidates, (legacyCount - candidates.size).coerceAtLeast(0), false)
            }

            val root = readDescriptor(source, section)
            val count = root.brushes().size
            valid(count > 0)
            if (count > MAX_PRESETS) fail(ProjectIssue.LIMIT)
            val presets = AbrPresetMapping(strict = true).extract(root, declared, basePackName)
            if (presets.size > maxPresets) fail(ProjectIssue.LIMIT)
            if (onPattern != null && !patternSections.isNullOrEmpty()) {
                val needed = presets.mapNotNullTo(mutableSetOf()) {
                    it.texture?.patternUuid?.takeIf(String::isNotBlank)
                }
                AbrPatternReader(source).readReferenced(patternSections, needed, onPattern)
            }
            return Result(presets, count - presets.size, true)
        }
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
