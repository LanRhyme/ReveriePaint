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
        assertTrue(LayerMode.Normal.canWritePsd(plain.copy(maskEnabled = true, maskDefaultBlack = true)))
        assertTrue(LayerMode.Normal.canWritePsd(plain.copy(maskEnabled = false), 8))
        assertTrue(LayerMode.entries.none { it.canWritePsd(plain.copy(maskEnabled = true, maskLocked = true)) })
        assertTrue(LayerMode.entries.none { it.canWritePsd(plain.copy(maskEnabled = true, maskName = "Edge")) })
        assertTrue(LayerMode.entries.none { it.canWritePsd(plain, 7) })
        assertTrue(LayerMode.entries.none { it.canWritePsd(plain.copy(alpha = LayerAlpha.Inherit)) })
    }

    @Test
    fun portableAndPartialBackendsKeepCategoryOrderAndHideEmptyCategories() {
        val portable = supportedBlendCategories(LayerMode.portable.map { it.menuId }.toSet())
        assertEquals(supportedBlendCategories(null), portable)
        val sparse = supportedBlendCategories(setOf("value", "linear light", "normal", "unknown"))
        assertEquals(listOf("normal", "linear light", "value"), sparse.map { it.opIds.single() })
        assertTrue(supportedBlendCategories(emptySet()).isEmpty())
    }
}
