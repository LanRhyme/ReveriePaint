// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.OklchColor
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*

class StudioOklchSceneTest {
    private class Panel : AutoCloseable {
        val state = StudioState()
        var focused by mutableStateOf(true)
        private val window = object : WindowInfo {
            override val isWindowFocused get() = focused
        }
        private val names = mutableMapOf<StringResource, String>()
        private var time = 0L
        private val scene = ImageComposeScene(264, 352) {
            for (label in listOf(
                Res.string.oklch_slice_description, Res.string.oklch_wheel_description, Res.string.oklch_wheel,
                Res.string.oklch_sliders, Res.string.oklch_lightness, Res.string.oklch_chroma, Res.string.oklch_clipped,
                Res.string.palette_swap,
            )) names[label] = stringResource(label)
            CompositionLocalProvider(LocalWindowInfo provides window) { StudioOklch(state) }
        }

        init { render() }

        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun control(resource: StringResource, slider: Boolean = false): SemanticsNode {
            val label = names.getValue(resource)
            fun find(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                if (!slider || SemanticsActions.SetProgress in config) {
                    if (config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                    if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
                }
                return node.children.firstNotNullOfOrNull(::find)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
        }

        fun pointer(event: PointerEventType, position: Offset) {
            scene.sendPointerEvent(
                event, position = position, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = event != Release),
                button = if (event == Move) null else PointerButton.Primary,
            )
            render()
        }

        fun click(resource: StringResource) {
            val location = control(resource).boundsInRoot.center
            pointer(Press, location)
            pointer(Release, location)
        }

        fun slide(resource: StringResource, fraction: Float) {
            val action = control(resource, slider = true).config[SemanticsActions.SetProgress].action
            assertTrue(action?.invoke(fraction) == true)
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun draggingSliceWritesOneColorChoiceAndFocusLossRollsBack() = Panel().use { panel ->
        val state = panel.state
        val initial = state.color
        state.secondaryColor = Color.Cyan
        val center = panel.control(Res.string.oklch_slice_description).boundsInRoot.center
        panel.pointer(Press, center)
        panel.pointer(Move, center + Offset(20f, 35f))
        assertNotEquals(initial, state.color)
        panel.focused = false
        panel.render()
        panel.pointer(Release, center)
        assertEquals(initial, state.color)
        panel.focused = true
        panel.render()
        panel.pointer(Press, center + Offset(-20f, -20f))
        panel.pointer(Move, center)
        panel.pointer(Release, center)
        assertEquals(initial, state.previousColor)
        assertNotEquals(initial, state.color)
        val selected = state.color
        assertEquals(Color.Cyan, state.secondaryColor)
        panel.click(Res.string.palette_swap)
        assertEquals(Color.Cyan, state.color)
        assertEquals(selected, state.previousColor)
        assertEquals(selected, state.secondaryColor)
        panel.click(Res.string.palette_swap)
        assertEquals(selected, state.color)
    }

    @Test fun changingModesUsesTheSameInkAndShowsGamutClipping() = Panel().use { panel ->
        panel.click(Res.string.oklch_wheel)
        val field = panel.control(Res.string.oklch_wheel_description).boundsInRoot
        val right = Offset(field.right - 8f, field.center.y)
        panel.pointer(Press, right)
        panel.pointer(Release, right)
        panel.slide(Res.string.oklch_lightness, .5f)
        val expected = OklchColor(.5f, OklchColor.MAX_CHROMA, 0f)
        assertEquals(Color(expected.toRgbInt()), panel.state.color)
        panel.click(Res.string.oklch_sliders)
        panel.slide(Res.string.oklch_chroma, 1f)
        panel.control(Res.string.oklch_clipped)
        assertEquals(Color(expected.toRgbInt()), panel.state.color)
    }
}
