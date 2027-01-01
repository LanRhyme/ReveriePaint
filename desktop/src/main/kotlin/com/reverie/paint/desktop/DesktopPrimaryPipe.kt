// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.resizeMask
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.model.BrushPipe
import com.reverie.paint.model.decodeBrushPipe
import com.reverie.paint.model.decodeStaticBrushPipe
import com.reverie.paint.studio.StudioStamps
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.roundToInt

/** The visible plane drives static UI and legacy cursors. Only an intact, bounded pipe drives animation. */
internal class PrimaryPipe(val tip: ImportedTip, val asset: KppAsset?)

internal fun primaryPipe(file: KppAsset, name: String, ratio: Double): PrimaryPipe {
    valid(ratio.isFinite())
    val pipe = decodeBrushPipe(file.bytes) ?: decodeStaticBrushPipe(file.bytes) ?: fail(FileError.FEATURES)
    val height = (pipe.height * ratio.coerceIn(0.0, 1.0)).roundToInt().coerceAtLeast(1)
    if (height == pipe.height) return PrimaryPipe(pipe.visibleTip(name), file.takeIf { pipe.frames > 1 })

    // A KPP's base ratio is separate from the per-dab roundness sensor. Bake it once into every
    // plane so both Android's file brush and the portable sampler see the same aspect ratio.
    if (pipe.frames == 1) {
        val mask = resizeMask(pipe.mask, pipe.width, pipe.height, pipe.width, height)
        return PrimaryPipe(ImportedTip(name, pipe.width, height, mask), null)
    }
    val reduced = pipe.reducedPipe(height)
    val decoded = decodeBrushPipe(reduced) ?: fail(FileError.FEATURES)
    return PrimaryPipe(decoded.visibleTip(name), KppAsset(null, reduced))
}

internal fun BrushPipe.visibleTip(name: String): ImportedTip {
    val area = width * height
    val ink = mask.indexOfFirst { it != 0.toByte() }
    valid(ink >= 0)
    val start = ink / area * area
    val pixels = if (frames == 1) mask else mask.copyOfRange(start, start + area)
    return ImportedTip(name, width, height, pixels, (spacingPercent / 100f).coerceIn(StudioStamps.SPACING))
}

private fun BrushPipe.reducedPipe(rows: Int): ByteArray {
    val selection = when (mode) {
        BrushPipe.RANDOM -> "random"
        BrushPipe.INCREMENTAL -> "incremental"
        BrushPipe.PRESSURE -> "pressure"
        else -> fail(FileError.FEATURES)
    }
    val output = ByteArrayOutputStream(width * rows * frames + frames * 30 + 256)
    DataOutputStream(output).use { data ->
        data.writeBytes("ReveriePaint\n")
        data.writeBytes("$frames ncells:$frames cellwidth:$width cellheight:$rows step:$spacingPercent ")
        data.writeBytes("dim:1 cols:1 rows:$frames placement:constant rank0:$frames sel0:$selection\n")
        val plane = ByteArray(width * height)
        repeat(frames) { index ->
            // GBR v2, one-channel coverage, 30-byte header including a NUL-terminated label.
            data.writeInt(30)
            data.writeInt(2)
            data.writeInt(width)
            data.writeInt(rows)
            data.writeInt(1)
            data.writeInt(0x47494d50)
            data.writeInt(spacingPercent)
            data.writeByte('R'.code)
            data.writeByte(0)
            mask.copyInto(plane, 0, index * plane.size, (index + 1) * plane.size)
            data.write(resizeMask(plane, width, height, width, rows))
        }
    }
    return output.toByteArray()
}
