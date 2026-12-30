// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.RasterDocument
import com.reverie.paint.document.RasterLayer
import com.reverie.paint.document.writePsd
import java.io.File
import java.io.IOException

/** Export a copy on the engine thread. An existing PSD may carry data outside our raster subset. */
@Throws(IOException::class)
internal fun exportPsd(
    file: File, dpi: Int? = null, destination: FileVersion? = null,
) = fileIO(FileError.WRITE) {
    if (!file.extension.equals("psd", ignoreCase = true)) fail(FileError.EXTENSION)
    checkLayeredTarget(file)
    val info = Core.info()
    if (Core.storedSelections().isNotEmpty() || info.layers.none { it.node.paint } ||
        info.layers.any { it.isReference || LayerBlend.fromId(it.blendMode)?.canWritePsd(it.node, it.colorLabel, it.opacity) != true }
    ) {
        fail(FileError.PSD_FEATURES)
    }
    checkCanvas(info.width, info.height, info.planeCount)
    val layers = info.layers.map {
        RasterLayer(it.name, it.visible, it.opacity, it.locked, it.blendMode, it.alphaLocked, it.node, colorLabel = it.colorLabel)
    }
    val document = RasterDocument(info.width, info.height, layers, info.active)
    atomicWrite(file, destination) { out ->
        // Recheck after atomicWrite captured the target version. It also checks for changes before rename.
        checkLayeredTarget(file)
        writePsd(
            out, archiveCodec.limits, document,
            readLayer = { index, pixels -> transfer(Core.readLayer(index, pixels)) },
            render = { pixels -> transfer(Core.render(pixels)) },
            readMask = { index, pixels -> transfer(Core.readLayer(index, pixels, mask = true)) },
            dpi = dpi,
        )
    }
}
