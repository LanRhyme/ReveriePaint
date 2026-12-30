// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.RasterLimits
import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory

/**
 * Snapshot the process limits once. An edit, undo or other running applications must never
 * lower the limit while a document is open. Reading this value does not load the engine.
 */
internal val desktopRasterLimits: RasterLimits by lazy {
    val physical = runCatching {
        (ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)?.totalMemorySize
    }.getOrNull()
    desktopRasterLimitsFor(Runtime.getRuntime().maxMemory(), physical)
}

internal fun desktopRasterLimitsFor(heapBytes: Long, physicalBytes: Long?): RasterLimits {
    require(heapBytes > 0)
    // With an explicit large -Xmx still leave RAM for native tiles, history, Skia and the OS.
    val heap = physicalBytes?.takeIf { it > 0 }?.let { minOf(heapBytes, it / 4) } ?: heapBytes
    val transfer = heap / 4 * 3
    // Up to half a heap of full RGBA planes. Also cap a single document at 2 GiB of logical
    // tile data, including extra animation keys, regardless of compression and sparsity.
    val total = minOf(heap / 8, 512L shl 20).toInt()
    val limits = RasterLimits(
        maxSide = ReverieCoreBridge.MAX_SIDE,
        maxPixels = ReverieCoreBridge.MAX_SIDE * ReverieCoreBridge.MAX_SIDE,
        maxLayers = ReverieCoreBridge.MAX_LAYERS,
        maxTotalPixels = total,
        maxNameLength = ReverieCoreBridge.MAX_NAME_LENGTH,
        maxTransferBytes = transfer,
    )
    // Every offered size has room for paper and at least one paint layer.
    return limits.copy(maxPixels = limits.pixelsForPlanes(2))
}

/** The first slot covers resident animation cels. The rest are indexed by active plane count. */
internal fun RasterLimits.nativePixelLimits() = IntArray(maxLayers + 1) { count ->
    if (count == 0) maxTotalPixels else pixelsForPlanes(count)
}
