// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkCounts

/**
 * One checked transfer per archive, on the editor thread. The caller hands off its byte arrays.
 * Keep JNI independent of the v1/v2 wire format and enforce the quotas across all vector layers.
 */
class DesktopInkLayers internal constructor(count: Int) {
    internal val blocks = Array(count) { EMPTY }
    internal val totals = IntArray(count * 4)
    internal var bytesLeft = InkCodec.MAX_BYTES
        private set
    private var pixelsLeft = InkCodec.MAX_PATCH_PIXELS

    internal fun accept(index: Int, data: ByteArray, retain: Boolean) {
        require(data.isNotEmpty() && data.size <= bytesLeft && blocks[index].isEmpty())
        val counts = InkCodec.inspect(data, pixelsLeft)
        bytesLeft -= data.size
        pixelsLeft -= counts.patchPixels
        if (retain) {
            blocks[index] = data
            counts.toPacket().copyInto(totals, index * 4)
        }
    }

    internal fun release() = blocks.fill(EMPTY)

    private companion object {
        private val EMPTY = ByteArray(0)
    }
}

internal fun InkCounts.toPacket(): IntArray = intArrayOf(strokes, points, patches, patchPixels)
