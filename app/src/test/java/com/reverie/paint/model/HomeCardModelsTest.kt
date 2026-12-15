/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCardModelsTest {
    private val continueKey = HomeCardKey.Builtin(HomeCardId.CONTINUE_ARTWORK)
    private val quoteKey = HomeCardKey.Builtin(HomeCardId.DAILY_QUOTE)
    private val colorKey = HomeCardKey.Builtin(HomeCardId.COLOR_INSPIRATION)

    @Test
    fun `default config hides extra cards and keeps at least one visible`() {
        var config = HomeCardLayoutConfig()
        assertEquals(6, config.visibleCards().size)
        assertFalse(config.isVisible(HomeCardId.COLOR_INSPIRATION.let { HomeCardKey.Builtin(it) }))

        // 依次隐藏到只剩一张时，不允许再隐藏最后一张
        for (id in HomeCardId.DEFAULT_ORDER) {
            val key = HomeCardKey.Builtin(id)
            if (config.visibleCards().size > 1 && config.isVisible(key)) {
                config = config.toggleVisibility(key)
            }
        }
        assertEquals(1, config.visibleCards().size)
        val last = config.visibleCards().single()
        assertEquals(1, config.toggleVisibility(last).visibleCards().size)
    }

    @Test
    fun `moveTo reorders cards and roundtrips json cleanly`() {
        val original = HomeCardLayoutConfig()
            .toggleVisibility(colorKey)
            .moveTo(colorKey, quoteKey)

        assertEquals(colorKey, original.order[1])
        assertTrue(original.isVisible(colorKey))

        val restored = HomeCardLayoutConfig.fromJson(original.toJson())
        assertEquals(original, restored)
    }

    @Test
    fun `fromJson ignores unknown keys and hides newly added cards on legacy configs`() {
        val legacyJson = """{"order":["continue_artwork","daily_quote","unknown_card"],"hidden":["daily_quote"]}"""
        val restored = HomeCardLayoutConfig.fromJson(legacyJson)
        assertEquals(continueKey, restored.order.first())
        assertFalse(restored.isVisible(quoteKey))
        assertFalse(restored.isVisible(colorKey))
        assertTrue(restored.isVisible(continueKey))
    }

    @Test
    fun `plugin widget defaults to hidden tray until added and roundtrips`() {
        val widget = HomeCardKey.PluginWidget("org.example.studio", "quote")
        val available = listOf(widget)
        val base = HomeCardLayoutConfig()

        assertFalse(widget in base.visibleCards(available))
        assertTrue(widget in base.hiddenCards(available))

        val shown = base.toggleVisibility(widget, available)
        assertTrue(widget in shown.visibleCards(available))

        val restored = HomeCardLayoutConfig.fromJson(shown.toJson())
        assertTrue(widget in restored.visibleCards(available))

        val hiddenAgain = restored.toggleVisibility(widget, available)
        assertFalse(widget in hiddenAgain.visibleCards(available))
        assertTrue(widget in hiddenAgain.hiddenCards(available))
    }

    @Test
    fun `plugin widget disappears while unavailable and returns with saved placement`() {
        val widget = HomeCardKey.PluginWidget("org.example.studio", "quote")
        val shown = HomeCardLayoutConfig().toggleVisibility(widget, listOf(widget))

        val disabled = shown.visibleCards(emptyList())
        assertFalse(widget in disabled)
        assertTrue(disabled.isNotEmpty())

        assertTrue(widget in shown.visibleCards(listOf(widget)))
    }

    @Test
    fun `plugin widget visibility is capped`() {
        val widgets = (0 until 5).map { HomeCardKey.PluginWidget("org.example.studio", "w$it") }
        var config = HomeCardLayoutConfig()
        for (widget in widgets.take(HomeCardLayoutConfig.MAX_VISIBLE_PLUGIN_WIDGETS)) {
            config = config.toggleVisibility(widget, widgets)
        }
        assertTrue(widgets.take(4).all { config.isVisible(it, widgets) })

        val blocked = config.toggleVisibility(widgets[4], widgets)
        assertFalse(widgets[4] in blocked.visibleCards(widgets))
        assertEquals(4, blocked.visibleCards(widgets).count { it is HomeCardKey.PluginWidget })
    }

    @Test
    fun `withoutPluginWidgets removes only that plugin keys`() {
        val keep = HomeCardKey.PluginWidget("org.example.a", "one")
        val drop = HomeCardKey.PluginWidget("org.example.b", "two")
        val config = HomeCardLayoutConfig()
            .toggleVisibility(keep, listOf(keep, drop))
            .toggleVisibility(drop, listOf(keep, drop))
            .withoutPluginWidgets("org.example.b")

        assertTrue(keep in config.order)
        assertFalse(drop in config.order)
        assertFalse(drop in config.hidden)
    }
}
