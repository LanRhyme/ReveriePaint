// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.HomeCardLayoutConfig
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.model.StudioNewsItem
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class HomeDashboardSceneTest {
    @Test fun sharedAndroidQuickActionsRenderIncludingInfiniteCanvas() {
        val scene = ImageComposeScene(1200, 350) {
            QuickCanvasCard(
                homePalette(), null, onLaunchPreset = {}, onOpenCustomCreate = {},
                onOpenTemplates = {}, infinite = IntSize(1200, 800), animation = true,
            )
        }
        try {
            scene.render(0).close()
        } finally {
            scene.close()
        }
    }

    @Test fun emptyHeroAndRecentArtworkUseDifferentActions() {
        var created = false
        var back: (() -> Unit)? = null
        var newsId: String? = null
        var stats = false
        var size: Pair<Int, Int>? = null
        var animation: Pair<Int, Int>? = null
        var opened: String? = null
        val artworks = mutableStateOf(emptyList<HomeArtwork>())
        val quotes = DailyQuoteActions({ null }, { _, _, _ -> null })
        val scene = ImageComposeScene(1440, 960) {
            HomeDashboard(
                artworks = artworks.value, thumbnail = { null }, registerBack = { back = it },
                onOpen = { item, bounds ->
                    assertFalse(assertNotNull(bounds).isEmpty)
                    opened = item.key
                }, onNew = { created = true },
                onQuickCreate = { w, h -> size = w to h },
                onQuickAnimation = { w, h -> animation = w to h },
                onGallery = {}, onSettings = {}, onRecovery = {},
                localEpochMillis = 0L, dailyQuotes = quotes,
                statistics = CreationStatsSummary(currentStreakDays = 3),
                onStatistics = { stats = true },
                news = { colors, editing ->
                    StudioNewsCard(
                        colors, null, UiAnimationSpeed.OFF,
                        listOf(StudioNewsItem("release", "Test", "Local", "Summary")), 6000L,
                        cover = { null }, isEditingLayout = editing,
                        onRequestCover = {}, onClickItem = { newsId = it.id },
                    )
                },
            )
        }
        var time = 1000L
        fun draw() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }
        fun click(label: StringResource, vararg args: Any) {
            val title = runBlocking { getString(label, *args) }
            fun lookup(node: SemanticsNode): SemanticsNode? {
                val strings = node.config.getOrNull(SemanticsProperties.Text)
                if (strings?.any { it.text == title } == true) return node
                return node.children.firstNotNullOfOrNull(::lookup)
            }
            val target = assertNotNull(
                scene.semanticsOwners.firstNotNullOfOrNull { lookup(it.rootSemanticsNode) }, title,
            )
            val point = target.boundsInRoot.center
            // Press and release in the same frame. Rendering a full dashboard between the
            // two can trip the long-press layout editor on a busy software renderer.
            for (event in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    event, point, type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = event == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
                time += 16
            }
            draw()
        }
        try {
            draw()
            assertNull(back)
            click(Res.string.home_edit_layout)
            draw()
            assertNotNull(back).invoke()
            draw()
            assertNull(back)
            time += 750L
            draw()
            click(Res.string.home_hero_empty_cta)
            assertTrue(created)
            click(Res.string.home_news_read_more)
            assertEquals("release", newsId)
            click(Res.string.home_streak_days_chip, 3)
            assertTrue(stats)
            click(Res.string.home_quick_preset_square)
            assertEquals(2048 to 2048, size)
            click(Res.string.home_quick_preset_animation)
            assertEquals(1920 to 1080, animation)
            artworks.value = listOf(HomeArtwork("file", "Canvas", 1L, 400, 300, 4))
            draw()
            time += 750L
            draw()
            click(Res.string.home_hero_continue)
            assertEquals("file", opened)
        } finally {
            scene.close()
        }
    }

    @Test fun activityWeeksStartOnMondayAndExcludeFutureProjects() {
        // 1970-01-01 (day zero) was a Thursday.
        val levels = savedArtworkWeeks(4, listOf(-4L, -3L, 0L, 0L, 3L, 4L, 5L), 2)
        assertEquals(listOf(1, 0, 0, 2, 0, 0, 1), levels.first())
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0), levels.last())
        assertEquals(4, savedArtworkWeeks(4, List(10) { 4L }, 1).single().first())
    }

    @Test fun dashboardShowsSixCardsUntilUserRestoresAnExtraCard() {
        val layout = HomeCardLayoutConfig()
        assertEquals(6, layout.visibleCards().size)
        val restore = layout.hidden.single { it.key == "color_inspiration" }
        val edited = layout.toggleVisibility(restore).moveTo(restore, layout.visibleCards().first())
        assertEquals(restore, HomeCardLayoutConfig.fromJson(edited.toJson()).visibleCards().first())
        assertEquals(layout.visibleCards(), edited.toggleVisibility(restore).visibleCards())
    }

    @Test fun inspirationAvoidsEmptyThumbnailsAndWhiteBackgrounds() {
        assertNull(extractArtworkPalette(0, 5) { _, _ -> error("no pixels") })
        assertNull(extractArtworkPalette(20, 20) { _, _ -> 0x00FF0000 })
        val palette = assertNotNull(extractArtworkPalette(20, 20) { x, _ ->
            if (x == 0) 0xFFFF0000.toInt() else -1
        })
        assertEquals(5, palette.distinct().size)
        assertTrue("#FF0000" in palette)
        assertFalse("#FFFFFF" in palette)
        assertEquals(5, extractArtworkPalette(1, 1) { _, _ -> -1 }?.distinct()?.size)
    }

    @Test fun generatedHarmonyHasFiveValidSwatchesInEveryMode() {
        val samples = List(500) { generateHarmonyPalette(it.toLong()) }
        assertEquals(HarmonyRule.entries.toSet(), samples.map { it.rule }.toSet())
        val rgb = Regex("#[0-9A-F]{6}")
        for (palette in samples) {
            assertEquals(5, palette.hexes.size)
            assertTrue(palette.hexes.all(rgb::matches))
        }
    }
}
