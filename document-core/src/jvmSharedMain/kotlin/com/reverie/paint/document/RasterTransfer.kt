// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** One temporary bottom-first ARGB transfer. A caller must not install a partial document. */
class RasterTransfer internal constructor(
    val document: RasterDocument,
    val pixels: Array<IntArray>,
    val dpi: Int? = null,
    /** Opaque grayscale coverage in the same bottom-first slots as the paint pixels. */
    val masks: Array<IntArray?>? = null,
    /** One byte of coverage per pixel, in document.selections order. */
    val selectionMasks: Array<ByteArray> = emptyArray(),
)
