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

class StudioLongPressSettingsSceneTest {
    @Test fun pickerSharesTheEyedropperBindingAndDismissDoesNotChangeTheAction() {
        val state = StudioState()
        val custom = CanvasGestureOptions(67, false, 0f)
        state.appearance.gestures = custom
        val scene = ImageComposeScene(460, 620, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) { StudioGestureSettings(state) {} }
        }
        var frame = 0L
        fun render() {
            repeat(10) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 60_000_000L).close()
            }
        }
        fun control(id: StringResource): SemanticsConfiguration {
            val label = runBlocking { getString(id) }
            fun visit(node: SemanticsNode): SemanticsConfiguration? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) {
                    return generateSequence(node) { it.parent }.map { it.config }
                        .firstOrNull { SemanticsActions.OnClick in it }
                }
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return assertNotNull(
                scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) },
                label,
            )
        }
        fun click(id: StringResource) {
            assertTrue(control(id)[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        val trigger = Res.string.gesture_trigger_single_finger_long_press
        try {
            render()
            click(trigger)
            assertTrue(control(Res.string.gesture_action_eyedropper)[SemanticsProperties.Selected])
            click(Res.string.gesture_action_rotate_hold)
            assertEquals(CanvasLongPress.RotateHold, state.sampling.longPressAction)
            assertFalse(state.sampling.longPressEnabled)
            click(trigger)
            assertTrue(control(Res.string.gesture_action_rotate_hold)[SemanticsProperties.Selected])
            click(Res.string.close)
            assertEquals(CanvasLongPress.RotateHold, state.sampling.longPressAction)
            click(trigger)
            click(Res.string.gesture_action_select_layer_at_point)
            assertEquals(CanvasLongPress.SelectLayer, state.sampling.longPressAction)
            assertFalse(state.sampling.longPressEnabled)
            click(trigger)
            click(Res.string.gesture_action_none)
            assertEquals(CanvasLongPress.None, state.sampling.longPressAction)
            assertEquals(custom, state.appearance.gestures)
            state.sampling.longPressEnabled = true
            render()
            click(trigger)
            assertTrue(control(Res.string.gesture_action_eyedropper)[SemanticsProperties.Selected])
            click(Res.string.gesture_action_rotate_hold)
            click(Res.string.gesture_reset_defaults)
            assertEquals(CanvasLongPress.Eyedropper, state.sampling.longPressAction)
            assertEquals(CanvasGestureOptions(), state.appearance.gestures)
        } finally {
            scene.close()
        }
    }
}
