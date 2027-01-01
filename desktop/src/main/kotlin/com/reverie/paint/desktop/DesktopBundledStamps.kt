// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.InitialBrush
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream

internal class LoadedRasterStamp(val stamp: StudioStamp, val mask: ByteArray)

/** Immutable, packaged presets use an allow-list. Only the selected stamp remains resident for drawing. */
internal object DesktopBundledStamps {
    val names: List<String> by lazy {
        val index = javaClass.getResourceAsStream("/krita/portable-presets.txt")
        index?.bufferedReader()?.useLines { rows ->
            rows.filter { name ->
                name.endsWith(".kpp") && name.length <= StudioStamps.MAX_ID_LENGTH &&
                    name.none { it == '/' || it == '\\' || it.isISOControl() }
            }.distinct().toList()
        }.orEmpty()
    }

    val initial: String? get() = InitialBrush.candidates.firstNotNullOfOrNull { stem ->
        "$stem.kpp".takeIf { it in names }
    }

    /** Called on the worker. A failed load must leave the previous pen and slider settings intact. */
    fun load(catalog: BrushCatalog, id: String): LoadedRasterStamp? {
        val source = read(catalog.source(id), catalog.displayName(id)) ?: return null
        return LoadedRasterStamp(source.preview(id), source.tip.mask)
    }

    /** Browser strips need the primary mask, but never a second copy of the UI thumbnail or cursor. */
    fun read(base: String, label: String = DesktopKppPreset.displayName(base)): StampSource? {
        if (base !in names) return null
        return try {
            val file = javaClass.getResourceAsStream("/krita/stamps/$base.rpt") ?: return null
            file.use { decode(it, label) }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    internal fun decode(source: InputStream, name: String): StampSource {
        val input = DataInputStream(source.buffered())
        val version = input.readInt()
        require(version in DesktopStampRecord.RPT6..DesktopStampRecord.LATEST)
        val width = input.readUnsignedShort()
        val height = input.readUnsignedShort()
        require(width in 1..512 && height in 1..512)
        val options = DesktopStampRecord.read(input, version, name)
        val pipe = DesktopStampRecord.readPipe(input, version)
        val mask = ByteArray(width * height)
        input.readFully(mask)
        require(input.read() == -1)
        val tip = ImportedTip(name, width, height, mask, options.spacing, options.angle)
        val preset = requireNotNull(options.preset)
        require(preset.valid)
        return StampSource(tip, preset, options.scatter, options.scatterBothAxes, pipe)
    }
}
