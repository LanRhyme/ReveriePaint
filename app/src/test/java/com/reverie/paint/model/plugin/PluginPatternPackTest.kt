/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPatternPackTest.kt - 资源包图案清单解析单元测试 (reverie-patterns JSON)
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginPatternPackTest {

    @Test
    fun `parses reverie patterns manifest`() {
        val json = """
            {"format":"reverie-patterns","patterns":[
              {"name":"Paper","file":"patterns/paper.png"},
              {"name":"Canvas","file":"patterns/canvas.PNG"}
            ]}
        """.trimIndent()
        val patterns = PluginPatternPack.parse(json)!!
        assertEquals(2, patterns.size)
        assertEquals("Paper", patterns[0].name)
        assertEquals("patterns/paper.png", patterns[0].file)
        assertEquals("Canvas", patterns[1].name)
        assertEquals("patterns/canvas.PNG", patterns[1].file)
    }

    @Test
    fun `rejects malformed manifests`() {
        assertNull(PluginPatternPack.parse("not json"))
        assertNull(PluginPatternPack.parse("{}"))
        assertNull(PluginPatternPack.parse("""{"format":"reverie-palette","patterns":[{"name":"X","file":"x.png"}]}"""))
        assertNull(PluginPatternPack.parse("""{"format":"reverie-patterns"}"""))
        assertNull(PluginPatternPack.parse("""{"format":"reverie-patterns","patterns":[]}"""))
        assertNull(PluginPatternPack.parse("""{"format":"reverie-patterns","patterns":[{"name":"","file":"x.png"}]}"""))
        assertNull(PluginPatternPack.parse("""{"format":"reverie-patterns","patterns":[{"name":"X"}]}"""))
    }

    @Test
    fun `rejects unsafe file paths`() {
        fun pack(file: String) =
            """{"format":"reverie-patterns","patterns":[{"name":"X","file":"$file"}]}"""
        assertNull(PluginPatternPack.parse(pack("../evil.png")))
        assertNull(PluginPatternPack.parse(pack("patterns/../../evil.png")))
        assertNull(PluginPatternPack.parse(pack("/absolute/evil.png")))
        assertNull(PluginPatternPack.parse(pack("patterns\\\\evil.png")))
        assertNull(PluginPatternPack.parse(pack("C:/evil.png")))
        assertNull(PluginPatternPack.parse(pack("patterns//double.png")))
    }

    @Test
    fun `rejects non png files`() {
        fun pack(file: String) =
            """{"format":"reverie-patterns","patterns":[{"name":"X","file":"$file"}]}"""
        assertNull(PluginPatternPack.parse(pack("patterns/x.jpg")))
        assertNull(PluginPatternPack.parse(pack("patterns/x.svg")))
        assertNull(PluginPatternPack.parse(pack("patterns/x")))
    }

    @Test
    fun `enforces pattern count and name limits`() {
        val entry = """{"name":"P","file":"patterns/p.png"}"""
        val tooMany = (0 until PluginPatternPack.MAX_PATTERNS + 1).joinToString(",") { entry }
        assertNull(PluginPatternPack.parse("""{"format":"reverie-patterns","patterns":[$tooMany]}"""))
        val maxCount = (0 until PluginPatternPack.MAX_PATTERNS).joinToString(",") { entry }
        assertEquals(
            PluginPatternPack.MAX_PATTERNS,
            PluginPatternPack.parse("""{"format":"reverie-patterns","patterns":[$maxCount]}""")!!.size,
        )
        val longName = "n".repeat(PluginPatternPack.MAX_NAME_LENGTH + 1)
        assertNull(
            PluginPatternPack.parse(
                """{"format":"reverie-patterns","patterns":[{"name":"$longName","file":"patterns/p.png"}]}"""
            )
        )
    }
}