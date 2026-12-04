/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginLocalizationTest.kt - 插件 i18n 覆盖文本解析单元测试 (纯 org.json 逻辑)
 */
package com.reverie.paint.core.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginLocalizationTest {

    @Test
    fun `blank name and description become null`() {
        val blank = PluginLocalization.parse("""{"name":"   ","description":""}""")!!
        assertNull(blank.name)
        assertNull(blank.description)
        val named = PluginLocalization.parse("""{"name":"Blur","description":"Soft blur"}""")!!
        assertEquals("Blur", named.name)
        assertEquals("Soft blur", named.description)
    }

    @Test
    fun `missing keys yield null fields and empty maps`() {
        val t = PluginLocalization.parse("{}")
        assertNotNull(t)
        assertNull(t!!.name)
        assertNull(t.description)
        assertTrue(t.paramLabels.isEmpty())
        assertTrue(t.optionLabels.isEmpty())
    }

    @Test
    fun `param labels are parsed and blank values skipped`() {
        val t = PluginLocalization.parse("""{"params":{"amount":"Amount","radius":"","ghost":"  "}}""")!!
        assertEquals(mapOf("amount" to "Amount"), t.paramLabels)
    }

    @Test
    fun `nested options map is parsed`() {
        val t = PluginLocalization.parse(
            """{"options":{"mode":{"soft":"Soft","hard":"Hard","blank":"  "}}}""",
        )!!
        assertEquals(setOf("mode"), t.optionLabels.keys)
        assertEquals(mapOf("soft" to "Soft", "hard" to "Hard"), t.optionLabels["mode"])
    }

    @Test
    fun `non object options entry is skipped`() {
        val t = PluginLocalization.parse(
            """{"options":{"mode":"notAnObject","num":5,"size":{"a":"A"}}}""",
        )!!
        assertEquals(setOf("size"), t.optionLabels.keys)
        assertEquals(mapOf("a" to "A"), t.optionLabels["size"])
    }

    @Test
    fun `empty option map and non object params are dropped`() {
        val t = PluginLocalization.parse("""{"params":"nope","options":{"mode":{}}}""")!!
        assertTrue(t.paramLabels.isEmpty())
        assertTrue(t.optionLabels.isEmpty())
    }

    @Test
    fun `malformed json returns null`() {
        assertNull(PluginLocalization.parse("not json"))
        assertNull(PluginLocalization.parse(""))
        assertNull(PluginLocalization.parse("""{"name":"Blur" """))
        assertNull(PluginLocalization.parse("[]"))
        assertNull(PluginLocalization.parse("null"))
    }
}
