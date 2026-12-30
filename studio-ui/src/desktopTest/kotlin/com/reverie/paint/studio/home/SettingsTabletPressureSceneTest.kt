// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.PressureCurveMath
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.LocalTabletPressureSource
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.TabletPressureSource
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SettingsTabletPressureSceneTest {
    private val state = StudioState().apply {
        appearance.speed = UiAnimationSpeed.OFF
        pressureCurve.select(1)
    }
    private var sample: Float? = null
    private val reads = mutableListOf<PointerEventType>()
    private var acquired = 0
    private var released = 0
    private val source = object : TabletPressureSource {
        override fun acquire() { acquired++ }
        override fun release() { released++ }
        override fun pressure(event: PointerEvent): Float? {
            reads += event.type
            return sample
        }
    }
    private var frame = 0L
    private lateinit var scene: ImageComposeScene
    private var center = Offset.Zero

    private fun render() {
        repeat(5) {
            Snapshot.sendApplyNotifications()
            scene.render(frame++ * 16_000_000L).close()
        }
    }

    private fun find(id: StringResource, vararg args: Any): SemanticsNode {
        val text = runBlocking { getString(id, *args) }.replace("%%", "%")
        fun visit(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return node
            return node.children.firstNotNullOfOrNull(::visit)
        }
        return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }, text)
    }

    private fun withPad(desktop: Boolean, test: () -> Unit) {
        scene = ImageComposeScene(1280, 900) {
            CompositionLocalProvider(LocalTabletPressureSource provides source) {
                StudioTheme(state) {
                    val curve = state.pressureCurve
                    PressureCurveDetailDialog(
                        curve.points, curve.preset, curve::edit, curve::select, {}, Color.Gray,
                        if (desktop) PressureTestSettings(state.speedPressure, 1f, 0f, state.speedPressureFingerOnly) else null,
                    )
                }
            }
        }
        try {
            render()
            center = find(Res.string.stylus_curve_scratchpad_title).boundsInWindow.center
            test()
            assertEquals(if (desktop) 1 else 0, acquired)
            assertEquals(0, released)
        } finally {
            scene.close()
        }
        assertEquals(acquired, released)
    }

    private fun pointer(
        event: PointerEventType, pressure: Float?, dx: Float = 0f, type: PointerType = PointerType.Mouse,
    ) {
        sample = pressure
        val pressed = event != PointerEventType.Release
        val pointer = ComposeScenePointer(PointerId(1), center + Offset(dx, 0f), pressed, type, pressure = .25f)
        scene.sendPointerEvent(
            event, listOf(pointer), timeMillis = frame * 16L,
            buttons = PointerButtons(isPrimaryPressed = pressed),
            button = if (event == PointerEventType.Move) null else PointerButton.Primary,
        )
        render()
    }

    private fun expectPressure(raw: Float) {
        val label = if (state.speedPressure && !state.speedPressureFingerOnly) Res.string.pressure_test_simulated_output
        else Res.string.stylus_curve_input_output
        val mapped = PressureCurveMath.map(state.pressureCurve.points, raw, { it.x }, { it.y })
        find(label, (raw * 100).toInt(), (mapped * 100).toInt())
    }

    @Test fun tabletSamplesFollowTheCurrentEventAndStayWithinTheirStroke() = withPad(desktop = true) {
        pointer(PointerEventType.Press, .3f)
        expectPressure(.3f)
        pointer(PointerEventType.Move, .55f, 18f)
        expectPressure(.55f)
        pointer(PointerEventType.Move, null, 38f)
        expectPressure(.55f)
        pointer(PointerEventType.Release, null, 38f)
        assertEquals(listOf(PointerEventType.Press, PointerEventType.Move, PointerEventType.Move), reads)
        pointer(PointerEventType.Press, null)
        expectPressure(1f)
        pointer(PointerEventType.Release, null)
    }

    @Test fun changingSimulationReplaysRawTabletPressureWithoutRemappingTheCurveTwice() = withPad(desktop = true) {
        pointer(PointerEventType.Press, .25f)
        pointer(PointerEventType.Release, null)
        expectPressure(.25f)
        state.speedPressure = true
        render()
        expectPressure(.25f)
        state.speedPressureFingerOnly = false
        render()
        expectPressure(.25f * .28f)
        state.speedPressure = false
        render()
        expectPressure(.25f)
        pointer(PointerEventType.Press, .8f, type = PointerType.Stylus)
        expectPressure(.25f)
        pointer(PointerEventType.Release, null, type = PointerType.Stylus)
        assertEquals(listOf(PointerEventType.Press), reads)
    }

    @Test fun windowsInputPadAcceptsRealPressureOnlyAndChangingApiClearsTheOldStroke() {
        val settings = TabletSettings(true)
        scene = ImageComposeScene(410, 440) {
            CompositionLocalProvider(LocalTabletPressureSource provides source) {
                StudioTheme(state) { Column { TabletProtocolSettings(settings) } }
            }
        }
        try {
            render()
            find(Res.string.tablet_protocol)
            find(Res.string.tablet_test_waiting)
            center = find(Res.string.stylus_curve_scratchpad_title).boundsInWindow.center
            pointer(PointerEventType.Press, null)
            pointer(PointerEventType.Release, null)
            find(Res.string.stylus_curve_scratchpad_title)
            pointer(PointerEventType.Press, null)
            pointer(PointerEventType.Move, .25f, 15f)
            pointer(PointerEventType.Release, null, 15f)
            find(Res.string.stylus_curve_input_output, 25, 25)
            settings.signal = TabletSignal.Received
            render()
            find(Res.string.tablet_test_received)
            settings.select(TabletProtocol.WindowsInk)
            render()
            find(Res.string.stylus_curve_scratchpad_title)
            find(Res.string.tablet_test_waiting)
            settings.signal = TabletSignal.Unavailable
            render()
            find(Res.string.tablet_test_unavailable)
            assertEquals(2, acquired)
        } finally {
            scene.close()
        }
        assertEquals(acquired, released)
    }

    @Test fun linuxNeverAcquiresAPressureReaderForTheWindowsOnlyControl() {
        scene = ImageComposeScene(400, 500) {
            CompositionLocalProvider(LocalTabletPressureSource provides source) {
                StudioTheme(state) { TabletProtocolSettings(TabletSettings(false)) }
            }
        }
        try {
            render()
            assertEquals(0, acquired)
        } finally {
            scene.close()
        }
    }

    @Test fun withoutDesktopControlsThePadKeepsUsingNativePointerPressure() = withPad(desktop = false) {
        pointer(PointerEventType.Press, .9f, type = PointerType.Stylus)
        expectPressure(.25f)
        pointer(PointerEventType.Release, null, type = PointerType.Stylus)
        assertTrue(reads.isEmpty())
    }
}
