/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioNewsModelsTest {

    @Test
    fun `parseFeed resolves localization, sorting, schedule window, and version bounds`() {
        val json = """
            {
              "schemaVersion": 1,
              "enabled": true,
              "updatedAt": "2026-12-15T12:00:00Z",
              "carouselIntervalMs": 5500,
              "items": [
                {
                  "id": "future-item",
                  "startsAt": "2026-12-16T00:00:00Z",
                  "tag": "Future",
                  "title": "Tomorrow"
                },
                {
                  "id": "expired-item",
                  "endsAt": "2026-12-15T10:00:00Z",
                  "tag": "Old",
                  "title": "Expired"
                },
                {
                  "id": "newer-app-only",
                  "minAppVersion": "1.14.0",
                  "tag": "Update",
                  "title": "Only 1.14+"
                },
                {
                  "id": "legacy-prompt",
                  "maxAppVersion": "1.12.9",
                  "tag": "Upgrade",
                  "title": "Please Upgrade"
                },
                {
                  "id": "normal-item",
                  "pinned": false,
                  "priority": 100,
                  "tag": "Tips",
                  "tagZh": "技巧",
                  "title": "Brush Tips",
                  "titleZh": "笔刷技巧",
                  "summary": "English summary",
                  "summaryZh": "中文摘要",
                  "action": {
                    "type": "url",
                    "label": "Open",
                    "labelZh": "打开",
                    "target": "javascript:alert(1)"
                  }
                },
                {
                  "id": "pinned-market",
                  "pinned": true,
                  "priority": 10,
                  "tone": "accent",
                  "tag": "Market",
                  "tagZh": "插件市场",
                  "title": "Market Launch",
                  "titleZh": "插件市场上线",
                  "summary": "Install plugins in one tap",
                  "summaryZh": "现已支持一键安装插件",
                  "coverUrl": "https://revp-news.lanrhyme.top/assets/banner.png",
                  "action": {
                    "type": "plugin_market",
                    "label": "Browse",
                    "labelZh": "去看看",
                    "target": "top.lanrhyme.countdown"
                  }
                }
              ]
            }
        """.trimIndent()

        val nowMs = StudioNewsFeedParser.parseIsoEpochMs("2026-12-15T12:00:00Z")!!
        val zhFeed = StudioNewsFeedParser.parseFeed(
            rawJson = json,
            preferChinese = true,
            appVersion = "1.13.1",
            nowEpochMs = nowMs,
        )

        assertTrue(zhFeed.enabled)
        assertEquals(5500L, zhFeed.carouselIntervalMs)
        assertEquals(listOf("pinned-market", "normal-item"), zhFeed.items.map { it.id })

        val pinned = zhFeed.items[0]
        assertEquals("插件市场", pinned.tag)
        assertEquals("插件市场上线", pinned.title)
        assertEquals(StudioNewsTone.ACCENT, pinned.tone)
        assertEquals("https://revp-news.lanrhyme.top/assets/banner.png", pinned.coverUrl)
        assertEquals(StudioNewsActionType.PLUGIN_MARKET, pinned.action.type)
        assertEquals("去看看", pinned.action.label)
        assertEquals("top.lanrhyme.countdown", pinned.action.target)

        // Unsafe javascript: URL action is downgraded to NONE
        val normal = zhFeed.items[1]
        assertEquals(StudioNewsActionType.NONE, normal.action.type)
        assertNull(normal.action.target)

        // English selection check
        val enFeed = StudioNewsFeedParser.parseFeed(
            rawJson = json,
            preferChinese = false,
            appVersion = "1.13.1",
            nowEpochMs = nowMs,
        )
        assertEquals("Market Launch", enFeed.items[0].title)
        assertEquals("Browse", enFeed.items[0].action.label)
    }

    @Test
    fun `parseFeed respects enabled kill switch`() {
        val feed = StudioNewsFeedParser.parseFeed(
            rawJson = """{"enabled": false, "items": [{"id":"a","title":"Visible"}]}""",
            preferChinese = false,
            appVersion = "1.13.1",
            nowEpochMs = 1000L,
        )
        assertFalse(feed.enabled)
        assertTrue(feed.items.isEmpty())
    }

    @Test
    fun `parseIsoEpochMs handles UTC and offset timestamps`() {
        val utc = StudioNewsFeedParser.parseIsoEpochMs("2026-12-15T12:00:00Z")
        val plus8 = StudioNewsFeedParser.parseIsoEpochMs("2026-12-15T20:00:00+08:00")
        assertEquals(utc, plus8)
        assertNull(StudioNewsFeedParser.parseIsoEpochMs("not-a-date"))
    }
}
