/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.model.LayerNodeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerGroupCopyTest {
    private fun layer(i: Int, depth: Int, type: Int = LayerNodeType.PAINT) = PaintViewModel.LayerUiState(
        index = i, id = 100L + i, name = "same name", visible = true, locked = false, alphaLocked = false,
        isGroup = type == LayerNodeType.GROUP, nodeType = type, depth = depth, colorLabel = 0,
        clipped = false, isBackground = i == 0, soloed = false, opacity = 1.0, blendMode = "normal",
    )

    private val layers = listOf(
        layer(0, 0),
        layer(1, 0, LayerNodeType.GROUP),
        layer(2, 1),
        layer(3, 2, LayerNodeType.TRANSPARENCY_MASK),
        layer(4, 1, LayerNodeType.GROUP),
        layer(5, 2),
        layer(6, 0, LayerNodeType.GROUP),
        layer(7, 1),
        layer(8, 2, LayerNodeType.TRANSPARENCY_MASK),
        layer(9, 1, LayerNodeType.GROUP),
        layer(10, 2),
        layer(11, 0),
    )

    @Test
    fun `same name descendants map to their own clones including nested layers and masks`() {
        val pairs = copiedGroupChildren(layers, 101, 106)
        assertEquals(listOf(102L, 103L, 104L, 105L), pairs.map { it.first })
        assertEquals(listOf(107L, 108L, 109L, 110L), pairs.map { it.second.id })
    }

    @Test
    fun `missing or mismatched subtrees never transfer partial metadata`() {
        assertTrue(copiedGroupChildren(layers, 101, 999).isEmpty())
        assertTrue(copiedGroupChildren(layers, 101, 101).isEmpty())
        assertTrue(copiedGroupChildren(layers.take(10), 101, 106).isEmpty())
        val changed = layers.toMutableList().also { it[8] = layer(8, 2) }
        assertTrue(copiedGroupChildren(changed, 101, 106).isEmpty())
    }
}
