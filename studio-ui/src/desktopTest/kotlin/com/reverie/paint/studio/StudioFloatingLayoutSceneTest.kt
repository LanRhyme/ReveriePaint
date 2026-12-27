// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.HomeSettings
import com.reverie.paint.studio.home.SettingsSubPage
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioFloatingLayoutSceneTest {
    private class Host(width: Int, height: Int, content: @Composable () -> Unit) : AutoCloseable {
        private val scene = ImageComposeScene(width, height, coroutineContext = Dispatchers.Unconfined) { content() }
        private var time = 0L

        init { render() }

        private fun render() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                time += 40
                scene.render(time * 1_000_000).close()
            }
        }

        fun label(id: StringResource) = runBlocking { getString(id) }

        fun control(text: String): SemanticsNode {
            fun visit(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return assertNotNull(scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull {
                visit(it.rootSemanticsNode)
            }, text)
        }

        fun click(id: StringResource) {
            val node = control(label(id))
            val action = generateSequence(node) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action, label(id))(), label(id))
            render()
        }

        fun pointer(type: PointerEventType, point: Offset) {
            scene.sendPointerEvent(
                type, point, timeMillis = time, type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun floatingSettingsHaveTheirOwnDraftAndLeaveTheStudioTreeAlone() {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            applyStyle(style.selectMode(WorkspaceMode.FLOATING))
        }
        val original = state.style
        val workspace = state.workspace
        Host(1360, 800) {
            StudioTheme(state) {
                HomeSettings(state, {}, { fail("Opened layout presets") }, {}, initialPage = SettingsSubPage.LAYOUT)
            }
        }.use { host ->
            host.click(Res.string.panel_dock_dialog_title)
            host.click(Res.string.floating_tab_shortcuts)
            host.click(Res.string.cut)
            host.click(Res.string.common_cancel)
            assertEquals(original, state.style)
            host.click(Res.string.panel_dock_dialog_title)
            host.click(Res.string.floating_tab_shortcuts)
            host.click(Res.string.copy)
            host.click(Res.string.common_confirm)
            assertEquals(listOf("copy"), state.style.floating.topBarActionIds)
            assertEquals(workspace, state.workspace)
        }
    }

    @Test fun draggingToAnOccupiedSlotStacksOnReleaseAndTappingAnEmptySlotMovesTheSelectedPanel() {
        var config by mutableStateOf(FloatingUiConfig())
        var active by mutableStateOf(FloatingPanel.TOPBAR)
        Host(500, 340) {
            FloatingPreview(config, Color.White, active, { active = it }, { config = it }, Modifier.fillMaxSize())
        }.use { host ->
            val from = host.control(host.label(Res.string.panel_dock_toolrail)).boundsInRoot.center
            val to = host.control(host.label(Res.string.panel_dock_topbar)).boundsInRoot.center
            host.pointer(PointerEventType.Press, from)
            host.pointer(PointerEventType.Move, (from + to) / 2f)
            host.pointer(PointerEventType.Move, to)
            assertEquals(FloatingUiConfig(), config)
            host.pointer(PointerEventType.Release, to)
            assertEquals(FloatingPanel.TOOLRAIL, active)
            assertEquals(config.topBarPosition, config.toolRailPosition)
            assertEquals("TOOLRAIL", config.panelOrder.last())
            val center = host.label(Res.string.style_bottom) + " · " + host.label(Res.string.style_middle)
            val destination = host.control(center).boundsInRoot.center
            host.pointer(PointerEventType.Press, destination)
            host.pointer(PointerEventType.Release, destination)
            assertEquals(PanelPosition(PanelEdge.BOTTOM), config.toolRailPosition)
        }
    }
}
