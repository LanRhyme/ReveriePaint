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
        assertTrue(t.actionNames.isEmpty())
        assertTrue(t.toolNames.isEmpty())
        assertTrue(t.panelNames.isEmpty())
        assertTrue(t.dialogNames.isEmpty())
        assertTrue(t.homeWidgetNames.isEmpty())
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

    @Test
    fun `parses localized action tool panel and dialog names`() {
        val t = PluginLocalization.parse(
            """
            {
              "name": "示例插件",
              "actions": {"run": "运行", "blank": "   ", "bad": 42},
              "tools": {"invert": "反色工具", "empty": ""},
              "panels": {"palette": "色板面板", "bad": null},
              "dialogs": {"settings": "插件设置", "nested": {"x": "y"}},
              "homeWidgets": {"palette": "主页色板", "blank": "  "}
            }
            """.trimIndent(),
        )!!
        assertEquals("示例插件", t.name)
        assertEquals(mapOf("run" to "运行"), t.actionNames)
        assertEquals(mapOf("invert" to "反色工具"), t.toolNames)
        assertEquals(mapOf("palette" to "色板面板"), t.panelNames)
        assertEquals(mapOf("settings" to "插件设置"), t.dialogNames)
        assertEquals(mapOf("palette" to "主页色板"), t.homeWidgetNames)
    }

    @Test
    fun `non object action tool panel dialog sections yield empty maps`() {
        val t = PluginLocalization.parse(
            """{"name":null,"description":123,"actions":"nope","tools":[],"panels":5,"dialogs":null}""",
        )!!
        assertNull(t.name)
        assertNull(t.description)
        assertTrue(t.actionNames.isEmpty())
        assertTrue(t.toolNames.isEmpty())
        assertTrue(t.panelNames.isEmpty())
        assertTrue(t.dialogNames.isEmpty())
        assertNull(t.readmePath)
    }

    @Test
    fun `parses optional localized readme path safely`() {
        val valid = PluginLocalization.parse("""{"readme": "i18n/README.zh-CN.md"}""")!!
        assertEquals("i18n/README.zh-CN.md", valid.readmePath)

        val unsafe = PluginLocalization.parse("""{"readme": "../escape.md"}""")!!
        assertNull(unsafe.readmePath)

        val blank = PluginLocalization.parse("""{"readme": "  "}""")!!
        assertNull(blank.readmePath)
    }
}
