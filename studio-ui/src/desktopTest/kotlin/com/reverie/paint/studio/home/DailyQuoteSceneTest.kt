// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@file:Suppress("DEPRECATION")

package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.model.CachedDailyQuote
import com.reverie.paint.model.DailyQuote
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class DailyQuoteSceneTest {
    @Test fun expiredCacheRefreshesAutomaticallyAndManualFailuresKeepGoodData() {
        val state = StudioState().apply { appearance.speed = UiAnimationSpeed.OFF }
        val requested = mutableListOf<Boolean>()
        val events = mutableListOf<String>()
        var visible by mutableStateOf(true)
        var chinese by mutableStateOf(false)
        var editing by mutableStateOf(false)
        val actions = DailyQuoteActions(
            read = { CachedDailyQuote(DailyQuote("Cached", "Writer"), "2020-01-01", false) },
            refresh = { language, date, _ ->
                requested += language
                if (requested.size == 2) null else {
                    CachedDailyQuote(DailyQuote(if (language) "Poem" else "Fresh", "Artist"), date, language)
                }
            },
        )
        val clipboard = object : ClipboardManager {
            override fun getText(): AnnotatedString? = null
            override fun setText(annotatedString: AnnotatedString) { events += annotatedString.text }
        }
        val scene = ImageComposeScene(560, 760, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state) {
                CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                    if (visible) DailyQuoteTile(homePalette(), null, actions, chinese, "day", editing, events::add)
                }
            }
        }
        var time = 0L
        fun render() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(time++ * 32_000_000L).close()
            }
        }
        fun find(text: String): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.unmergedRootSemanticsNode) }
        }
        fun click(text: String) {
            val action = generateSequence(assertNotNull(find(text), text)) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action, text)())
            render()
        }
        try {
            val refresh = runBlocking { getString(Res.string.home_quote_refresh) }
            render()
            assertEquals(listOf(false), requested)
            assertNotNull(find("Fresh"))
            click("Fresh")
            assertEquals(listOf("Fresh — Artist", runBlocking { getString(Res.string.home_quote_copied) }), events)
            click(refresh)
            assertNotNull(find("Fresh"))
            assertEquals(listOf(false, false), requested)
            visible = false
            render()
            visible = true
            render()
            assertEquals(2, requested.size)
            chinese = true
            render()
            assertNotNull(find("Poem"))
            assertEquals(listOf(false, false, true), requested)
            editing = true
            render()
            assertNull(find(refresh))
            assertEquals(3, requested.size)
        } finally {
            scene.close()
        }
    }
    @Test fun cachedDayAndAttributionSurviveAFailedAutomaticFetch() = runBlocking {
        val entry = CachedDailyQuote(DailyQuote("Keep", "Writer", "Book"), "2020-01-01", true)
        val actions = DailyQuoteActions({ entry }, { _, _, _ -> null })
        assertEquals(entry, actions.load(true))
        val labels = com.reverie.paint.model.QuoteAttribution("Hitokoto", "Poetry", "Unknown")
        assertNull(actions.update(true, "2020-01-02", labels))
        assertEquals(entry, actions.peek(true))
        assertNull(actions.peek(false))
    }
}
