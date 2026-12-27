// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LayerBlendTest {
    @Test
    fun androidMenuAndKritaExposeEachModeOnceInTheSameSixCategories() {
        val android = supportedBlendCategories(null)
        val ids = android.flatMap { it.opIds }
        val native = LayerMode.entries.map { it.menuId }.toSet()
        assertEquals(listOf(2, 4, 7, 6, 4, 4), android.map { it.opIds.size })
        assertEquals(27, ids.size)
        assertEquals(native, ids.toSet())
        assertEquals(android, supportedBlendCategories(native))
        assertEquals(27, ids.map { checkNotNull(LayerMode.fromId(it)).title }.distinct().size)
        assertEquals(LayerMode.Difference, LayerMode.fromId("diff"))
        assertEquals(LayerMode.Difference, LayerMode.fromId("difference"))
    }

    @Test
    fun psdOnlyOffersPlainLayersWithAnExactBlendKey() {
        val plain = LayerNode()
        val unsupported = LayerMode.entries.filterNot { it.canWritePsd(plain) }.map { it.id }
        assertEquals(listOf("erase", "add", "luminosity_sai", "glow", "value"), unsupported)
        assertTrue(LayerMode.entries.none { it.canWritePsd(plain.copy(maskEnabled = true)) })
        assertTrue(LayerMode.entries.none { it.canWritePsd(plain.copy(alpha = LayerAlpha.Inherit)) })
    }

    @Test
    fun portableAndPartialBackendsKeepCategoryOrderAndHideEmptyCategories() {
        val portable = supportedBlendCategories(LayerMode.portable.map { it.menuId }.toSet())
        assertEquals(5, portable.size)
        assertEquals(
            listOf("normal", "darken", "multiply", "lighten", "screen", "overlay", "hard_light",
                "difference", "exclusion"),
            portable.flatMap { it.opIds },
        )
        val sparse = supportedBlendCategories(setOf("value", "linear light", "normal", "unknown"))
        assertEquals(listOf("normal", "linear light", "value"), sparse.map { it.opIds.single() })
        assertTrue(supportedBlendCategories(emptySet()).isEmpty())
    }
}
