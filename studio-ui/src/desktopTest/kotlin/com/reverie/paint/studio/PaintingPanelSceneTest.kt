// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import kotlin.test.*

class PaintingPanelSceneTest {
    private class Panel(width: Int, height: Int, content: @Composable () -> Unit) : AutoCloseable {
        private val scene = ImageComposeScene(width, height) { content() }
        private var time = 1000L

        init { render() }

        private fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun pointer(type: PointerEventType, point: Offset) {
            scene.sendPointerEvent(
                type, point, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
            render()
        }

        fun click(x: Float, y: Float) {
            val point = Offset(x, y)
            pointer(PointerEventType.Press, point)
            pointer(PointerEventType.Release, point)
        }

        fun control(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::find)
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) })
        }

        override fun close() = scene.close()
    }

    @Test fun wheelAndSquareShareSelectionAndDoubleTapSnapping() {
        for (wheel in listOf(false, true)) {
            val samples = mutableListOf<Pair<Float, Float>>()
            val hues = mutableListOf<Float>()
            var start = 0
            var end = 0
            val select = { s: Float, v: Float -> samples += s to v }
            Panel(240, 240) {
                if (wheel) {
                    PaintingColorWheel(0f, .5f, .5f, hues::add, select, { start++ }, { end++ })
                } else {
                    PaintingColorSquare(0f, .5f, .5f, select, { start++ }, { end++ })
                }
            }.use { panel ->
                panel.click(120f, 120f)
                assertEquals(.5f to .5f, samples.single())
                val corner = if (wheel) 60f else 20f
                panel.click(corner, corner)
                assertTrue(samples.last().first > 0f)
                panel.click(corner, corner)
                assertEquals(0f to 1f, samples.last())
                if (wheel) {
                    panel.click(232f, 120f)
                    assertEquals(180f, hues.single(), .01f)
                }
                assertEquals(start, end)
            }
        }
    }

    @Test fun defaultDockHeightShowsAllThreeHsvSlidersAboveTheTabBar() {
        val state = StudioState()
        Panel(320, 365) { StudioColorPanel(state) }.use { panel ->
            val bounds = listOf("H", "S", "V").map { channel ->
                panel.control {
                    it.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == channel } == true
                }.boundsInRoot
            }
            assertTrue(bounds.all { it.height >= 10f && it.bottom <= 365f - 36f })
            assertTrue(bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top })
        }
    }

    @Test fun draggingTheOpacityChipCommitsOnceOnReleaseWithoutSelectingOrMovingTheLayer() {
        val state = StudioState().apply {
            document = StudioDocument(
                128, 128, listOf(StudioLayer(1, "Layer", true, false, 255)), 0, false, false, false,
            )
        }
        val edits = mutableListOf<LayerEdit>()
        Panel(320, 400) { StudioLayers(state, {}, edits::add) }.use { panel ->
            val chip = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.any { label -> label.endsWith("100%") } == true
            }
            val start = chip.boundsInRoot.center
            val end = start - Offset(80f, 0f)
            panel.pointer(PointerEventType.Press, start)
            panel.pointer(PointerEventType.Move, start - Offset(20f, 0f))
            panel.pointer(PointerEventType.Move, end)
            assertTrue(edits.isEmpty())
            panel.pointer(PointerEventType.Release, end)
            assertEquals(LayerEdit.Opacity(0, 153), edits.single())
        }
    }
}
