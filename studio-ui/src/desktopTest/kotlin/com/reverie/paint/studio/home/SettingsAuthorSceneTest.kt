// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.studio.StudioState
import kotlin.test.*

class SettingsAuthorSceneTest {
    @Test
    fun editingTheAuthorPageUpdatesTheActiveProfileInNarrowAndWideWindows() {
        for (width in listOf(480, 1440)) {
            val state = StudioState()
            val scene = ImageComposeScene(width, 960) {
                StudioTheme(state) {
                    HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.AUTHOR)
                }
            }
            fun inputs(node: SemanticsNode): List<SemanticsNode> = buildList {
                if (node.config.getOrNull(SemanticsActions.SetText) != null) add(node)
                for (child in node.children) addAll(inputs(child))
            }
            try {
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render(it * 16_000_000L).close()
                }
                val fields = scene.semanticsOwners.flatMap { inputs(it.rootSemanticsNode) }
                // The wide directory also contains a search box.
                val first = fields.takeLast(6).first()
                val setText = first.config.getOrNull(SemanticsActions.SetText)?.action
                assertTrue(setText?.invoke(AnnotatedString("A")) == true)
                assertEquals("A", state.authorProfiles.active.profile.name)
            } finally {
                scene.close()
            }
        }
    }
}
