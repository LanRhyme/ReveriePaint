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
    private class SettingsScene(color: Boolean) {
        val custom = CanvasGestureOptions(67, false, 0f)
        val state = StudioState().apply { appearance.gestures = custom }
        val scene = ImageComposeScene(460, 620, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                if (color) StudioGearColor(state) {} else StudioGestureSettings(state) {}
            }
        }
        private var frame = 0L
        fun render() {
            repeat(10) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 60_000_000L).close()
            }
        }
        fun findLabel(id: StringResource, hint: Boolean = false, description: Boolean = false): SemanticsNode? {
            val text = runBlocking { getString(id) }
            val label = if (hint) "($text)" else text
            fun visit(node: SemanticsNode): SemanticsNode? {
                val matches = if (description) {
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                } else {
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                }
                if (matches) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }

        fun labelNode(id: StringResource, hint: Boolean = false) =
            assertNotNull(findLabel(id, hint), runBlocking { getString(id) })

        fun controlNode(id: StringResource, hint: Boolean = false): SemanticsNode =
            generateSequence(labelNode(id, hint)) { it.parent }.first { SemanticsActions.OnClick in it.config }

        fun control(id: StringResource, hint: Boolean = false) = controlNode(id, hint).config

        private fun reveal(id: StringResource) {
            val label = labelNode(id)
            if (label.boundsInRoot.height >= label.size.height - 1f) return
            val scroll = generateSequence(label) { it.parent }.first { SemanticsActions.ScrollBy in it.config }
            val delta = label.positionInRoot.y + label.size.height / 2f - scroll.boundsInRoot.center.y
            assertTrue(scroll.config[SemanticsActions.ScrollBy].action?.invoke(0f, delta) == true)
            render()
            assertTrue(labelNode(id).boundsInRoot.height > 0f)
        }

        fun toggle(id: StringResource) {
            reveal(id)
            val switch = assertNotNull(findLabel(id, description = true))
            assertTrue(switch.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(id: StringResource) {
            reveal(id)
            assertTrue(control(id)[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        val twoTap = Res.string.gesture_trigger_two_finger_tap
        val twoDouble = Res.string.gesture_trigger_two_finger_double_tap
        val twoHold = Res.string.gesture_trigger_two_finger_long_press
        val threeTap = Res.string.gesture_trigger_three_finger_tap
        val threeDouble = Res.string.gesture_trigger_three_finger_double_tap
        val threeHold = Res.string.gesture_trigger_three_finger_long_press
        val pinch = Res.string.gesture_trigger_quick_pinch
        val swipe = Res.string.gesture_trigger_three_finger_swipe_down
        val fourTap = Res.string.gesture_trigger_four_finger_tap
        val trigger = Res.string.gesture_trigger_single_finger_long_press
        val doubleTap = Res.string.gesture_trigger_single_finger_double_tap
    }

    private fun withSettings(color: Boolean = false, block: SettingsScene.() -> Unit) {
        val fixture = SettingsScene(color)
        try {
            fixture.render()
            fixture.block()
        } finally {
            fixture.scene.close()
        }
    }

    @Test fun colorSettingsKeepTheStylusPreferenceWhenLongPressIsReassigned() = withSettings(color = true) {
        val master = Res.string.settings_eyedropper_long_press_title
        val stylus = Res.string.settings_eyedropper_stylus_in_pen_mode_title
        val sensitivity = Res.string.settings_eyedropper_sensitivity
        val fingerHint = Res.string.settings_eyedropper_long_press_finger_desc
        val penHint = Res.string.settings_eyedropper_long_press_stylus_desc
        assertFalse(state.penOnlyMode)
        assertFalse(state.penModeStylusEyedropperEnabled)
        labelNode(fingerHint)
        assertNull(findLabel(penHint))
        val titleY = labelNode(stylus).positionInRoot.y
        assertTrue(labelNode(sensitivity).positionInRoot.y < titleY)
        assertTrue(titleY < labelNode(Res.string.settings_eyedropper_stylus_in_pen_mode_desc).positionInRoot.y)
        toggle(stylus)
        assertTrue(state.penModeStylusEyedropperEnabled)
        assertFalse(state.penOnlyMode)
        assertEquals(CanvasLongPress.Eyedropper, state.sampling.longPressAction)
        assertEquals(3, state.sampling.sensitivity)

        state.penOnlyMode = true
        render()
        labelNode(penHint)
        assertNull(findLabel(fingerHint))
        labelNode(stylus)
        toggle(master)
        assertNull(findLabel(stylus))
        assertNull(findLabel(sensitivity))
        assertTrue(state.penModeStylusEyedropperEnabled)
        state.sampling.longPressAction = CanvasLongPress.RotateHold
        render()
        assertNull(findLabel(stylus))
        toggle(master)
        assertTrue(state.penModeStylusEyedropperEnabled)
        toggle(stylus)
        assertFalse(state.penModeStylusEyedropperEnabled)
        assertTrue(state.penOnlyMode)
        assertEquals(CanvasLongPress.Eyedropper, state.sampling.longPressAction)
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
        val ordered = listOf(
            twoTap, twoDouble, twoHold, threeTap, threeDouble, threeHold, pinch, swipe, fourTap, trigger, doubleTap,
        )
        val positions = ordered.map { labelNode(it).positionInRoot.y }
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

    @Test fun holdsRequireDisablingTapAndCanShareTheQuickPinchAction() = withSettings {
        click(twoHold)
        labelNode(Res.string.gesture_toast_disable_two_finger_tap)
        click(threeHold)
        labelNode(Res.string.gesture_toast_disable_three_finger_tap)
        click(twoTap)
        click(Res.string.gesture_action_none)
        click(twoHold)
        assertFalse(control(pinch, hint = true)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_fit_canvas)
        click(pinch)
        assertTrue(control(twoHold, hint = true)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_reset_rotation)
        click(threeTap)
        click(Res.string.gesture_action_none)
        click(threeHold)
        click(Res.string.gesture_action_clear_layer)
        val config = state.sampling.multiFinger
        assertEquals(GestureAction.FIT_CANVAS, config.getActionForTrigger(GestureTrigger.TWO_FINGER_LONG_PRESS))
        assertEquals(GestureAction.CLEAR_LAYER, config.getActionForTrigger(GestureTrigger.THREE_FINGER_LONG_PRESS))
        assertEquals(GestureAction.RESET_ROTATION, config.getActionForTrigger(GestureTrigger.QUICK_PINCH))
    }

    @Test fun singleFingerPanIsConfigurableEvenBeforeEnteringStylusMode() = withSettings {
        val pan = Res.string.settings_pen_mode_single_finger_pan_title
        val reset = labelNode(Res.string.gesture_reset_defaults).positionInRoot.y
        val undo = labelNode(Res.string.settings_gesture_continuous_undo_title).positionInRoot.y
        val title = labelNode(pan).positionInRoot.y
        val hint = labelNode(Res.string.settings_pen_mode_single_finger_pan_desc).positionInRoot.y
        assertTrue(reset < title && title < hint && hint < undo)
        assertFalse(state.penOnlyMode)
        toggle(pan)
        assertFalse(state.penModeSingleFingerPanEnabled)
        assertFalse(state.penOnlyMode)
        assertTrue(state.sampling.continuousUndo)
        toggle(pan)
        assertTrue(state.penModeSingleFingerPanEnabled)
    }

    @Test fun brushSlideHasPriorityButDoesNotEraseTheSwipeBindingOrResetWithContinuousUndo() = withSettings {
        val priority = Res.string.gesture_three_finger_slide_priority_hint
        labelNode(priority)
        labelNode(Res.string.canvas_edit_customize)
        click(swipe)
        assertTrue(control(Res.string.gesture_action_quick_menu)[SemanticsProperties.Selected])
        click(Res.string.gesture_action_flip_canvas_v)
        assertNull(findLabel(Res.string.canvas_edit_customize))
        labelNode(priority)
        toggle(Res.string.brush_slide_adjust_title)
        assertFalse(state.sampling.brushSlideAdjustEnabled)
        assertNull(findLabel(priority))
        assertEquals(
            GestureAction.FLIP_CANVAS_V,
            state.sampling.multiFinger.getActionForTrigger(GestureTrigger.THREE_FINGER_SWIPE_DOWN),
        )
        toggle(Res.string.settings_gesture_continuous_undo_title)
        assertFalse(state.sampling.continuousUndo)
        click(Res.string.gesture_reset_defaults)
        assertTrue(state.sampling.continuousUndo)
        assertFalse(state.sampling.brushSlideAdjustEnabled)
        labelNode(Res.string.canvas_edit_customize)
        assertNull(findLabel(priority))
    }
}
