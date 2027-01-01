// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.cleanLabel
import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.kpp.KppXml
import com.reverie.paint.document.kpp.PngChunks
import com.reverie.paint.document.kpp.TipHeaderReader
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.decodeBrushPattern
import java.awt.image.BufferedImage
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt

/** A foreign file name is a lookup key within one archive. It never becomes a local file path. */
private fun String.basename() = substringAfterLast('/').substringAfterLast('\\').trim()

private fun key(folder: String, name: String) = "$folder/${name.basename()}".lowercase()

/** An entry can be embedded in a KPP (no path) or already have a canonical name in a pack. */
internal class KppAsset(val path: String?, val bytes: ByteArray)

internal interface KppMaterials {
    fun tip(file: KppAsset, name: String): String
    fun pattern(file: KppAsset, label: String, image: BufferedImage): String
}

private class ImportedMaterials(private val images: DesktopBrushAssetStore.PresetImages) : KppMaterials {
    override fun tip(file: KppAsset, name: String): String {
        val label = cleanLabel(name.basename().substringBeforeLast('.'))
        return if (name.endsWith(".gih", true)) images.pipe(label, file.bytes)
        else images.tip(readKppTip(file.bytes, name, label))
    }

    override fun pattern(file: KppAsset, label: String, image: BufferedImage) = images.pattern(label, image)
}

/** A cache lasts for one selected archive, whose entire expanded size has already been bounded. */
internal class DesktopKppImages(
    paths: Set<String>, private val read: (String) -> ByteArray,
    private val materials: KppMaterials,
) {
    constructor(paths: Set<String>, read: (String) -> ByteArray, images: DesktopBrushAssetStore.PresetImages) :
        this(paths, read, ImportedMaterials(images))

    private val pathsByKey = paths.filter { it.startsWith("brushes/") || it.startsWith("patterns/") }
        .groupBy { key(it.substringBefore('/'), it) }
    private val files = mutableMapOf<String, ByteArray>()

    fun decode(preset: DesktopKppPreset, name: String): StampSource {
        val p = preset.params
        val patternName = KppXml.get(preset.xml, "Texture/Pattern/Name").orEmpty()
        val requested = setOf(
            key("brushes", p.tipAsset), key("brushes", p.maskingTipAsset),
            key("patterns", p.texturePattern), key("patterns", patternName),
        )
        val embedded = mutableMapOf<String, ByteArray>()
        for (item in preset.embedded { folder, file -> key(folder, file) in requested }) {
            val id = key(item.folder, item.name)
            val previous = embedded.put(id, item.bytes)
            valid(previous == null || previous.contentEquals(item.bytes))
        }
        fun find(folder: String, file: String): KppAsset? {
            val base = file.basename()
            if (base.isBlank() || base == "." || base == "..") return null
            val id = key(folder, file)
            embedded[id]?.let { return KppAsset(null, it) }
            val candidates = pathsByKey[id] ?: return null
            val path = candidates.singleOrNull() ?: candidates.firstOrNull { it == "$folder/$file" }
                ?: return null
            return KppAsset(path, files.getOrPut(path) { read(path) })
        }

        val main = if (preset.automatic) null else find("brushes", p.tipAsset) ?: fail(FileError.FEATURES)
        val allowsMask = p.paintOpId != "colorsmudge"
        val secondary = if (allowsMask) find("brushes", p.maskingTipAsset) else null
        if (allowsMask && p.maskingEnabled && secondary == null) {
            val definition = KppXml.get(preset.xml, KppXml.MASK_BRUSH_DEF) ?: fail(FileError.FEATURES)
            supported(KppXml.tagAttr(definition, "Brush", "type") == "auto_brush")
        }
        val texture = find("patterns", p.texturePattern) ?: find("patterns", patternName)
            ?: preset.inlinePattern?.let(::legacyPattern)?.let { KppAsset(null, it) }
        supported(!p.textureEnabled || texture != null)

        val sequence = if (main != null && p.tipAsset.endsWith(".gih", true)) {
            primaryPipe(main, name, p.ratio)
        } else null
        val primary = when {
            main == null -> preset.computedTip(name)
            sequence != null -> sequence.tip
            else -> readKppTip(main.bytes, p.tipAsset, name).withRatio(p.ratio)
        }
        val edge = main?.bytes?.let(::sourceEdge) ?: maxOf(primary.width, primary.height)
        val paper = texture?.bytes?.let(::readKppPattern)
        val reduction = if (paper == null) 1.0 else {
            val original = sourceEdge(texture.bytes) ?: 0
            maxOf(1.0, original.toDouble() / maxOf(paper.width, paper.height))
        }
        // Finish decoding dependencies before adding any of them to the import batch.
        val mask = secondary?.let { materials.tip(it, p.maskingTipAsset) }.orEmpty()
        val pipe = sequence?.asset?.let { materials.tip(it, p.tipAsset) }
        val pattern = if (paper == null) "" else {
            val label = patternName.ifBlank { p.texturePattern }.basename().substringBeforeLast('.')
            materials.pattern(texture, cleanLabel(label), paper)
        }
        return preset.stamp(primary, edge, pattern, mask, reduction).copy(pipe = pipe)
    }
}

private fun sourceEdge(bytes: ByteArray) = TipHeaderReader.readDimensions(bytes)?.let { maxOf(it.first, it.second) }

private fun ImportedTip.withRatio(ratio: Double): ImportedTip {
    valid(ratio.isFinite())
    val h = (height * ratio.coerceIn(0.0, 1.0)).roundToInt().coerceAtLeast(1)
    return if (height == h) this else copy(height = h, mask = resizeMask(mask, width, height, width, h))
}

private fun readKppTip(bytes: ByteArray, filename: String, name: String): ImportedTip {
    val image = when (filename.substringAfterLast('.').lowercase()) {
        "png" -> readBrushPng(bytes)
        "gbr" -> readGbrImage(bytes)
        "svg" -> readSvgTip(bytes)
        else -> fail(FileError.FEATURES)
    }
    return readImageTip(image, name)
}

private fun readKppPattern(bytes: ByteArray): BufferedImage {
    if (PngChunks.isPng(bytes)) return readBrushPng(bytes)
    val pat = decodeBrushPattern(bytes, IMPORT_PATTERN_EDGE) ?: fail(FileError.FEATURES)
    return BufferedImage(pat.width, pat.height, BufferedImage.TYPE_INT_ARGB).apply {
        setRGB(0, 0, width, height, pat.argb, 0, width)
    }
}

/** Older Krita presets may store the PNG itself or its Base64 text in the Pattern parameter. */
private fun legacyPattern(text: String): ByteArray? = try {
    val decoded = Base64.Mime.decode(text)
    if (decoded.size >= 8 && decoded.decodeToString(0, 8) == "iVBORw0K") Base64.Mime.decode(decoded)
    else decoded
} catch (_: IllegalArgumentException) {
    null
}
