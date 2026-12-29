// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import kotlin.test.assertTrue

/** Imported generators retain their source tile. Newly created fills only store painted pixels. */
internal fun importPatternGenerator(width: Int, height: Int) {
    val paint = LayerInfo(0, "Paint", true, 255)
    val generator = paint.copy(name = "Pattern", node = LayerNode(LayerKind.Pattern, argument = (1 shl 16) or 1))
    assertTrue(Core.replaceDocument(
        width, height, listOf(paint, generator), arrayOf(IntArray(width * height), intArrayOf(0xff0000ff.toInt())), 1,
    ))
}
