// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.kpp.BrushParams
import com.reverie.paint.document.kpp.KppPayload
import com.reverie.paint.document.kpp.KppPresetCodec
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.document.kpp.PngChunks
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.PaintOpIds
import com.reverie.paint.studio.StudioStamps
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.roundToInt

/** Separate budgets for compressed ZIP entries and for the XML inside their PNG text chunks. */
internal class KppReadBudget {
    private var remaining = DesktopBrushArchive.MAX_FILE

    fun payload(bytes: ByteArray): KppPayload {
        val payload = KppPayload.read(bytes, remaining) ?: fail(FileError.DAMAGED)
        remaining -= payload.inflatedBytes
        return payload
    }
}

/** Read supported brush parameters without opening referenced paths or loading foreign paint engines. */
internal class DesktopKppPreset private constructor(
    private val payload: KppPayload,
    val xml: String,
    val inlinePattern: String?,
    val automatic: Boolean,
) {
    val params: BrushParams by lazy(LazyThreadSafetyMode.NONE) { codec.readParams(xml) }

    val diameter: Int? get() = codec.readSize(xml)?.let {
        valid(it.isFinite() && it > 0)
        it.coerceIn(1.0, BrushSizeLimits.MAXIMUM).roundToInt()
    }

    /** KPP files usually omit width and height on bitmap tips. Use the source dimensions before reduction. */
    fun diameter(edge: Int): Float {
        val scale = KppXml.brushAttr(xml, "scale")?.toDoubleOrNull() ?: 1.0
        val size = codec.readSize(xml) ?: (edge * scale)
        valid(size.isFinite() && size > 0)
        return size.coerceIn(1.0, BrushSizeLimits.MAXIMUM).toFloat()
    }

    fun embedded(accept: (String, String) -> Boolean) = payload.resources(accept) { issue, _, _ ->
        if (issue == KppPayload.Issue.INVALID_DATA) fail(FileError.DAMAGED)
    }

    companion object {
        private const val LEGACY_PATTERN = "Texture/Pattern/Pattern"
        private const val MAX_XML_CHARS = 256 * 1024
        private const val MAX_INLINE_CHARS = 8 * 1024 * 1024
        private val codec = KppPresetCodec()

        fun displayName(path: String): String {
            val name = path.substringAfterLast('/').substringBeforeLast('.').filterNot { it.isISOControl() }.trim()
            return name.take(StudioStamps.MAX_NAME_LENGTH).dropLastWhile { it.isHighSurrogate() }.trimEnd()
                .ifBlank { "KPP" }
        }

        /** Null identifies a valid preset which needs a different renderer. A damaged file aborts the batch. */
        fun read(bytes: ByteArray, budget: KppReadBudget): DesktopKppPreset? {
            checkContainer(bytes)
            val payload = budget.payload(bytes)
            val full = payload.xml()
            if (full.length > MAX_INLINE_CHARS + MAX_XML_CHARS) fail(FileError.LIMIT)
            val pattern = KppXml.get(full, LEGACY_PATTERN)
            val xml = if (pattern != null) KppXml.remove(full, LEGACY_PATTERN) else full
            if (xml.length > MAX_XML_CHARS) fail(FileError.LIMIT)
            valid(xml.contains("<Preset") && xml.contains("</Preset>"))
            val raw = KppXml.effectivePaintOpId(xml) ?: fail(FileError.DAMAGED)
            if (raw.isBlank()) return null
            val engine = PaintOpIds.canonical(raw)
            if (engine == PaintOpIds.ROUND_MARKER || engine == PaintOpIds.CURVE) {
                val diameter = codec.readSize(xml) ?: return null
                valid(diameter.isFinite() && diameter > 0)
                return DesktopKppPreset(payload, xml, null, automatic = true)
            }
            when (engine) {
                PaintOpIds.PAINTBRUSH, PaintOpIds.COLOR_SMUDGE, PaintOpIds.TANGENT_NORMAL,
                PaintOpIds.SKETCH, PaintOpIds.HATCHING -> Unit
                else -> return null
            }
            val type = KppXml.brushAttr(xml, "type")
            val auto = when (type) {
                "auto_brush" -> true
                "gbr_brush", "png_brush", "svg_brush" -> false
                else -> return null
            }
            if (auto && !KppXml.hasMaskGenerator(xml)) return null
            if (!auto && KppXml.brushAttr(xml, "filename").isNullOrBlank()) return null
            return DesktopKppPreset(payload, xml, pattern?.takeIf { it.isNotBlank() }, auto)
        }

        /** Only the text is needed. Validate the container without allocating any thumbnail raster. */
        private fun checkContainer(bytes: ByteArray) {
            valid(PngChunks.isPng(bytes))
            val input = ByteBuffer.wrap(bytes)
            val crc = CRC32()
            var header = false
            var image = false
            var end = false
            for (chunk in PngChunks.chunks(bytes)) {
                valid(!end && (header || chunk.type == "IHDR"))
                crc.reset()
                crc.update(bytes, chunk.start + 4, chunk.dataEnd - chunk.start - 4)
                valid(crc.value.toInt() == input.getInt(chunk.dataEnd))
                when (chunk.type) {
                    "IHDR" -> {
                        valid(!header && chunk.dataEnd - chunk.dataStart == 13)
                        header = true
                    }
                    "IDAT" -> image = true
                    "IEND" -> end = chunk.end == bytes.size && chunk.dataStart == chunk.dataEnd
                }
            }
            valid(header && image && end)
        }
    }
}
