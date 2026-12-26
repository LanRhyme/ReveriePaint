// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.CanvasArea
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import javax.swing.ImageIcon

/**
 * Only explicit copy/cut/paste commands access the system clipboard. All image conversion runs on
 * the engine worker. A cut clears its source only after the clipboard accepted the complete image.
 */
internal class DesktopClipboard(
    private val clipboard: () -> Clipboard = { Toolkit.getDefaultToolkit().systemClipboard },
) {
    fun copy(cut: Boolean): Boolean {
        val info = Core.info()
        val width = info.selection?.width ?: info.width
        val height = info.selection?.height ?: info.height
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        if (!Core.copySelection((image.raster.dataBuffer as DataBufferInt).data)) return false
        clipboard().setContents(ClipboardContent(image), null)
        return !cut || Core.clearLayer()
    }

    fun paste(): Boolean {
        val source = clipboard().getData(DataFlavor.imageFlavor) as? Image ?: return false
        val loaded = if (source is BufferedImage) source else ImageIcon(source).image
        val width = loaded.getWidth(null)
        val height = loaded.getHeight(null)
        if (!CanvasArea(0, 0, width, height).valid()) return false
        val argb = if (loaded is BufferedImage) {
            // Drawing with SrcOver would round-trip straight colors through premultiplied alpha.
            // getRGB also works with subimages, arbitrary strides and color models.
            loaded.getRGB(0, 0, width, height, null, 0, width)
        } else {
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try {
                graphics.composite = java.awt.AlphaComposite.Src
                if (!graphics.drawImage(loaded, 0, 0, null)) return false
            } finally {
                graphics.dispose()
            }
            (image.raster.dataBuffer as DataBufferInt).data
        }
        val info = Core.info()
        val x = info.selection?.x ?: (info.width - width) / 2
        val y = info.selection?.y ?: (info.height - height) / 2
        return Core.pasteSelection(x, y, width, height, argb)
    }

    private class ClipboardContent(private val image: BufferedImage) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
        override fun getTransferData(flavor: DataFlavor): Any {
            if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
            return image
        }
    }
}
