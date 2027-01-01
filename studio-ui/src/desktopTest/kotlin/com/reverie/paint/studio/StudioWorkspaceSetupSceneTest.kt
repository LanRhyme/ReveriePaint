// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioWorkspaceSetupSceneTest {
    private data class Result(val home: Boolean, val ui: Float, val font: Float, val style: StudioLayoutStyle)

    private class Setup(width: Int, height: Int, scale: Float = 1f, showGuide: Boolean = true) : AutoCloseable {
        var result: Result? = null
        private var time = 0L
        private val scene = ImageComposeScene(width, height) {
            StudioWorkspaceSetup(uiScale = scale, showStudioGuide = showGuide) { home, ui, font, style, _ ->
                result = Result(home, ui, font, style)
            }
        }

        init { draw() }

        private fun draw() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                time += if (it == 3) 600_000_000L else 16_000_000L
                scene.render(time).close()
            }
        }

        private fun node(id: StringResource, clickable: Boolean = false): SemanticsNode? {
            val label = runBlocking { getString(id) }
            fun find(node: SemanticsNode): SemanticsNode? {
                val props = node.config
                if ((!clickable || SemanticsActions.OnClick in props) &&
                    props.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                ) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val dialogs = scene.semanticsOwners.toList().asReversed()
            return dialogs.firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        }

        fun action(id: StringResource) = assertNotNull(node(id, clickable = true), id.toString())

        fun assertGuide(shown: Boolean) {
            assertEquals(shown, node(Res.string.workspace_setup_studio_guide) != null)
            assertEquals(!shown, node(Res.string.workspace_setup_footer_hint) != null)
        }

        fun click(id: StringResource) {
            assertTrue(action(id).config[SemanticsActions.OnClick].action?.invoke() == true)
            draw()
        }

        private fun sliders(): List<SemanticsNode> = buildList {
            fun visit(node: SemanticsNode) {
                if (SemanticsActions.SetProgress in node.config) add(node)
                node.children.forEach(::visit)
            }
            scene.semanticsOwners.forEach { visit(it.rootSemanticsNode) }
        }.sortedBy { it.boundsInWindow.top }

        fun dragScale(index: Int): Float {
            val bounds = sliders()[index].boundsInWindow
            val end = Offset(bounds.right - 20f, bounds.center.y)
            fun pointer(type: PointerEventType, at: Offset) {
                scene.sendPointerEvent(
                    type, at, type = PointerType.Mouse, timeMillis = time / 1_000_000L,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
                repeat(2) {
                    Snapshot.sendApplyNotifications()
                    time += 16_000_000L
                    scene.render(time).close()
                }
            }
            pointer(PointerEventType.Press, bounds.center)
            pointer(PointerEventType.Move, end)
            val slider = sliders()[index]
            val current = slider.config[SemanticsProperties.ProgressBarRangeInfo].current
            assertTrue(current > 1.05f, "Slider $index did not receive the drag at $end")
            assertEquals(bounds, slider.boundsInWindow)
            val preview = assertNotNull(node(Res.string.workspace_setup_preview_title))
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(preview.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
            val sample = layouts.single().layoutInput.density
            assertEquals(current, if (index == 0) sample.density else sample.fontScale, .001f)
            assertNull(result)
            pointer(PointerEventType.Release, end)
            return current
        }

        override fun close() = scene.close()
    }

    @Test fun performanceAdviceCannotOverrideAnExplicitBackdropChoice() {
        val automatic = SetupBackdrop(true, false)
        automatic.recommendOff()
        assertFalse(automatic.enabled)
        automatic.choose(true)
        automatic.recommendOff()
        assertTrue(automatic.enabled)
        assertTrue(automatic.suggestOff)
    }

    @Test fun freshSetupDefaultsToStudioAndKeepsConfirmationVisibleOnShortWindows() {
        for (width in listOf(420, 940)) {
            Setup(width, 410).use { setup ->
                val button = setup.action(Res.string.workspace_setup_confirm)
                assertTrue(button.boundsInRoot.height > 0f && button.boundsInRoot.bottom <= 410f)
                setup.assertGuide(true)
                setup.click(Res.string.workspace_setup_confirm)
                assertEquals(Result(true, 1f, 1f, StudioLayoutStyle(mode = WorkspaceMode.STUDIO)), setup.result)
            }
        }
    }

    @Test fun onlyStudioWithPendingOnboardingExplainsTheTemporaryBasicWorkspace() {
        for (width in listOf(420, 940)) {
            Setup(width, 810).use { setup ->
                setup.assertGuide(true)
                setup.click(Res.string.theme_layout_docked)
                setup.assertGuide(false)
                setup.click(Res.string.theme_layout_floating)
                setup.assertGuide(false)
                setup.click(Res.string.theme_layout_studio)
                setup.assertGuide(true)
            }
            Setup(width, 810, showGuide = false).use { it.assertGuide(false) }
        }
    }

    @Test fun aHeldSliderChangesThePreviewImmediatelyWithoutMovingTheControls() {
        Setup(1140, 1024).use { setup ->
            val ui = setup.dragScale(0)
            val font = setup.dragScale(1)
            setup.click(Res.string.workspace_setup_confirm)
            val saved = assertNotNull(setup.result)
            assertEquals(ui, saved.ui, .001f)
            assertEquals(font, saved.font, .001f)
        }
    }

    @Test fun layoutHomeAndScaleAreOnlyCommittedTogetherAtConfirmation() {
        Setup(1024, 900, 1.2f).use { setup ->
            setup.click(Res.string.theme_layout_docked)
            setup.click(Res.string.workspace_setup_home_hide)
            setup.click(Res.string.workspace_setup_reset_scale)
            setup.click(Res.string.theme_layout_floating)
            setup.action(Res.string.panel_dock_dialog_title)
            assertNull(setup.result)
            setup.click(Res.string.workspace_setup_confirm)
            val result = assertNotNull(setup.result)
            assertFalse(result.home)
            assertEquals(1f, result.ui)
            assertEquals(WorkspaceMode.FLOATING, result.style.mode)
            assertTrue(result.style.floating.enabled)
        }
    }
}
