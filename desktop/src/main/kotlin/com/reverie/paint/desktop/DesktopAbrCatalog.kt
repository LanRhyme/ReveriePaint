// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.AbrPresetInfo
import com.reverie.paint.document.AbrPresetReader
import com.reverie.paint.document.abrPresetName
import com.reverie.paint.studio.StudioAbrChoice
import com.reverie.paint.studio.StudioStamps
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlin.math.roundToInt

/** Keep the actual ABR index, even if desktop omits a tool or the user filters the list. */
internal class AbrSelection(
    val version: FileVersion,
    val entries: List<IndexedValue<AbrPresetInfo>>,
) {
    val file: File get() = version.path.toFile()
}

internal fun File.abrVersion(expected: FileVersion? = null): FileVersion {
    if (!extension.equals("abr", true)) fail(FileError.EXTENSION)
    val version = FileVersion.observe(this, expected)
    valid(Files.isRegularFile(toPath(), NOFOLLOW_LINKS))
    checkFileSize(this)
    return version
}

/** Metadata only. Keep no file handles or sample buffers while the picker is open. */
internal class DesktopAbrCatalog private constructor(
    private val sources: List<AbrSelection>,
    private val existing: List<String>,
    private val skipped: Int,
) {
    val capacity = StudioStamps.MAX_STAMPS - existing.size
    val choices = sources.flatMap { source ->
        val file = source.file
        val base = file.abrBaseName()
        source.entries.map { (index, info) ->
            StudioAbrChoice(
                abrPresetName(info.name, base, index), file.name, index + 1,
                info.brushDiameter.roundToInt(), sampled = !info.isComputed,
            )
        }
    }
    val needsPicker get() = choices.size > capacity

    /** Selection indices refer to [choices]. The picker cannot reorder brushes or rename source entries. */
    fun prepare(selected: Set<Int>? = null): PreparedStamps = fileIO(FileError.DAMAGED) {
        if ((selected?.size ?: choices.size) !in 1..capacity) fail(FileError.LIMIT)
        if (selected != null) valid(selected.all { it in choices.indices })
        var offset = 0
        val included = if (selected == null) sources else sources.mapNotNull { source ->
            val subset = source.entries.filterIndexed { index, _ -> offset + index in selected }
            offset += source.entries.size
            if (subset.isEmpty()) null else AbrSelection(source.version, subset)
        }
        val staged = prepareAbrStamps(included, existing, skipped)
        // Editing the first file while a later one decodes invalidates the whole selection.
        included.forEach { it.version.checkCurrent() }
        staged
    }

    companion object {
        // Independent limits for the read-only directory and the working library of decoded brushes.
        private const val MAX_ENTRIES = 4096

        fun inspect(files: List<File>, existing: List<String>): DesktopAbrCatalog = fileIO(FileError.DAMAGED) {
            if (existing.size >= StudioStamps.MAX_STAMPS || files.size !in 1..StudioStamps.MAX_STAMPS) {
                fail(FileError.LIMIT)
            }
            var count = 0
            var skipped = 0
            val sources = files.map { file ->
                val version = file.abrVersion()
                val result = AbrPresetReader.inspect(file, file.abrBaseName())
                version.checkCurrent()
                val entries = result.presets.withIndex().filter { it.value.supportedAbrBrush() }
                supported(entries.isNotEmpty())
                count += entries.size
                if (count > MAX_ENTRIES) fail(FileError.LIMIT)
                skipped += result.skipped + result.presets.size - entries.size
                AbrSelection(version, entries)
            }
            DesktopAbrCatalog(sources, existing.toList(), skipped)
        }
    }
}
