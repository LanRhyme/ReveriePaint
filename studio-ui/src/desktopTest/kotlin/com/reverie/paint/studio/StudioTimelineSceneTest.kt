// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.OnionDecayMode
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioTimelineSceneTest {
    private val window = object : WindowInfo { override val isWindowFocused = true }
    private var time = 0L

    private fun ImageComposeScene.renderChanges() {
        repeat(8) {
            Snapshot.sendApplyNotifications()
            time += 32_000_000
            render(time).close()
        }
    }

    private fun ImageComposeScene.click(id: StringResource) {
        val label = runBlocking { getString(id) }
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
            ) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        val match = assertNotNull(semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
        val target = generateSequence(match) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertFalse(target.boundsInRoot.isEmpty, label)
        assertTrue(target.config[SemanticsActions.OnClick].action?.invoke() == true, label)
        renderChanges()
    }

    @Test fun timelineSwitchesModesAndDispatchesFrameActions() {
        val state = StudioState().apply {
            document = StudioDocument(
                24, 32, List(3) { StudioLayer(it.toLong(), "Layer $it", true, false, 255) },
                1, false, false, false,
            )
        }
        val commands = mutableListOf<Command>()
        val scene = ImageComposeScene(960, 200) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(dark = true)) {
                    StudioTimeline(state, commands::add, {}) { state.flipbook.display = it }
                }
            }
        }
        try {
            scene.renderChanges()
            scene.click(Res.string.frame_current)
            assertEquals(FrameMode.CURRENT, state.flipbook.display.mode)
            scene.click(Res.string.onion)
            assertEquals(FrameMode.ONION, state.flipbook.display.mode)
            scene.click(Res.string.flipbook_base)
            assertTrue(state.flipbook.pin)
            scene.click(Res.string.flipbook_next)
            scene.click(Res.string.onion_settings)
            assertEquals(listOf(Command.NextFrame, Command.OnionSettings), commands)
            scene.click(Res.string.frame_all)
            assertEquals(FrameMode.ALL, state.flipbook.display.mode)
        } finally {
            scene.close()
        }
    }

    @Test fun settingsStageUntilConfirmedAndResetToDefaults() {
        var applied: OnionSettings? = null
        var cancelled = false
        val scene = ImageComposeScene(720, 720, Density(1.5f)) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(dark = false)) {
                    OnionSettingsContent(OnionSettings(previous = 5), { cancelled = true }) { applied = it }
                }
            }
        }
        try {
            scene.renderChanges()
            scene.click(Res.string.onion_constant)
            scene.click(Res.string.cancel)
            assertTrue(cancelled)
            assertNull(applied)
            scene.click(Res.string.onion_reset)
            scene.click(Res.string.onion_smooth)
            scene.click(Res.string.onion_apply)
            assertEquals(OnionSettings(decay = OnionDecayMode.SMOOTH), applied)
        } finally {
            scene.close()
        }
    }
}
