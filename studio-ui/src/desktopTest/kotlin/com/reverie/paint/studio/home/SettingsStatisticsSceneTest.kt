// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.model.DailyActivity
import com.reverie.paint.studio.StudioState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SettingsStatisticsSceneTest {
    @Test
    fun settingsDeepLinkDisplaysTheCalendarAndCanSelectAYearBoundaryOnBothLayouts() {
        val today = "2025-01-01"
        val previous = "2024-12-31"
        val stats = CreationStatsSummary(
            totalStrokes = 14_000L,
            totalDurationSeconds = 4_300L,
            totalCanvases = 1,
            totalExports = 3,
            dailyActivities = mapOf(previous to DailyActivity(previous, 121, 155)),
            topAspectRatios = listOf("16:9" to 1),
            topBrushes = listOf("Basic mix" to 14),
            asOfDate = today,
        )
        for (width in listOf(1440, 430)) {
            val state = StudioState()
            val scene = ImageComposeScene(width, 960) {
                StudioTheme(state) {
                    HomeSettings(
                        state, {}, {}, {}, initialPage = SettingsSubPage.STATISTICS,
                        statistics = { CreationStatisticsContent(stats, {}) },
                    )
                }
            }
            var clock = 0L
            fun draw() {
                repeat(5) {
                    Snapshot.sendApplyNotifications()
                    clock += 16_000_000L
                    scene.render(clock).close()
                }
            }
            fun day(date: String): SemanticsNode {
                fun find(node: SemanticsNode): SemanticsNode? {
                    if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(date) == true) {
                        return node
                    }
                    return node.children.firstNotNullOfOrNull(::find)
                }
                return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, date)
            }
            try {
                draw()
                assertEquals(true, day(today).config.getOrNull(SemanticsProperties.Selected))
                assertTrue(day(previous).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                draw()
                assertEquals(true, day(previous).config.getOrNull(SemanticsProperties.Selected))
                assertEquals(false, day(today).config.getOrNull(SemanticsProperties.Selected))
            } finally {
                scene.close()
            }
        }
    }
}
