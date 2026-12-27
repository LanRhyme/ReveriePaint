// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.StudioTheme
import kotlin.test.*

class StudioColorComparisonSceneTest {
    @Test fun wheelAndSquareCompareTheGestureStartWithTheLiveChoice() {
        for (tab in listOf(StudioColorTab.Wheel, StudioColorTab.Square)) {
            val state = StudioState().apply {
                appearance.speed = UiAnimationSpeed.OFF
                color = Color.Blue
                colorTab = tab
            }
            val scene = ImageComposeScene(260, 520) {
                StudioTheme(state, painting = true) {
                    StudioColorEditor(state, state.brushColors) { _, page -> page(tab.ordinal, false) }
                }
            }
            var time = 0L
            fun render(): PixelMap {
                repeat(2) {
                    Snapshot.sendApplyNotifications()
                    scene.render(time++ * 16_000_000L).close()
                }
                return scene.render(time++ * 16_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
            }
            fun pointer(type: PointerEventType, x: Int, y: Int): PixelMap {
                scene.sendPointerEvent(
                    type, Offset(x.toFloat(), y.toFloat()), type = PointerType.Mouse, timeMillis = time * 16,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
                return render()
            }
            try {
                render()
                // In a popup the square is 175 dp high and the wheel is 205 dp high.
                val y = if (tab == StudioColorTab.Square) 87 else 102
                val down = pointer(PointerEventType.Press, 130, y)
                assertEquals(Color.Blue, down[121, y - 36])
                assertEquals(state.color, down[139, y - 36])
                val initial = state.color
                val moved = pointer(PointerEventType.Move, 142, y + 9)
                assertNotEquals(initial, state.color)
                assertEquals(Color.Blue, state.previousColor)
                assertEquals(Color.Blue, moved[133, y - 27])
                assertEquals(state.color, moved[151, y - 27])
                val up = pointer(PointerEventType.Release, 142, y + 9)
                assertNotEquals(Color.Blue, up[133, y - 27])
                if (tab == StudioColorTab.Wheel) {
                    val beforeHue = state.color
                    val hue = pointer(PointerEventType.Press, 224, y)
                    assertNotEquals(beforeHue, state.color)
                    assertNotEquals(beforeHue, hue[133, y - 27])
                    pointer(PointerEventType.Release, 224, y)
                }
                state.appearance.colorWheelCompareEnabled = false
                render()
                val old = state.color
                val disabled = pointer(PointerEventType.Press, 96, y + 18)
                assertNotEquals(old, state.color)
                assertNotEquals(old, disabled[87, y - 18])
                pointer(PointerEventType.Release, 96, y + 18)
            } finally {
                scene.close()
            }
        }
    }
}
