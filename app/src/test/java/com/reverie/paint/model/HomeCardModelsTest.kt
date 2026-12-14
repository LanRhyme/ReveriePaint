/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardModelsTest {
    @Test
    fun `default config hides extra cards and keeps at least one visible`() {
        var config = HomeCardLayoutConfig()
        assertEquals(6, config.visibleCards.size)
        assertFalse(config.isVisible(HomeCardId.COLOR_INSPIRATION))

        // 依次隐藏到只剩一张时，不允许再隐藏最后一张
        for (id in HomeCardId.DEFAULT_ORDER) {
            if (config.visibleCards.size > 1 && config.isVisible(id)) {
                config = config.toggleVisibility(id)
            }
        }
        assertEquals(1, config.visibleCards.size)
        val last = config.visibleCards.single()
        assertEquals(1, config.toggleVisibility(last).visibleCards.size)
    }

    @Test
    fun `moveTo reorders cards and roundtrips json cleanly`() {
        val original = HomeCardLayoutConfig()
            .toggleVisibility(HomeCardId.COLOR_INSPIRATION)
            .moveTo(HomeCardId.COLOR_INSPIRATION, HomeCardId.DAILY_QUOTE)

        assertEquals(HomeCardId.COLOR_INSPIRATION, original.order[1])
        assertTrue(original.isVisible(HomeCardId.COLOR_INSPIRATION))

        val restored = HomeCardLayoutConfig.fromJson(original.toJson())
        assertEquals(original, restored)
    }

    @Test
    fun `fromJson ignores unknown keys and hides newly added cards on legacy configs`() {
        val legacyJson = """{"order":["continue_artwork","daily_quote","unknown_card"],"hidden":["daily_quote"]}"""
        val restored = HomeCardLayoutConfig.fromJson(legacyJson)
        assertEquals(HomeCardId.CONTINUE_ARTWORK, restored.order.first())
        assertFalse(restored.isVisible(HomeCardId.DAILY_QUOTE))
        assertFalse(restored.isVisible(HomeCardId.COLOR_INSPIRATION))
        assertTrue(restored.isVisible(HomeCardId.CONTINUE_ARTWORK))
    }
}
