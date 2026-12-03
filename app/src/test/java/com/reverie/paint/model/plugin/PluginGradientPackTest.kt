/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginGradientPackTest.kt - 资源包渐变解析单元测试 (reverie-gradients JSON)
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginGradientPackTest {

    @Test
    fun `parses reverie gradients json`() {
        val json = """
            {"format":"reverie-gradients","gradients":[
              {"name":"Dusk","stops":[
                {"pos":0,"color":"#2c0b38"},
                {"pos":0.5,"color":"#B82E55"},
                {"pos":1,"color":"#FFF6A5"}
              ]},
              {"name":"Alpha","stops":[
                {"pos":0.2,"color":"#80FF0000"},
                {"pos":0.8,"color":"#0000FF00"}
              ]}
            ]}
        """.trimIndent()
        val gradients = PluginGradientPack.parse(json)!!
        assertEquals(2, gradients.size)
        assertEquals("Dusk", gradients[0].name)
        assertEquals(listOf(0f, 0.5f, 1f), gradients[0].stops.map { it.position })
        assertEquals(0xFF2C0B38.toInt(), gradients[0].stops[0].colorArgb)
        assertEquals("Alpha", gradients[1].name)
        assertEquals(0x80FF0000.toInt(), gradients[1].stops[0].colorArgb)
        assertEquals(0x0000FF00, gradients[1].stops[1].colorArgb)
    }

    @Test
    fun `rejects malformed json packs`() {
        assertNull(PluginGradientPack.parse("not json"))
        assertNull(PluginGradientPack.parse("{}"))
        assertNull(PluginGradientPack.parse("""{"format":"reverie-palette","gradients":[]}"""))
        assertNull(PluginGradientPack.parse("""{"format":"reverie-gradients"}"""))
        assertNull(PluginGradientPack.parse("""{"format":"reverie-gradients","gradients":[]}"""))
        assertNull(
            PluginGradientPack.parse(
                """{"format":"reverie-gradients","gradients":[{"name":"","stops":[{"pos":0,"color":"#FFFFFF"},{"pos":1,"color":"#000000"}]}]}"""
            )
        )
    }

    @Test
    fun `rejects invalid stop positions`() {
        fun pack(stops: String) =
            """{"format":"reverie-gradients","gradients":[{"name":"X","stops":[$stops]}]}"""
        // 缺少 pos / 越界 / 非递增
        assertNull(PluginGradientPack.parse(pack("""{"color":"#FFFFFF"},{"pos":1,"color":"#000000"}""")))
        assertNull(PluginGradientPack.parse(pack("""{"pos":-0.1,"color":"#FFFFFF"},{"pos":1,"color":"#000000"}""")))
        assertNull(PluginGradientPack.parse(pack("""{"pos":0,"color":"#FFFFFF"},{"pos":1.2,"color":"#000000"}""")))
        assertNull(PluginGradientPack.parse(pack("""{"pos":0.8,"color":"#FFFFFF"},{"pos":0.3,"color":"#000000"}""")))
        assertNull(PluginGradientPack.parse(pack("""{"pos":0.5,"color":"#FFFFFF"},{"pos":0.5,"color":"#000000"}""")))
        assertNull(PluginGradientPack.parse(pack("""{"pos":0,"color":"red"},{"pos":1,"color":"#000000"}""")))
    }

    @Test
    fun `enforces stop count limits`() {
        fun pack(stops: String) =
            """{"format":"reverie-gradients","gradients":[{"name":"X","stops":[$stops]}]}"""
        assertNull(PluginGradientPack.parse(pack("""{"pos":0,"color":"#FFFFFF"}""")))
        val tooMany = (0..PluginGradientPack.MAX_STOPS).joinToString(",") {
            """{"pos":${it.toDouble() / (PluginGradientPack.MAX_STOPS + 1)},"color":"#FFFFFF"}"""
        }
        assertNull(PluginGradientPack.parse(pack(tooMany)))
        val maxStops = (0 until PluginGradientPack.MAX_STOPS).joinToString(",") {
            """{"pos":${it.toDouble() / PluginGradientPack.MAX_STOPS},"color":"#FFFFFF"}"""
        }
        assertEquals(PluginGradientPack.MAX_STOPS, PluginGradientPack.parse(pack(maxStops))!![0].stops.size)
    }

    @Test
    fun `enforces gradient count and name limits`() {
        val entry = """{"name":"G","stops":[{"pos":0,"color":"#FFFFFF"},{"pos":1,"color":"#000000"}]}"""
        val tooMany = (0 until PluginGradientPack.MAX_GRADIENTS + 1).joinToString(",") { entry }
        assertNull(PluginGradientPack.parse("""{"format":"reverie-gradients","gradients":[$tooMany]}"""))
        val maxCount = (0 until PluginGradientPack.MAX_GRADIENTS).joinToString(",") { entry }
        assertEquals(PluginGradientPack.MAX_GRADIENTS, PluginGradientPack.parse("""{"format":"reverie-gradients","gradients":[$maxCount]}""")!!.size)
        val longName = "n".repeat(PluginGradientPack.MAX_NAME_LENGTH + 1)
        assertNull(
            PluginGradientPack.parse(
                """{"format":"reverie-gradients","gradients":[{"name":"$longName","stops":[{"pos":0,"color":"#FFFFFF"},{"pos":1,"color":"#000000"}]}]}"""
            )
        )
    }
}