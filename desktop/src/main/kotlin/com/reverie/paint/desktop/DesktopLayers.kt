// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.LayerMode
import com.reverie.paint.studio.StudioDocument
import com.reverie.paint.studio.StudioLayer
import com.reverie.paint.studio.StudioLayerFlash
import com.reverie.paint.studio.canFlashLayer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.IRect

/** Only completed strokes invalidate a preview. Moving the pointer never requests thumbnails. */
internal class DesktopLayers {
    private val size = 64
    private val transfer = ByteArray(size * size * 4)
    private val format = ImageInfo(size, size, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    private var lastRevision = -1L
    private var last = emptyMap<Long, StudioLayer>()

    fun clear() {
        last = emptyMap()
        lastRevision = -1L
    }

    fun read(
        info: DocumentInfo, reset: Boolean, stroke: Boolean, strokeTargets: Set<Int> = emptySet(),
    ): List<StudioLayer> {
        val changed = reset || lastRevision != info.revision
        val layers = info.layers.mapIndexed { index, layer ->
            val before = last[layer.id]?.preview
            val invalid = changed && (!stroke || index == info.active || index in strokeTargets || !layer.node.paint)
            val preview = if (layer.node.group || layer.node.adjustment) null else if (before == null || invalid) {
                thumbnail(index)
            } else before
            val cachedMask = last[layer.id]?.maskPreview
            val mask = if (!layer.node.hasMask) null else if (cachedMask == null || invalid) {
                thumbnail(index, mask = true)
            } else cachedMask
            StudioLayer(
                layer.id, layer.name, layer.visible, layer.locked, layer.opacity,
                checkNotNull(LayerMode.fromId(layer.blendMode)), layer.alphaLocked, preview, layer.node, mask,
                isReference = layer.isReference, isBackground = layer.isBackground, colorLabel = layer.colorLabel,
                backgroundColor = info.backgroundColor.takeIf { layer.isBackground },
                paintedFillColor = layer.paintedFillColor,
            )
        }
        lastRevision = info.revision
        last = layers.associateBy { it.id }
        return layers
    }

    /** Read the committed paint shape, separate from both the projected tiles and the row thumbnail. */
    fun flash(document: StudioDocument, previousId: Long?, request: StudioLayerFlash.Request): ImageBitmap? {
        if (request.cancelled || !document.canFlashLayer(previousId)) return null
        val longest = maxOf(document.width, document.height)
        val side = minOf(512, longest)
        val w = minOf(document.width, side)
        val h = minOf(document.height, side)
        // renderLayerThumbnail aspect-fits the layer. Crop any centered padding before scaling
        // it back to document coordinates, especially for thin and odd-sized canvases.
        val contentW = maxOf(1, (document.width * side + longest / 2) / longest)
        val contentH = maxOf(1, (document.height * side + longest / 2) / longest)
        return try {
            val pixels = ByteArray(w * h * 4)
            if (!Core.renderLayerThumbnail(document.active, pixels, w, h) || request.cancelled) return null
            if ((3 until pixels.size step 4).none { pixels[it].toInt() != 0 }) return null
            val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
            Bitmap().use { source ->
                if (!source.installPixels(info, pixels, w * 4)) return null
                val area = IRect.makeXYWH((w - contentW) / 2, (h - contentH) / 2, contentW, contentH)
                val image = Bitmap()
                if (!source.extractSubset(image, area)) {
                    image.close()
                    return null
                }
                image.setImmutable().asComposeImageBitmap()
            }
        } catch (_: Exception) {
            // A preview failure must not report a successfully confirmed layer switch as rejected.
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun thumbnail(index: Int, mask: Boolean = false): ImageBitmap? {
        if (!Core.renderLayerThumbnail(index, transfer, size, size, mask)) return null
        val bitmap = Bitmap()
        if (!bitmap.installPixels(format, transfer, size * 4)) return null
        return bitmap.setImmutable().asComposeImageBitmap()
    }
}
