/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginMarketTest {

    @Test
    fun `parseCatalog parses valid entries and rejects invalid downloadUrl or id`() {
        val json = """
            {
              "name": "ReveriePaint Plugins",
              "updatedAt": "2026-12-15T00:00:00Z",
              "plugins": [
                {
                  "id": "top.lanrhyme.countdown",
                  "name": "Drawing Countdown",
                  "nameI18n": { "zh-CN": "绘画倒计时" },
                  "version": "1.0.0",
                  "minAppVersion": "1.12.0",
                  "apiVersion": 1,
                  "type": "script_js",
                  "author": "LanRhyme",
                  "description": "Floating timer",
                  "descriptionI18n": { "zh-CN": "悬浮倒计时" },
                  "license": "GPL-3.0-or-later",
                  "tags": ["timer", "timer", "workflow"],
                  "permissions": ["document_meta"],
                  "downloadUrl": "https://example.com/countdown.revplugin",
                  "readmeUrl": "https://example.com/README.md",
                  "readmeI18n": { "zh-CN": "https://example.com/README.zh-CN.md" }
                },
                {
                  "id": "../bad",
                  "name": "Bad ID",
                  "version": "1.0.0",
                  "type": "script_js",
                  "downloadUrl": "https://example.com/bad.revplugin"
                },
                {
                  "id": "org.example.ftp",
                  "name": "Bad URL",
                  "version": "1.0.0",
                  "type": "script_js",
                  "downloadUrl": "ftp://example.com/bad.revplugin"
                }
              ]
            }
        """.trimIndent()

        val catalog = PluginMarketParser.parseCatalog(json)
        assertEquals("ReveriePaint Plugins", catalog.name)
        assertEquals(1, catalog.plugins.size)
        val entry = catalog.plugins.first()
        assertEquals("top.lanrhyme.countdown", entry.id)
        assertEquals(listOf("timer", "workflow"), entry.tags)
        assertEquals(setOf(PluginPermission.DOCUMENT_META), entry.permissions)
        assertEquals("绘画倒计时", entry.localizedName("zh-CN"))
        assertEquals("绘画倒计时", entry.localizedName("zh"))
        assertEquals("Drawing Countdown", entry.localizedName("ja-JP"))
        assertEquals("https://example.com/README.zh-CN.md", entry.localizedReadmeUrl("zh-CN"))
        assertEquals("https://example.com/README.md", entry.localizedReadmeUrl("en-US"))
    }

    @Test
    fun `compatibility and update checks honor semver, apiVersion, and unknown permissions`() {
        val entry = MarketPluginEntry(
            id = "org.example.test",
            name = "Test",
            version = "1.2.0",
            minAppVersion = "1.12.0",
            maxAppVersion = "1.14.0",
            apiVersion = 1,
            typeWire = "script_js",
            downloadUrl = "https://example.com/test.revplugin",
        )
        assertTrue(entry.isCompatibleWith("1.13.1"))
        assertFalse(entry.isCompatibleWith("1.11.9"))
        assertFalse(entry.isCompatibleWith("1.15.0"))
        assertTrue(entry.hasUpdateFor("1.1.9"))
        assertFalse(entry.hasUpdateFor("1.2.0"))
        assertFalse(entry.hasUpdateFor("1.3.0"))

        val futurePerm = entry.copy(unknownPermissions = setOf("future_perm"))
        assertFalse(futurePerm.isCompatibleWith("1.13.1"))

        val futureApi = entry.copy(apiVersion = PluginManifest.CURRENT_API_VERSION + 1)
        assertFalse(futureApi.isCompatibleWith("1.13.1"))
    }

    @Test
    fun `filterAndSort puts localized descriptions first while preserving relative order`() {
        val a = MarketPluginEntry(
            id = "a.one",
            name = "Alpha",
            version = "1.0.0",
            minAppVersion = "1.12.0",
            typeWire = "script_js",
            description = "Alpha",
            downloadUrl = "https://example.com/a.revplugin",
        )
        val b = MarketPluginEntry(
            id = "b.two",
            name = "Beta",
            version = "1.0.0",
            minAppVersion = "1.12.0",
            typeWire = "script_js",
            description = "Beta",
            descriptionI18n = mapOf("zh-CN" to "测试插件"),
            downloadUrl = "https://example.com/b.revplugin",
        )
        val sorted = PluginMarketParser.filterAndSort(listOf(a, b), "", null, "zh-CN")
        assertEquals(listOf("b.two", "a.one"), sorted.map { it.id })

        val filtered = PluginMarketParser.filterAndSort(listOf(a, b), "测试", null, "zh-CN")
        assertEquals(listOf("b.two"), filtered.map { it.id })
    }

    @Test
    fun `url validator accepts http and https and rejects invalid schemes`() {
        assertEquals("https://example.com/index.json", PluginMarketUrlValidator.normalizeOrNull("  https://example.com/index.json  "))
        assertEquals("http://127.0.0.1:8080/index.json", PluginMarketUrlValidator.normalizeOrNull("http://127.0.0.1:8080/index.json"))
        assertNull(PluginMarketUrlValidator.normalizeOrNull("javascript:alert(1)"))
        assertNull(PluginMarketUrlValidator.normalizeOrNull("file:///etc/passwd"))
        assertNull(PluginMarketUrlValidator.normalizeOrNull("https://"))
    }
}
