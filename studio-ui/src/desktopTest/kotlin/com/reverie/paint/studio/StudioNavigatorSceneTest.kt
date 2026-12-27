// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Scroll
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import com.reverie.paint.model.CanvasFit
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*

class StudioNavigatorSceneTest {
    private fun tile(left: Int, color: Color): DisplayTile {
        val bitmap = ImageBitmap(301, 400)
        Canvas(bitmap).drawRect(0f, 0f, 301f, 400f, Paint().apply { this.color = color })
        return DisplayTile(
            bitmap, IntOffset((left - 1).coerceAtLeast(0), 0),
            Rect(left.toFloat(), 0f, left + 300f, 400f),
        )
    }

    private val tiles = listOf(tile(0, Color.Red), tile(300, Color.Blue))

    private inner class Panel(width: Int = 300, height: Int = 232, density: Float = 1f) : AutoCloseable {
        val state = StudioState().apply {
            document = document.copy(width = 600, height = 400)
            viewport.resize(300, 180, 600, 400)
            viewport.reset(actual = true)
        }
        val view = state.viewport
        var focused by mutableStateOf(true)
        private val window = object : WindowInfo {
            override val isWindowFocused get() = focused
        }
        private var time = 0L
        private var label = ""
        private val scene = ImageComposeScene(width, height, Density(density)) {
            label = stringResource(Res.string.navigator_area)
            CompositionLocalProvider(LocalWindowInfo provides window) {
                StudioNavigator(state, { drawDisplayTiles(tiles, it) })
            }
        }

        init { render() }

        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun area(): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) })
        }

        fun point(x: Float, y: Float): Offset {
            val bounds = area().boundsInRoot
            val fit = CanvasFit.scale(bounds.width.toInt(), bounds.height.toInt(), 600, 400, false)!!
            return bounds.center + Offset(x - 300f, y - 200f) * fit
        }

        fun pointer(event: PointerEventType, point: Offset, scroll: Float = 0f) {
            scene.sendPointerEvent(
                event, position = point, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = event == Press || event == Move),
                button = if (event == Press || event == Release) PointerButton.Primary else null,
                scrollDelta = Offset(0f, scroll),
            )
            render()
        }

        fun click(point: Offset) {
            pointer(Press, point)
            pointer(Release, point)
        }

        fun center(x: Float, y: Float) {
            val result = FloatArray(2)
            view.screenToDoc(150f, 90f, result)
            assertEquals(x, result[0], .002f)
            assertEquals(y, result[1], .002f)
        }

        fun pixels(): PixelMap {
            time += 16
            return scene.render(time * 1_000_000).use { it.toComposeImageBitmap().toPixelMap() }
        }

        override fun close() = scene.close()
    }

    @Test fun tilesStayUprightAndOnlyTheRegionOutsideTheMainViewIsDimmed() = Panel().use { panel ->
        val left = panel.point(200f, 200f)
        val right = panel.point(400f, 200f)
        val outside = panel.point(30f, 200f)
        val image = panel.pixels()
        assertEquals(Color.Red, image[left.x.toInt(), left.y.toInt()])
        assertEquals(Color.Blue, image[right.x.toInt(), right.y.toInt()])
        assertTrue(image[outside.x.toInt(), outside.y.toInt()].red < .85f)
        panel.view.mirror()
        panel.view.pan(200f, 0f)
        panel.render()
        val panned = panel.pixels()
        assertTrue(panned[left.x.toInt(), left.y.toInt()].red < .85f)
        assertEquals(Color.Blue, panned[right.x.toInt(), right.y.toInt()])
    }

    @Test fun anUnchangedFitStillReprojectsWhenOnlyTheCanvasWidthChanges() = Panel().use { panel ->
        val sample = panel.point(100f, 200f)
        val scale = panel.view.scale
        assertTrue(panel.pixels()[sample.x.toInt(), sample.y.toInt()].red < .85f)
        panel.view.resize(500, 180, 600, 400)
        panel.render()
        assertEquals(scale, panel.view.scale)
        assertEquals(Color.Red, panel.pixels()[sample.x.toInt(), sample.y.toInt()])
    }

    @Test fun clickAndDragPreserveTheGrabOffsetAfterRotationAndMirroring() = Panel(450, 348, 1.5f).use { panel ->
        panel.view.mirror()
        panel.view.rotate(true)
        panel.view.pan(3000f, -900f)
        panel.render()
        panel.click(panel.point(420f, 105f))
        panel.center(420f, 105f)
        panel.pointer(Press, panel.point(400f, 115f))
        panel.center(420f, 105f)
        panel.pointer(Move, panel.point(350f, 135f))
        panel.center(370f, 125f)
        panel.pointer(Release, panel.point(320f, 155f))
        panel.center(340f, 145f)
        panel.click(panel.point(320f, 155f))
        panel.center(320f, 155f)
    }

    @Test fun navigatorUsesTheSameFractionalZoomPreferenceAsTheCanvas() = Panel().use { panel ->
        panel.state.appearance.gestures = CanvasGestureOptions(wheelPercent = 50)
        val pivot = panel.point(320f, 210f)
        panel.pointer(Scroll, pivot, -.5f)
        assertTrue(panel.view.scale in 1.04f..1.05f)
        repeat(3) { panel.pointer(Scroll, pivot, -.5f) }
        assertEquals(1.2f, panel.view.scale, .001f)
    }

    @Test fun scrollAnchorsTheHoveredPixelAndCanFindAnOffscreenTarget() = Panel().use { panel ->
        panel.pointer(Scroll, panel.point(320f, 210f), -1f)
        assertEquals(1.2f, panel.view.scale, .001f)
        val pixel = FloatArray(2)
        panel.view.screenToDoc(170f, 100f, pixel)
        assertEquals(320f, pixel[0], .001f)
        assertEquals(210f, pixel[1], .001f)
        panel.pointer(Scroll, panel.point(560f, 302f), 1f)
        assertEquals(1f, panel.view.scale, .001f)
        panel.center(560f, 302f)
    }

    @Test fun focusLossRollsBackAndDisabledOrBlankAreasDoNotMoveTheCanvas() = Panel(55, 39).use { panel ->
        val initial = panel.view.view
        panel.click(panel.area().boundsInRoot.topLeft + Offset(1f, 1f))
        assertEquals(initial, panel.view.view)
        panel.pointer(Press, panel.point(300f, 200f))
        panel.pointer(Move, panel.point(520f, 300f))
        assertNotEquals(initial, panel.view.view)
        panel.focused = false
        panel.render()
        panel.pointer(Release, panel.point(520f, 300f))
        panel.center(300f, 200f)
        panel.focused = true
        panel.state.busy = true
        panel.render()
        assertTrue(SemanticsProperties.Disabled in panel.area().config)
        panel.click(panel.point(500f, 300f))
        panel.center(300f, 200f)
        panel.state.busy = false
        panel.state.document = panel.state.document.copy(width = 0, height = 0)
        panel.render()
        assertTrue(SemanticsProperties.Disabled in panel.area().config)
    }
}
