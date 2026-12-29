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
    private class SettingsScene {
        val custom = CanvasGestureOptions(67, false, 0f)
        val state = StudioState().apply { appearance.gestures = custom }
        val scene = ImageComposeScene(460, 620, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) { StudioGestureSettings(state) {} }
        }
        private var frame = 0L
        fun render() {
            repeat(10) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 60_000_000L).close()
            }
        }
        fun control(id: StringResource, hint: Boolean = false): SemanticsConfiguration {
            val text = runBlocking { getString(id) }
            val label = if (hint) "($text)" else text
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
        val doubleTap = Res.string.gesture_trigger_single_finger_double_tap
    }

    private fun withSettings(block: SettingsScene.() -> Unit) {
        val fixture = SettingsScene()
        try {
            fixture.render()
            fixture.block()
        } finally {
            fixture.scene.close()
        }
    }

    @Test fun pickerSharesTheEyedropperBindingAndDismissDoesNotChangeTheAction() = withSettings {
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
        click(Res.string.gesture_action_quick_menu)
        assertEquals(CanvasLongPress.QuickMenu, state.sampling.longPressAction)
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
    }

    @Test fun doubleTapShowsTheOtherBindingAndSupportsAllActionsIncludingDisableAndReset() = withSettings {
        val sampling = state.sampling
        assertEquals(CanvasDoubleTap.SelectLayer, sampling.doubleTapAction)
        click(doubleTap)
        assertTrue(control(Res.string.gesture_action_select_layer_at_point)[SemanticsProperties.Selected])
        assertFalse(control(trigger, hint = true)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_eyedropper)
        assertEquals(CanvasDoubleTap.Eyedropper, sampling.doubleTapAction)
        assertTrue(sampling.longPressEnabled)
        click(doubleTap)
        assertTrue(control(Res.string.gesture_action_eyedropper)[SemanticsProperties.Selected])
        assertTrue(control(trigger, hint = true)[SemanticsProperties.Selected])
        click(Res.string.close)
        assertEquals(CanvasDoubleTap.Eyedropper, sampling.doubleTapAction)
        click(doubleTap)
        click(Res.string.gesture_action_fit_canvas)
        assertEquals(CanvasDoubleTap.FitCanvas, sampling.doubleTapAction)
        click(doubleTap)
        click(Res.string.gesture_action_reset_rotation)
        assertEquals(CanvasDoubleTap.ResetRotation, sampling.doubleTapAction)
        click(doubleTap)
        click(Res.string.gesture_action_none)
        assertEquals(CanvasDoubleTap.None, sampling.doubleTapAction)
        click(doubleTap)
        click(Res.string.gesture_action_select_layer_at_point)
        click(trigger)
        assertFalse(control(doubleTap, hint = true)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_select_layer_at_point)
        assertEquals(CanvasLongPress.SelectLayer, sampling.longPressAction)
        assertEquals(CanvasDoubleTap.SelectLayer, sampling.doubleTapAction)
        click(doubleTap)
        click(Res.string.gesture_action_none)
        click(Res.string.gesture_reset_defaults)
        assertEquals(CanvasDoubleTap.SelectLayer, sampling.doubleTapAction)
        assertEquals(CanvasLongPress.Eyedropper, sampling.longPressAction)
    }
}
