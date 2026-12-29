// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger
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
        fun labelNode(id: StringResource, hint: Boolean = false): SemanticsNode {
            val text = runBlocking { getString(id) }
            val label = if (hint) "($text)" else text
            fun visit(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return assertNotNull(
                scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) },
                label,
            )
        }
        fun controlNode(id: StringResource, hint: Boolean = false): SemanticsNode =
            generateSequence(labelNode(id, hint)) { it.parent }.first { SemanticsActions.OnClick in it.config }

        fun control(id: StringResource, hint: Boolean = false) = controlNode(id, hint).config

        fun scrollToMappings() {
            val reset = Res.string.gesture_reset_defaults
            val scroll = generateSequence(labelNode(reset)) { it.parent }.map { it.config }
                .first { SemanticsActions.ScrollBy in it }
            val distance = scroll[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            if (distance > 0f) {
                assertTrue(assertNotNull(scroll[SemanticsActions.ScrollBy].action)(0f, distance))
                render()
            }
            assertTrue(labelNode(reset).boundsInRoot.height > 0f)
        }

        fun click(id: StringResource) {
            assertTrue(control(id)[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        val twoTap = Res.string.gesture_trigger_two_finger_tap
        val twoDouble = Res.string.gesture_trigger_two_finger_double_tap
        val threeTap = Res.string.gesture_trigger_three_finger_tap
        val threeDouble = Res.string.gesture_trigger_three_finger_double_tap
        val fourTap = Res.string.gesture_trigger_four_finger_tap
        val trigger = Res.string.gesture_trigger_single_finger_long_press
        val doubleTap = Res.string.gesture_trigger_single_finger_double_tap
    }

    private fun withSettings(block: SettingsScene.() -> Unit) {
        val fixture = SettingsScene()
        try {
            fixture.render()
            fixture.scrollToMappings()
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

    @Test fun tapConflictsExplainHowToRestoreDoubleTapWithoutLosingItsMapping() = withSettings {
        val ordered = listOf(twoTap, twoDouble, threeTap, threeDouble, fourTap, trigger, doubleTap)
        val positions = ordered.map { labelNode(it).boundsInRoot.top }
        assertTrue(positions.zipWithNext().all { (a, b) -> a < b })
        assertEquals(controlNode(twoDouble).id, controlNode(Res.string.gesture_disabled_due_to_tap).id)
        click(twoDouble)
        labelNode(Res.string.gesture_toast_disable_two_finger_tap)
        click(threeDouble)
        labelNode(Res.string.gesture_toast_disable_three_finger_tap)
        click(twoTap)
        assertTrue(control(Res.string.gesture_action_undo)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_none)
        click(twoDouble)
        click(Res.string.gesture_action_flip_canvas_h)
        click(twoTap)
        click(Res.string.gesture_action_toggle_eraser)
        click(twoDouble)
        labelNode(Res.string.gesture_toast_disable_two_finger_tap)
        assertEquals(
            GestureAction.FLIP_CANVAS_H,
            state.sampling.multiFinger.getActionForTrigger(GestureTrigger.TWO_FINGER_DOUBLE_TAP),
        )
        click(twoTap)
        click(Res.string.gesture_action_none)
        click(twoDouble)
        assertTrue(control(Res.string.gesture_action_flip_canvas_h)[SemanticsProperties.Selected])
        click(Res.string.close)
        assertEquals(custom, state.appearance.gestures)
    }

    @Test fun multiFingerBindingsShareDuplicateHintsWithSingleFingerAndResetTogether() = withSettings {
        click(threeTap)
        assertTrue(control(Res.string.gesture_action_redo)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_none)
        click(threeDouble)
        click(Res.string.gesture_action_reset_rotation)
        click(doubleTap)
        assertFalse(control(threeDouble, hint = true)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_reset_rotation)
        click(fourTap)
        assertTrue(control(Res.string.gesture_action_fullscreen)[SemanticsProperties.Selected])
        assertFalse(control(threeDouble, hint = true)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_new_layer)
        assertEquals(
            GestureAction.NEW_LAYER,
            state.sampling.multiFinger.getActionForTrigger(GestureTrigger.FOUR_FINGER_TAP),
        )
        assertEquals(
            GestureAction.RESET_ROTATION,
            state.sampling.multiFinger.getActionForTrigger(GestureTrigger.THREE_FINGER_DOUBLE_TAP),
        )
        assertEquals(CanvasDoubleTap.ResetRotation, state.sampling.doubleTapAction)
        click(Res.string.gesture_reset_defaults)
        labelNode(Res.string.gesture_reset_defaults_done)
        assertEquals(GestureConfig(), state.sampling.multiFinger)
        assertEquals(CanvasDoubleTap.SelectLayer, state.sampling.doubleTapAction)
        assertEquals(CanvasGestureOptions(), state.appearance.gestures)
    }
}
