// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.brushstore

import java.io.File

/** Android limits a file component to 255 UTF-8 bytes, including the suffix used by AtomicFiles. */
private const val FILE_BYTES = 255 - 4 // .tmp
private const val PRESET_BYTES = FILE_BYTES - 4 // .kpp or .myb

internal fun String.takeBrushBytes(limit: Int): String {
    require(limit >= 0)
    if (length <= limit / 3) return this
    val bytes = toByteArray()
    if (bytes.size <= limit) return this
    var end = limit
    while (end > 0 && bytes[end].toInt() and 0xc0 == 0x80) end--
    return String(bytes, 0, end, Charsets.UTF_8)
}

private val separators = Regex("""[\\/\p{Cc}]""")

internal fun presetFileStem(raw: String): String =
    raw.replace(separators, "_").takeBrushBytes(PRESET_BYTES).ifBlank { "import" }

/** Preserve the original label as far as possible, with space for a recognisable pack and a full counter. */
internal fun presetVariant(stem: String, pack: String?, number: Int): String {
    val counter = if (number > 1) " $number" else ""
    if (pack == null) return stem.takeBrushBytes(PRESET_BYTES - counter.length) + counter
    val budget = PRESET_BYTES - counter.length - 3 // space and parentheses
    val keep = minOf(stem.toByteArray().size, budget * 2 / 3)
    val label = pack.takeBrushBytes(budget - keep)
    val name = stem.takeBrushBytes(budget - label.toByteArray().size)
    return "$name ($label)$counter"
}

/** Keep the entire resource key when a long archive title would otherwise hide its digest. */
internal fun resourceAlias(pack: String, file: String): String {
    val name = resourceFileName(file)
    val available = FILE_BYTES - 2 - name.toByteArray().size
    val label = if (available > 0) pack.takeBrushBytes(available) else ""
    return if (label.isEmpty()) name else "${label}__$name"
}

internal fun resourceFileName(preferred: String, suffix: String = ""): String {
    val name = File(preferred).name.takeUnless { it.isBlank() || it == "." || it == ".." } ?: "resource"
    val dot = name.lastIndexOf('.')
    val ext = if (dot > 0 && name.length - dot <= 16) name.substring(dot) else ""
    val stem = name.dropLast(ext.length)
    val tail = suffix + ext
    return stem.takeBrushBytes(FILE_BYTES - tail.toByteArray().size) + tail
}
