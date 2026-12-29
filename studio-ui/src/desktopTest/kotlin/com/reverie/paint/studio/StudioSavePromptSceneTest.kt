// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioSavePromptSceneTest {
    private enum class Result { Dismiss, Save, Discard }

    private class Prompt : AutoCloseable {
        val results = mutableListOf<Result>()
        private var time = 1_000L
        private val scene = ImageComposeScene(540, 540, coroutineContext = Dispatchers.Unconfined) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                SavePrompt(
                    "Garden.ora", dismiss = { results += Result.Dismiss },
                    discard = { results += Result.Discard }, save = { results += Result.Save },
                )
            }
        }

        init {
            render()
        }

        fun render(frames: Int = 4) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000L).close()
            }
        }

        fun center(resource: StringResource, vararg args: Any): Offset {
            val label = runBlocking { getString(resource, *args) }
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                    node.config.getOrNull(SemanticsActions.OnLongClick)?.label == label
                ) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val node = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
            return node.boundsInRoot.center
        }

        fun mouse(point: Offset, pressed: Boolean) {
            scene.sendPointerEvent(
                if (pressed) PointerEventType.Press else PointerEventType.Release,
                point, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = pressed), button = PointerButton.Primary,
            )
        }

        fun click(resource: StringResource) {
            val point = center(resource)
            mouse(point, true)
            render()
            mouse(point, false)
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun firstPromptUsesTheActualFilenameAndKeepsSaveAndCancelSeparate() {
        Prompt().use {
            it.center(Res.string.painting_dialog_save_project_msg, "Garden.ora")
            it.click(Res.string.painting_dialog_save_and_exit)
            assertEquals(listOf(Result.Save), it.results)
        }
        Prompt().use {
            it.click(Res.string.common_cancel)
            assertEquals(listOf(Result.Dismiss), it.results)
        }
    }

    @Test fun aShortPressThenContinueEditingDoesNotDiscard() {
        Prompt().use {
            it.click(Res.string.painting_dialog_dont_save)
            assertTrue(it.results.isEmpty())
            it.center(Res.string.painting_dialog_discard_subtitle)
            it.click(Res.string.painting_dialog_hold_to_discard)
            it.render(42)
            assertTrue(it.results.isEmpty())
            it.click(Res.string.painting_dialog_continue_editing)
            assertEquals(listOf(Result.Dismiss), it.results)
        }
    }

    @Test fun discardRequiresAContinuousHoldEvenWithMotionDisabled() {
        Prompt().use {
            it.click(Res.string.painting_dialog_dont_save)
            val point = it.center(Res.string.painting_dialog_hold_to_discard)
            it.mouse(point, true)
            it.render(36) // 576 ms
            assertTrue(it.results.isEmpty())
            it.render(6)
            assertEquals(listOf(Result.Discard), it.results)
            it.mouse(point, false)
            it.render()
            assertEquals(listOf(Result.Discard), it.results)
        }
    }
}
