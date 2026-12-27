// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.community.ProjectCommunity
import com.reverie.paint.model.StudioNewsActionType
import com.reverie.paint.model.StudioNewsFeed
import com.reverie.paint.model.localStudioNews
import java.io.File
import java.nio.file.Files
import java.util.Locale
import kotlin.test.*

class DesktopNewsTest {
    private fun withStore(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("reverie-test-news").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun cachedArticlesUseCurrentLanguageAndExpiryAndNeverEnableAndroidOnlyButtons() = withStore { dir ->
        var now = 1_735_689_600_000L // 2025-01-01 UTC
        val json = """
            {"items":[
              {"id":"expired","title":"One","titleZh":"1","endsAt":"2025-01-02T00:00:00Z",
                "pinned":true,"action":{"type":"check_update"}},
              {"id":"new","title":"Two","titleZh":"2","action":{"type":"changelog"}}
            ]}
        """.trimIndent()
        val requests = mutableListOf<String>()
        val store = DesktopNewsStore(dir, { url ->
            requests.add(url)
            if (url.contains("pages.dev")) json.encodeToByteArray() else "bad".encodeToByteArray()
        }, { now })
        val feed = assertNotNull(store.refresh(true, false)).feed
        assertEquals(listOf("1", "2"), feed.items.map { it.title })
        assertEquals(StudioNewsActionType.NONE, feed.items.first().action.type)
        assertEquals(StudioNewsActionType.CHANGELOG, feed.items.last().action.type)
        assertEquals(listOf(StudioNewsFeed.DEFAULT_PRIMARY_FEED_URL, StudioNewsFeed.DEFAULT_PAGES_FALLBACK_URL), requests)
        assertNull(store.refresh(true, false))
        assertEquals(2, requests.size)
        val cached = assertNotNull(store.source(Locale.ENGLISH).cached())
        assertEquals(listOf("One", "Two"), cached.feed.items.map { it.title })
        now += 86_400_000L
        assertEquals("Two", assertNotNull(store.cached(false)).feed.items.single().title)
        assertNotNull(store.refresh(false, true))
        assertTrue(requests.last().endsWith("?t=$now"))
    }

    @Test fun invalidAndOversizeRepliesDoNotReplaceLastValidCache() = withStore { dir ->
        val good = """{"items":[{"id":"ok","title":"Keep me"}]}""".encodeToByteArray()
        var reply = good
        val store = DesktopNewsStore(dir, { reply })
        assertNotNull(store.refresh(false, false))
        for (bad in listOf(byteArrayOf(0xff.toByte()), ByteArray(ProjectCommunity.NEWS_LIMIT + 1), "{".toByteArray())) {
            reply = bad
            assertNull(store.refresh(false, true))
            assertEquals("ok", assertNotNull(store.cached(false)).feed.items.single().id)
        }
        val offline = DesktopNewsStore(dir, { null })
        assertNull(offline.refresh(true, true))
        assertEquals("ok", assertNotNull(offline.cached(true)).feed.items.single().id)
    }

    @Test fun disabledBuildNeverReachesRemoteServicesOrOldNews() = withStore { dir ->
        var calls = 0
        val store = DesktopNewsStore(dir, { calls++; null }, enabled = false)
        val source = store.source(Locale.ENGLISH)
        assertNull(source.refresh(false))
        assertNull(source.refresh(true))
        assertNull(source.cached())
        assertNull(source.cover("https://revp-news.lanrhyme.top/banner.png"))
        assertEquals(0, calls)
        assertTrue(source.changelog().contains(desktopHostVersion))
    }

    @Test fun offlineCardShowsOnlyLatestReleaseAndHasAReadableEmptyFallback() {
        fun article(raw: String) = localStudioNews(raw, "2.0", "News", "Summary", "More") { it }
        val card = article("## [v2.0]\n- **Title**: Body\n- [Link](https://example.org)\n## [v1]\n- Older")
        assertEquals("Title · Link", card.summary)
        assertFalse("Older" in card.bodyMarkdown)
        assertEquals(StudioNewsActionType.CHANGELOG, card.action.type)
        assertTrue(card.isLocalFallback)
        assertEquals("Summary", article("").bodyMarkdown)
        assertEquals("v2.0", article("").title)
    }

    @Test fun coversCannotTriggerRequestsOutsideTheTwoDistributionSites() {
        for (url in listOf(
            "http://revp-news.lanrhyme.top/banner.png", "https://reveriepaint-news.pages.dev:9000/banner.png",
            "https://revp-news.lanrhyme.top.invalid/", "https://revp-news.lanrhyme.top@127.0.0.1/",
            "file:///tmp/cover", "https://user@revp-news.lanrhyme.top/",
        )) assertNull(ProjectCommunity.newsCover(url), url)
    }
}
