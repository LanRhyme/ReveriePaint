// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.SnapshotLimits
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeSettingsSceneTest {
    @Test fun autoSaveIntervalsShowRealMinutesInTheGeneralPage() {
        val state = StudioState()
        val scene = ImageComposeScene(1440, 960) {
            StudioTheme(state) {
                HomeSettings(state, {}, {}, {}, onRecovery = {}, showExit = false)
            }
        }
        try {
            repeat(8) {
                Snapshot.sendApplyNotifications()
                scene.render(it * 16_000_000L).close()
            }
            fun contains(node: SemanticsNode, text: String): Boolean =
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    node.children.any { contains(it, text) }
            assertEquals(SnapshotLimits.DEFAULT, state.autoSaveMaxSnapshots)
            assertTrue(state.autoSaveToastEnabled)
            val toast = runBlocking { getString(Res.string.settings_auto_save_toast) }
            assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, toast) }, toast)
            for (count in SnapshotLimits.choices) {
                val unit = if (count == SnapshotLimits.DEFAULT) Res.string.settings_snapshot_count_default
                else Res.string.settings_snapshot_count_unit
                val label = runBlocking { getString(unit, count) }
                assertTrue(label.contains(count.toString()) && '%' !in label, label)
                assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, label) }, label)
            }
            assertEquals(5, state.autoSaveIntervalMinutes)
            for (minutes in autoSaveMinutes) {
                val label = runBlocking { getString(Res.string.settings_minute_unit, minutes) }
                assertTrue(label.contains(minutes.toString()) && '%' !in label, label)
                assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, label) }, label)
            }
        } finally {
            scene.close()
        }
    }
}
