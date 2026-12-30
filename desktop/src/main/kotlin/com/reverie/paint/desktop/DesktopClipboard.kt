// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.model.CanvasEditAction.Clipboard as ClipboardAction
import java.awt.AlphaComposite
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import javax.swing.ImageIcon

/** Straight ARGB, already multiplied by selection coverage once in Core.copySelection. */
internal data class DesktopClipboardImage(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val argb: IntArray,
)

/** Clipboard access and image conversion run only on explicit commands on the engine worker. */
internal class DesktopClipboard(
    private val clipboard: () -> Clipboard = { Toolkit.getDefaultToolkit().systemClipboard },
) {
    /** Probe advertised formats only. Never request another application's image until Paste. */
    fun capabilities(): Int? {
        val formats = try {
            clipboard().availableDataFlavors
        } catch (_: Exception) {
            return null
        }
        val info = Core.info()
        val layer = info.layers.getOrNull(info.active) ?: return 0
        var flags = if (formats.any { it == localImage || it == DataFlavor.imageFlavor }) {
            ClipboardAction.PASTE.capability
        } else 0
        if (!layer.node.hasClipboardTarget) return flags
        val canCut = info.canCut()
        if (!Core.hasCopyablePixels()) return flags
        flags = flags or ClipboardAction.COPY.capability
        return if (canCut) flags or ClipboardAction.CUT.capability else flags
    }

    fun copy(cut: Boolean): Boolean {
        val info = Core.info()
        val layer = info.layers.getOrNull(info.active) ?: return false
        if (!layer.node.hasClipboardTarget || (cut && !info.canCut())) return false
        val image = info.copyVisiblePixels() ?: return false
        try {
            clipboard().setContents(ClipboardContent(image), null)
        } catch (_: Exception) {
            // A busy system clipboard must never turn a cut into a destructive clear.
            return false
        }
        return !cut || Core.clearLayer()
    }

    fun read(): DesktopClipboardImage? {
        val info = Core.info()
        if (info.active !in info.layers.indices) return null
        return try {
            // Query both flavors from one transfer. After another app copies, no cached origin survives.
            val contents = clipboard().getContents(null) ?: return null
            if (contents.isDataFlavorSupported(localImage)) {
                val local = contents.getTransferData(localImage) as? ClipboardContent
                if (local != null) return local.snapshot(info)
            }
            if (!contents.isDataFlavorSupported(DataFlavor.imageFlavor)) return null
            val source = contents.getTransferData(DataFlavor.imageFlavor) as? Image ?: return null
            info.readExternal(source)
        } catch (_: OutOfMemoryError) {
            // The platform transfer may decode a full image before exposing its dimensions.
            null
        } catch (_: Exception) {
            // A transfer may disappear during the request or provide an invalid image.
            null
        }
    }
}

// Mirror the native clear preconditions before replacing a valid system clipboard.
private fun DocumentInfo.canCut(): Boolean {
    val layer = layers[active]
    if (layer.isBackground) return false
    if (layer.node.maskSelected) {
        if (layer.node.maskEnabled != true || layer.node.maskLocked) return false
    } else if (!layer.node.supportsPixelEdits || layer.alphaLocked || layer.node.hasText) return false

    var depth = layers[active].node.depth + 1
    for (index in active..layers.lastIndex) {
        val row = layers[index]
        if (row.node.depth >= depth) continue
        if (!row.visible || row.locked) return false
        depth = row.node.depth
        if (depth == 0) return true
    }
    return false
}

private fun DocumentInfo.copyVisiblePixels(): DesktopClipboardImage? {
    val w = selection?.width ?: width
    val h = selection?.height ?: height
    val pixels = IntArray(w * h)
    if (!Core.copySelection(pixels)) return null
    // An irregular or feathered selection can cover only transparent pixels.
    var left = w
    var top = h
    var right = 0
    var bottom = 0
    for (y in 0 until h) {
        val start = y * w
        for (x in 0 until w) {
            if (pixels[start + x] ushr 24 == 0) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = y + 1
        }
    }
    if (left == w) return null
    val croppedWidth = right - left
    val croppedHeight = bottom - top
    val argb = if (croppedWidth == w && croppedHeight == h) pixels else {
        IntArray(croppedWidth * croppedHeight).also { cropped ->
            for (row in 0 until croppedHeight) {
                val start = (top + row) * w + left
                pixels.copyInto(cropped, row * croppedWidth, start, start + croppedWidth)
            }
        }
    }
    return DesktopClipboardImage(
        (selection?.x ?: 0) + left, (selection?.y ?: 0) + top, croppedWidth, croppedHeight, argb,
    )
}

private fun DocumentInfo.placeImage(
    w: Int, h: Int, argb: IntArray, x: Int? = selection?.x, y: Int? = selection?.y,
): DesktopClipboardImage {
    // The temporary raster is canvas-sized. Avoid clipping a fitting image before the user can move it.
    fun place(origin: Int?, room: Int) = if (origin == null || room < 0) room / 2 else origin.coerceIn(0, room)
    return DesktopClipboardImage(place(x, width - w), place(y, height - h), w, h, argb)
}

private fun DocumentInfo.readExternal(source: Image): DesktopClipboardImage? {
    val widthHint = source.getWidth(null)
    val heightHint = source.getHeight(null)
    if (widthHint > 0 && heightHint > 0 && !desktopRasterLimits.fits(widthHint, heightHint, 1)) return null
    val loaded = if (source is BufferedImage) source else ImageIcon(source).image
    val w = loaded.getWidth(null)
    val h = loaded.getHeight(null)
    if (!desktopRasterLimits.fits(w, h, 1)) return null
    val argb = if (loaded is BufferedImage) {
        // Preserve low-alpha channels, nonstandard strides and subimage offsets.
        loaded.getRGB(0, 0, w, h, null, 0, w)
    } else {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.composite = AlphaComposite.Src
            if (!graphics.drawImage(loaded, 0, 0, null)) return null
        } finally {
            graphics.dispose()
        }
        (image.raster.dataBuffer as DataBufferInt).data
    }
    if (argb.size != w * h || argb.none { it ushr 24 != 0 }) return null
    return placeImage(w, h, argb)
}

// The platform image flavor remains available to other applications. AWT can wrap Transferable
// instances even in this JVM, so use a local-only flavor instead of comparing object identity.
private val localImage = DataFlavor(
    DataFlavor.javaJVMLocalObjectMimeType + ";class=" + ClipboardContent::class.java.name,
    "ReveriePaint clipboard image",
    ClipboardContent::class.java.classLoader,
)

private class ClipboardContent(private val image: DesktopClipboardImage) : Transferable {
    fun snapshot(info: DocumentInfo): DesktopClipboardImage {
        val pixels = image.argb.copyOf()
        // A different, smaller document may have no overlap at the original position.
        return if (image.x >= info.width || image.y >= info.height) {
            info.placeImage(image.width, image.height, pixels)
        } else info.placeImage(image.width, image.height, pixels, image.x, image.y)
    }

    override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor, localImage)

    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor || flavor == localImage

    override fun getTransferData(flavor: DataFlavor): Any = when (flavor) {
        localImage -> this
        DataFlavor.imageFlavor -> BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB).apply {
            image.argb.copyInto((raster.dataBuffer as DataBufferInt).data)
        }
        else -> throw UnsupportedFlavorException(flavor)
    }
}
