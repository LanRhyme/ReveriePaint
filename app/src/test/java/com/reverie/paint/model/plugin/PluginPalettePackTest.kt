/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPalettePackTest.kt - 资源包色板解析单元测试 (JSON + GIMP .gpl)
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginPalettePackTest {

    @Test
    fun `parses reverie palette json`() {
        val json = """
            {"format":"reverie-palette","version":1,"palettes":[
              {"name":"Test","colors":["#aabbcc","#11223344"]}
            ]}
        """.trimIndent()
        val palettes = PluginPalettePack.parse(json)!!
        assertEquals(1, palettes.size)
        assertEquals("Test", palettes[0].name)
        assertEquals(listOf("#AABBCC", "#223344"), palettes[0].colors)
    }

    @Test
    fun `rejects malformed json packs`() {
        assertNull(PluginPalettePack.parse("not json"))
        assertNull(PluginPalettePack.parse("{}"))
        assertNull(PluginPalettePack.parse("""{"palettes":[]}"""))
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"","colors":["#FFFFFF"]}]}"""))
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":[]}]}"""))
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":["red"]}]}"""))
    }

    @Test
    fun `parses gimp gpl format`() {
        val gpl = """
            GIMP Palette
            Name: My Colors
            Columns: 4
            # comment
            255 0 0 Red
            0 255 0 Green
            0 0 255 Blue
        """.trimIndent()
        val palettes = PluginPalettePack.parse(gpl)!!
        assertEquals(1, palettes.size)
        assertEquals("My Colors", palettes[0].name)
        assertEquals(listOf("#FF0000", "#00FF00", "#0000FF"), palettes[0].colors)
    }

    @Test
    fun `gpl skips invalid lines and rejects empty`() {
        val gpl = """
            GIMP Palette
            300 0 0 out of range
            abc 0 0 not numbers
            10 20 30 Valid
        """.trimIndent()
        val palettes = PluginPalettePack.parse(gpl)!!
        assertEquals(listOf("#0A141E"), palettes[0].colors)
        assertNull(PluginPalettePack.parse("GIMP Palette\n# only comments"))
    }

    @Test
    fun `enforces palette and color count limits`() {
        val tooMany = (0 until PluginPalettePack.MAX_PALETTES + 1).joinToString(",") {
            """{"name":"P$it","colors":["#FFFFFF"]}"""
        }
        assertNull(PluginPalettePack.parse("""{"palettes":[$tooMany]}"""))
        val tooManyColors = (0 until PluginPalettePack.MAX_COLORS + 1).joinToString(",") { "\"#FFFFFF\"" }
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":[$tooManyColors]}]}"""))
    }

    @Test
    fun `gpl is truncated at max colors`() {
        val sb = StringBuilder("GIMP Palette\nName: Many\n")
        repeat(PluginPalettePack.MAX_COLORS + 10) { i ->
            sb.append("${i % 256} 0 0 c$i\n")
        }
        val palettes = PluginPalettePack.parse(sb.toString())!!
        assertEquals(1, palettes.size)
        assertEquals(PluginPalettePack.MAX_COLORS, palettes[0].colors.size)
        assertEquals("#000000", palettes[0].colors.first())
        assertEquals("#FF0000", palettes[0].colors[PluginPalettePack.MAX_COLORS - 1])
    }

    @Test
    fun `json palette with an invalid hex color is rejected`() {
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":["#GGGGGG"]}]}"""))
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":["#FFF"]}]}"""))
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":["FFFFFF"]}]}"""))
        // 合法条目之后出现非法条目 → 整包拒绝
        assertNull(PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":["#FFFFFF","nope"]}]}"""))
        // 全部合法时仍可解析
        val ok = PluginPalettePack.parse("""{"palettes":[{"name":"X","colors":["#ffffff"]}]}""")!!
        assertEquals(listOf("#FFFFFF"), ok[0].colors)
    }

    @Test
    fun `gpl blank or missing name header falls back to default name`() {
        val blank = PluginPalettePack.parse("GIMP Palette\nName:   \n255 0 0 Red\n")!!
        assertEquals("GIMP Palette", blank[0].name)
        val missing = PluginPalettePack.parse("GIMP Palette\n255 0 0 Red\n")!!
        assertEquals("GIMP Palette", missing[0].name)
    }

    @Test
    fun `gpl name longer than limit is truncated`() {
        val long = "n".repeat(PluginPalettePack.MAX_NAME_LENGTH + 50)
        val palettes = PluginPalettePack.parse("GIMP Palette\nName: $long\n0 0 0 Black\n")!!
        assertEquals(PluginPalettePack.MAX_NAME_LENGTH, palettes[0].name.length)
    }
}