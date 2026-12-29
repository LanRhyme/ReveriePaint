// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.SelectionOverlayPolicy
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.studio.CanvasArea
import com.reverie.paint.studio.StudioDocument
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal fun selectionOverlaySize(width: Int, height: Int): IntSize {
    if (width <= 0 || height <= 0) return IntSize.Zero
    val (w, h) = SelectionOverlayPolicy.overlaySize(width, height)
    return IntSize(w, h)
}

/** Engine thread only. Equal contours can have different coverage. Painting leaves the mask revision intact. */
internal class DesktopSelectionMasks {
    private var transfer = ByteArray(0)
    private var revision = -1L
    private var image: ImageBitmap? = null

    fun clear() {
        revision = -1L
        image = null
        transfer = ByteArray(0)
    }

    fun committed(document: StudioDocument, current: Long, reset: Boolean): ImageBitmap? {
        if (reset || current != revision) {
            image = preview(document, document.selection)
            revision = current
        }
        return image
    }

    /** Live tolerance changes have no committed revision. Never replace the image needed on cancellation. */
    fun preview(document: StudioDocument, area: CanvasArea?): ImageBitmap? {
        // Native buildMask always traces a compound outline for fractional coverage.
        if (area?.shape !is SelectionShape.Compound) return null
        val size = selectionOverlaySize(document.width, document.height)
        if (size == IntSize.Zero) return null
        return try {
            val count = size.width * size.height
            if (transfer.size != count) transfer = ByteArray(count)
            if (!Core.renderSelectionMask(transfer, size.width, size.height)) return null
            val info = ImageInfo(size.width, size.height, ColorType.ALPHA_8, ColorAlphaType.PREMUL)
            val bitmap = Bitmap()
            if (!bitmap.installPixels(info, transfer, size.width)) return null
            bitmap.setImmutable().asComposeImageBitmap()
        } catch (_: Exception) {
            // Allocation or conversion failure must not invalidate the selection or its outline.
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
