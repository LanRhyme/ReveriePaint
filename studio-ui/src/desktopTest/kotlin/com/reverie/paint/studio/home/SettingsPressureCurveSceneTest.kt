// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsPressureCurveSceneTest {
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun theTestPadUsesTheGlobalSwitchAndDistinguishesMouseFromStylusEvents() {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            speedPressureInfluence = 1f
        }
        val scene = ImageComposeScene(950, 620) {
            StudioTheme(state) { HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.STYLUS) }
        }
        var frame = 0L
        fun render() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 16_000_000L).close()
            }
        }
        fun visit(node: SemanticsNode, label: String): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
            return node.children.firstNotNullOfOrNull { visit(it, label) }
        }
        fun find(id: StringResource, vararg args: Any): SemanticsNode {
            val label = runBlocking { getString(id, *args) }.replace("%%", "%")
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode, label) }, label)
        }
        fun click(id: StringResource) {
            val action = generateSequence(find(id)) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action)())
            render()
        }
        fun dab(type: PointerType) {
            val center = find(Res.string.stylus_curve_scratchpad_title).boundsInWindow.center
            for (pressed in listOf(true, false)) {
                val pointer = ComposeScenePointer(PointerId(1), center, pressed, type, pressure = .25f)
                val event = if (pressed) PointerEventType.Press else PointerEventType.Release
                scene.sendPointerEvent(
                    event, listOf(pointer), timeMillis = frame * 16L,
                    buttons = PointerButtons(isPrimaryPressed = pressed),
                    button = PointerButton.Primary,
                )
                render()
            }
        }
        try {
            render()
            click(Res.string.stylus_curve_edit_btn)
            val simulation = runBlocking { getString(Res.string.setting_speed_simulated_pressure_title) }
            assertNull(visit(scene.semanticsOwners.last().rootSemanticsNode, simulation))
            assertTrue(find(Res.string.common_done).boundsInWindow.height > 0f)
            dab(PointerType.Mouse)
            find(Res.string.stylus_curve_input_output, 100, 100)
            click(Res.string.common_done)
            assertFalse(state.speedPressure)

            click(Res.string.setting_speed_simulated_pressure_desc)
            assertTrue(state.speedPressure)
            click(Res.string.stylus_curve_edit_btn)
            dab(PointerType.Mouse)
            find(Res.string.pressure_test_simulated_output, 28, 28)
            click(Res.string.stylus_curve_clear_ink)
            dab(PointerType.Stylus)
            find(Res.string.stylus_curve_input_output, 25, 25)
            click(Res.string.common_done)
            assertTrue(state.speedPressure)
            assertTrue(state.speedPressureFingerOnly)

            click(Res.string.setting_speed_pressure_finger_only_title)
            assertFalse(state.speedPressureFingerOnly)
            click(Res.string.stylus_curve_edit_btn)
            dab(PointerType.Stylus)
            find(Res.string.pressure_test_simulated_output, 7, 7)
            click(Res.string.common_done)
            assertTrue(state.speedPressure)
            assertFalse(state.speedPressureFingerOnly)
        } finally {
            scene.close()
        }
    }

    @Test
    fun hostBackDismissesHelpThenTheEditorBeforeLeavingSettings() {
        val state = StudioState().apply { appearance.speed = UiAnimationSpeed.OFF }
        var exits = 0
        var back: (() -> Unit)? = null
        val scene = ImageComposeScene(950, 620) {
            StudioTheme(state) {
                HomeSettings(
                    state, { exits++ }, {}, {}, registerBack = { back = it }, initialPage = SettingsSubPage.STYLUS,
                )
            }
        }
        var frame = 0L
        fun render() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 16_000_000L).close()
            }
        }
        fun clickTop(id: StringResource) {
            val label = runBlocking { getString(id) }
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val target = assertNotNull(find(scene.semanticsOwners.last().rootSemanticsNode), label)
            val action = generateSequence(target) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action)())
            render()
        }
        fun dismissOne() {
            val count = scene.semanticsOwners.size
            assertNotNull(back)()
            // The closing dialog retains its semantics owner during the exit transition.
            repeat(30) {
                render()
                assertEquals(0, exits)
                if (scene.semanticsOwners.size < count) {
                    assertEquals(count - 1, scene.semanticsOwners.size)
                    return
                }
            }
            kotlin.test.fail("Back did not dismiss the topmost dialog")
        }
        try {
            render()
            clickTop(Res.string.stylus_curve_edit_btn)
            clickTop(Res.string.common_help)
            dismissOne()
            dismissOne()
            clickTop(Res.string.common_help)
            dismissOne()
            assertNotNull(back)()
            assertEquals(1, exits)
        } finally {
            scene.close()
        }
        assertEquals(null, back)
    }

    @Test
    fun selectingSoftPresetInSettingsUpdatesTheCurveForTheNextStroke() {
        val state = StudioState()
        val label = runBlocking { getString(Res.string.stylus_curve_preset_soft) }
        val scene = ImageComposeScene(1440, 960) {
            StudioTheme(state) {
                HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.STYLUS)
            }
        }
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        try {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(it * 16_000_000L).close()
            }
            val button = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) })
            assertTrue(button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            assertEquals(1, state.pressureCurve.preset)
            assertEquals(.65f, state.pressureCurve.points[1].y)
        } finally {
            scene.close()
        }
    }
}
