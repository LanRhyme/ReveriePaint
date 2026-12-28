// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.EditableGradient.MAX_STOPS
import com.reverie.paint.model.EditableGradient.MIN_GAP
import com.reverie.paint.model.EditableGradient.validStops
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientGgrCodec
import java.io.File
import java.io.IOException
import java.math.BigDecimal

private const val MAX_GGR_BYTES = 256 * 1024
private val ggrWhitespace = Regex("[ \t]+")

@Throws(IOException::class)
internal fun readGradient(file: File): List<GradientColorStop> = readNamedGradient(file).stops

@Throws(IOException::class)
internal fun readNamedGradient(file: File): GradientGgrCodec.Decoded = fileIO(FileError.DAMAGED) {
    if (!file.extension.equals("ggr", ignoreCase = true)) fail(FileError.EXTENSION)
    checkFileSize(file)
    if (file.length() > MAX_GGR_BYTES) fail(FileError.LIMIT)
    val bytes = file.inputStream().use { it.readNBytes(MAX_GGR_BYTES + 1) }
    if (bytes.size > MAX_GGR_BYTES) fail(FileError.LIMIT)
    val text = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    valid(text.none { it.isISOControl() && it !in "\t\r\n" })
    val decoded = decodeGradient(text.trimEnd())
    val name = decoded.name.ifBlank { file.nameWithoutExtension.trim() }
    valid(name.none { it.isISOControl() })
    decoded.copy(name = name)
}

/** Validate even the fields discarded by the shared endpoint-only mapping. */
private fun decodeGradient(text: String): GradientGgrCodec.Decoded {
    val lines = text.lineSequence().take(MAX_STOPS + 3).toList()
    valid(lines.first().trim() == "GIMP Gradient")
    val countIndex = if (lines.getOrNull(1)?.startsWith("Name: ") == true) 2 else 1
    val count = unsigned(lines.getOrNull(countIndex)?.trim() ?: fail(FileError.DAMAGED))
    if (count >= MAX_STOPS) fail(FileError.LIMIT)
    valid(count > 0 && lines.size == countIndex + count + 1)
    var previousRight: Float? = null
    for (index in 1..count) {
        val fields = lines[countIndex + index].trim().split(ggrWhitespace, limit = 16)
        valid(fields.size == 13 || fields.size == 15)
        val left = unitValue(fields[0])
        val middle = unitValue(fields[1])
        val right = unitValue(fields[2])
        valid(previousRight == null || previousRight == left)
        valid(middle in left..right && left + MIN_GAP <= right)
        previousRight = right
        for (channel in 3..10) unitValue(fields[channel])
        valid(unsigned(fields[11]) <= 5 && unsigned(fields[12]) <= 2)
        if (fields.size == 15) valid(unsigned(fields[13]) <= 4 && unsigned(fields[14]) <= 4)
    }
    val decoded = GradientGgrCodec.decode(text) ?: fail(FileError.DAMAGED)
    valid(decoded.stops.size == count + 1 && validStops(decoded.stops))
    return decoded
}

private fun unsigned(field: String): Int {
    valid(field.length in 1..9 && field.all { it in '0'..'9' })
    return field.toInt()
}

private fun unitValue(field: String): Float {
    // Reject non-decimal JVM literals and out-of-range channels before conversion to Float could round them to 0 or 1.
    valid(field.length in 1..64 && field.all { it.code < 128 })
    val number = field.toBigDecimalOrNull() ?: fail(FileError.DAMAGED)
    valid(number.signum() >= 0 && number <= BigDecimal.ONE)
    return field.toFloat()
}

/** GIMP requires complete coverage. Match the editor's constant color outside the first and last stops. */
private fun exportStops(stops: List<GradientColorStop>): List<GradientColorStop>? {
    if (stops.size !in 2..MAX_STOPS) return null
    return buildList {
        if (stops.first().position > 0f) add(stops.first().copy(position = 0f))
        addAll(stops)
        if (stops.last().position < 1f) add(stops.last().copy(position = 1f))
    }.takeIf(::validStops)
}

internal fun canExportGradient(stops: List<GradientColorStop>): Boolean = exportStops(stops) != null

@Throws(IOException::class)
internal fun writeGradient(
    file: File,
    stops: List<GradientColorStop>,
    name: String = file.nameWithoutExtension,
    destination: FileVersion? = null,
) = fileIO(FileError.WRITE) {
    if (!file.extension.equals("ggr", ignoreCase = true)) fail(FileError.EXTENSION)
    val full = exportStops(stops) ?: fail(FileError.LIMIT)
    if (name.any { it.isISOControl() }) fail(FileError.WRITE)
    var text = GradientGgrCodec.encode(name, full)
    // Six decimal places can shrink a minimum-width segment by one float step.
    // In that case keep the codec's colors, midpoints and modes, with round-trippable offsets.
    if (GradientGgrCodec.decode(text)?.stops?.let(::validStops) != true) {
        text = text.lines().mapIndexed { index, line ->
            val segment = index - 3
            if (segment !in 0 until full.lastIndex) return@mapIndexed line
            val parts = line.split(' ', limit = 4)
            "${full[segment].position} ${parts[1]} ${full[segment + 1].position} ${parts[3]}"
        }.joinToString("\n")
    }
    decodeGradient(text.trimEnd())
    val bytes = text.encodeToByteArray(throwOnInvalidSequence = true)
    if (bytes.size > MAX_GGR_BYTES) fail(FileError.LIMIT)
    atomicWrite(file, destination) { it.write(bytes) }
}
