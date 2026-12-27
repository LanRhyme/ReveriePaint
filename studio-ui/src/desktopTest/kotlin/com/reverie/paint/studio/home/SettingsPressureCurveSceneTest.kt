// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.stylus_curve_preset_soft
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SettingsPressureCurveSceneTest {
    @Test
    fun selectingSoftPresetInSettingsUpdatesTheCurveForTheNextStroke() {
        val state = StudioState()
        val label = runBlocking { getString(Res.string.stylus_curve_preset_soft) }
        val scene = ImageComposeScene(1440, 960) {
            StudioTheme(state) {
                HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.STYLUS)
            }
        }
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        try {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(it * 16_000_000L).close()
            }
            val button = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) })
            assertTrue(button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            assertEquals(1, state.pressureCurve.preset)
            assertEquals(.65f, state.pressureCurve.points[1].y)
        } finally {
            scene.close()
        }
    }
}
