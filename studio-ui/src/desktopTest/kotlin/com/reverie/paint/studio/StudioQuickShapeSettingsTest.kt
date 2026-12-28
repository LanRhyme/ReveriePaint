// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioQuickShapeSettingsTest {
    @Test fun tabsKeepDraftUntilConfirmationAndAllowCancelOnSmallWindows() {
        val state = StudioState()
        var closed = 0
        val scene = ImageComposeScene(800, 540, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                StudioGuidesDialog(state) { closed++ }
            }
        }
        var frame = 0L
        fun render() {
            repeat(10) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 60_000_000L).close()
            }
        }
        fun click(id: StringResource) {
            val label = runBlocking { getString(id) }
            fun visit(node: SemanticsNode): (() -> Boolean)? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                ) {
                    generateSequence(node) { it.parent }
                        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                        ?.let { return it }
                }
                return node.children.firstNotNullOfOrNull(::visit)
            }
            val action = scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
            assertTrue(assertNotNull(action, label)(), label)
            render()
        }
        try {
            render()
            click(Res.string.quick_shape_setting)
            click(Res.string.quick_shape_arc_setting)
            click(Res.string.guides_title)
            click(Res.string.quick_shape_setting)
            assertEquals(QuickShapeOptions(), state.quickShapeOptions)
            click(Res.string.confirm)
            assertEquals(1, closed)
            assertEquals(QuickShapeOptions(arcs = true), state.quickShapeOptions)
            click(Res.string.guides_reset)
            click(Res.string.cancel)
            assertEquals(2, closed)
            assertTrue(state.quickShapeOptions.arcs)
        } finally {
            scene.close()
        }
    }
}
