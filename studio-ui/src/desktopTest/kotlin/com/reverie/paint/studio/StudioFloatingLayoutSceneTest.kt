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
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.HomeSettings
import com.reverie.paint.studio.home.SettingsSubPage
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import java.util.Locale
import kotlin.test.*

class StudioFloatingLayoutSceneTest {
    private class Host(width: Int, height: Int, content: @Composable () -> Unit) : AutoCloseable {
        private val scene = ImageComposeScene(width, height, coroutineContext = Dispatchers.Unconfined) { content() }
        private var time = 0L

        init { render() }

        fun render() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                time += 40
                scene.render(time * 1_000_000).close()
            }
        }

        fun label(id: StringResource) = runBlocking { getString(id) }

        private fun find(matches: (SemanticsNode) -> Boolean): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node)) node else node.children.firstNotNullOfOrNull(::visit)
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }

        private fun findLabel(text: String) = find { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
        }

        fun hasLabel(id: StringResource) = findLabel(label(id)) != null
        fun control(text: String): SemanticsNode = assertNotNull(findLabel(text), text)

        fun action(id: StringResource): () -> Boolean {
            val node = control(label(id))
            val action = generateSequence(node) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            return assertNotNull(action, label(id))
        }

        fun click(id: StringResource) {
            assertTrue(action(id)(), label(id))
            render()
        }

        fun search(id: StringResource) {
            val input = assertNotNull(find { SemanticsActions.SetText in it.config })
            assertTrue(input.config[SemanticsActions.SetText].action!!(AnnotatedString(label(id))))
            render()
            click(id)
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

    @Test fun floatingNeedsConfirmationOnlyWhenTheWindowShortSideIsBelow600Dp() {
        val windows = listOf(
            Triple(950, 540, true), Triple(480, 900, true),
            Triple(950, 600, false), Triple(600, 900, false),
        )
        for ((width, height, needsConfirmation) in windows) {
            val state = StudioState().apply { appearance.speed = UiAnimationSpeed.OFF }
            val original = state.style
            Host(width, height) {
                StudioTheme(state) {
                    HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.LAYOUT)
                }
            }.use { host ->
                val warning = Res.string.theme_floating_small_screen_title
                host.click(Res.string.theme_layout_floating)
                if (needsConfirmation) {
                    assertTrue(host.hasLabel(warning))
                    assertEquals(original, state.style)
                    host.click(Res.string.cancel)
                    assertFalse(host.hasLabel(warning))
                    assertEquals(original, state.style)
                    host.click(Res.string.theme_layout_floating)
                    host.click(Res.string.common_confirm_enable)
                }
                assertFalse(host.hasLabel(warning))
                assertEquals(original.selectMode(WorkspaceMode.FLOATING), state.style, "$width × $height")
            }
        }
    }

    @Test fun floatingSearchGuidesWithoutSwitchingLayoutsInAllFiveLanguages() {
        val original = Locale.getDefault()
        val display = Locale.getDefault(Locale.Category.DISPLAY)
        val format = Locale.getDefault(Locale.Category.FORMAT)
        try {
            val targets = listOf(
                Res.string.panel_dock_dialog_title, Res.string.panel_dock_scale_title, Res.string.panel_dock_reset,
            )
            for ((index, code) in listOf("en", "zh-CN", "ja", "zh-TW", "cat").withIndex()) {
                Locale.setDefault(Locale.forLanguageTag(code))
                val narrow = index % 2 == 1
                val state = StudioState().apply {
                    appLanguage = code
                    appearance.speed = UiAnimationSpeed.OFF
                    if (narrow) applyStyle(style.selectMode(WorkspaceMode.ATTACHED))
                    applyStyle(style.copy(floating = style.floating.copy(marginDp = 30, scale = 1.2f)))
                }
                val before = state.style
                val tree = state.workspace
                var back: (() -> Unit)? = null
                Host(if (narrow) 480 else 1360, 740) {
                    StudioTheme(state) {
                        HomeSettings(
                            state, { fail("Exited settings") }, { fail("Opened layout presets") }, {},
                            registerBack = { back = it },
                        )
                    }
                }.use { host ->
                    host.search(targets[index % targets.size])
                    val guidance = host.control(host.label(Res.string.settings_enable_floating_hint)).boundsInRoot
                    assertTrue(guidance.height > 0f && guidance.bottom <= 740f, "$code: $guidance")
                    assertEquals(before, state.style)
                    host.click(Res.string.theme_layout_floating)
                    if (narrow) {
                        assertEquals(before, state.style)
                        host.click(Res.string.common_confirm_enable)
                    }
                    val enabled = before.selectMode(WorkspaceMode.FLOATING)
                    assertEquals(enabled, state.style)
                    host.click(Res.string.panel_dock_dialog_title)
                    host.click(Res.string.panel_dock_reset)
                    assertNotNull(back).invoke()
                    host.render()
                    assertEquals(enabled, state.style)
                    host.click(Res.string.panel_dock_dialog_title)
                    host.click(Res.string.panel_dock_reset)
                    host.click(Res.string.common_confirm)
                    assertEquals(enabled.resetFloating(), state.style)
                    assertEquals(tree, state.workspace)
                }
            }
        } finally {
            Locale.setDefault(original)
            Locale.setDefault(Locale.Category.DISPLAY, display)
            Locale.setDefault(Locale.Category.FORMAT, format)
        }
    }

    @Test fun anOutgoingResetCannotOverwriteAnotherModeAndAnActiveSearchFindsTheEditor() {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            workspace = workspace.hide(DockItem.BRUSH)
            applyStyle(style.selectMode(WorkspaceMode.FLOATING))
            applyStyle(style.copy(floating = style.floating.copy(topBarActionIds = listOf("copy"))))
        }
        val tree = state.workspace
        val original = state.style
        Host(1360, 740) {
            StudioTheme(state) {
                HomeSettings(state, {}, { fail("Opened layout presets") }, {})
            }
        }.use { host ->
            host.search(Res.string.panel_dock_dialog_title)
            val entry = host.control(host.label(Res.string.panel_dock_dialog_title)).boundsInRoot
            assertTrue(entry.height > 0f && entry.bottom <= 740f, entry.toString())
            val staleReset = host.action(Res.string.panel_dock_reset)
            host.click(Res.string.theme_layout_studio)
            staleReset()
            assertEquals(tree, state.workspace)
            assertEquals(original.selectMode(WorkspaceMode.STUDIO), state.style)
            host.click(Res.string.theme_layout_floating)
            host.click(Res.string.panel_dock_reset)
            assertEquals(original.resetFloating(), state.style)
            assertEquals(tree, state.workspace)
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
