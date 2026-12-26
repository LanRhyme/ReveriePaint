// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.ColorQuantizer
import java.io.File
import java.io.IOException

internal data class ImportedPalette(val name: String, val colors: List<String>)

private const val MAX_GPL_BYTES = 256 * 1024
private const val MAX_COLORS = 256
private const val MAX_NAME = 80
private val hexColor = Regex("#[0-9a-fA-F]{6}")
private val separators = Regex("[ \t]+")

/** Reads a separate file on an I/O worker. Never requests pixels from the painting engine. */
@Throws(IOException::class)
internal fun readPalette(file: File): ImportedPalette = fileIO(FileError.DAMAGED) {
    checkFileSize(file)
    val extension = file.extension.lowercase()
    when (extension) {
        "gpl" -> readGpl(file)
        in DocumentFiles.exportExtensions -> {
            val image = readRaster(file, png = extension == "png", maxEdge = 240)
            val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
            val colors = ColorQuantizer.extractPalette(pixels, targetCount = 30)
            supported(colors.isNotEmpty())
            ImportedPalette(paletteName(file), colors)
        }
        else -> fail(FileError.EXTENSION)
    }
}

private fun paletteName(file: File, name: String = ""): String {
    val raw = name.ifBlank { file.nameWithoutExtension }.trim()
    val short = raw.take(MAX_NAME).dropLastWhile { it.isHighSurrogate() }.trimEnd()
    valid(short.none { it.isISOControl() })
    return short.ifBlank { "Palette" }
}

private fun readGpl(file: File): ImportedPalette {
    if (file.length() > MAX_GPL_BYTES) fail(FileError.LIMIT)
    val bytes = file.inputStream().use { it.readNBytes(MAX_GPL_BYTES + 1) }
    if (bytes.size > MAX_GPL_BYTES) fail(FileError.LIMIT)
    val text = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    valid(text.none { it.isISOControl() && it !in "\t\r\n" })
    val lines = text.lineSequence().iterator()
    valid(lines.next().trim() == "GIMP Palette")
    var name: String? = null
    var columns: Int? = null
    val colors = mutableListOf<String>()
    for (line in lines) {
        val row = line.trim()
        when {
            row.isEmpty() || row.startsWith('#') -> continue
            row.startsWith("Name:", ignoreCase = true) -> {
                valid(name == null && colors.isEmpty())
                name = row.substringAfter(':').trim()
            }
            row.startsWith("Columns:", ignoreCase = true) -> {
                valid(columns == null && colors.isEmpty())
                columns = decimal(row.substringAfter(':').trim(), MAX_COLORS)
            }
            else -> {
                if (colors.size >= MAX_COLORS) fail(FileError.LIMIT)
                // Both GIMP and Krita may include a tab-separated swatch name after the RGB triplet.
                val fields = row.split(separators, limit = 4)
                valid(fields.size >= 3)
                val r = decimal(fields[0], 255)
                val g = decimal(fields[1], 255)
                val b = decimal(fields[2], 255)
                colors += "#%02X%02X%02X".format(r, g, b)
            }
        }
    }
    valid(colors.isNotEmpty())
    return ImportedPalette(paletteName(file, name.orEmpty()), colors)
}

private fun decimal(field: String, max: Int): Int {
    valid(field.length in 1..3 && field.all { it in '0'..'9' })
    return field.toInt().also { valid(it <= max) }
}

@Throws(IOException::class)
internal fun writePalette(file: File, name: String, colors: List<String>) {
    if (!file.extension.equals("gpl", ignoreCase = true)) fail(FileError.EXTENSION)
    if (name.length > MAX_NAME || colors.size > MAX_COLORS) fail(FileError.LIMIT)
    if (name.isBlank() || name.any { it.isISOControl() } || colors.isEmpty()) fail(FileError.WRITE)
    atomicWrite(file) { out ->
        val text = buildString {
            appendLine("GIMP Palette")
            appendLine("Name: ${name.trim()}")
            appendLine("Columns: 8")
            appendLine("#")
            for (color in colors) {
                if (!hexColor.matches(color)) fail(FileError.WRITE)
                val rgb = color.substring(1).toInt(16)
                append(rgb ushr 16).append(' ')
                append((rgb ushr 8) and 255).append(' ')
                appendLine(rgb and 255)
            }
        }
        out.write(text.encodeToByteArray(throwOnInvalidSequence = true))
    }
}
