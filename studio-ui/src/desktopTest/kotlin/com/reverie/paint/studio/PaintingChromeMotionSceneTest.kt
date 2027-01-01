// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.model.workspace.paintingBars
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaintingChromeMotionSceneTest {
    @Test fun reversingTheSliderRailSkipsTheInitialStaggerAndTurningMotionOffFinishesImmediately() {
        val state = StudioState().apply { appearance.speed = UiAnimationSpeed.NORMAL }
        var revealed by mutableStateOf(false)
        lateinit var bars: PaintingChromeEntrance
        Panel(100, 100) {
            StudioTheme(state, painting = true) { bars = rememberPaintingChromeEntrance(revealed) }
        }.use { panel ->
            fun advance() = panel.hover(Offset.Zero)
            revealed = true
            advance()
            assertEquals(0f, bars.sliderRail.value)
            repeat(4) { advance() }
            val entering = bars.sliderRail.value
            assertTrue(entering > 0f && entering < 1f)
            revealed = false
            repeat(2) { advance() }
            val leaving = bars.sliderRail.value
            assertTrue(leaving > 0f && leaving < entering)
            revealed = true
            // The spring carries its outgoing velocity across the reversal. Within two 48 ms
            // batches it must be heading back in. A second 85 ms stagger would still be idle.
            repeat(2) { advance() }
            assertTrue(bars.sliderRail.value > leaving)
            state.appearance.speed = UiAnimationSpeed.OFF
            advance()
            assertEquals(1f, bars.sliderRail.value)
            revealed = false
            advance()
            assertEquals(0f, bars.sliderRail.value)
        }
    }

    @Test fun waveLeavesTheCanvasClickableUntilRevealAndClosingTheGateRemovesTheRails() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            val config = FloatingUiConfig(enabled = true, topBarPosition = PanelPosition(PanelEdge.BOTTOM))
            val state = StudioState().apply { applyStyle(StudioLayoutStyle(mode, leftHand = true, floating = config)) }
            val bars = paintingBars(mode, config, true, 900f, 740f)
            var revealed by mutableStateOf(false)
            val taps = mutableListOf<DockItem>()
            Panel(900, 740) {
                StudioTheme(state, painting = true) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().clickable { taps += DockItem.CANVAS })
                        CompositionLocalProvider(LocalCanvasChromeRevealed provides revealed) {
                            PaintingRails(state, emptyMap()) { item, _ ->
                                Box(Modifier.fillMaxSize().testTag(item.name).clickable { taps += item })
                            }
                        }
                    }
                }
            }.use { panel ->
                fun tap(item: DockItem) {
                    val rect = bars.getValue(item)
                    panel.click(rect.x + rect.w / 2f, rect.y + rect.h / 2f)
                }
                bars.keys.forEach(::tap)
                assertEquals(List(3) { DockItem.CANVAS }, taps)
                revealed = true
                panel.settleDialog()
                tap(DockItem.TOP)
                assertEquals(DockItem.TOP, taps.last())
                revealed = false
                panel.settleDialog()
                assertNull(panel.findControl { it.getOrNull(SemanticsProperties.TestTag) == DockItem.TOP.name })
                tap(DockItem.TOP)
                assertEquals(DockItem.CANVAS, taps.last())
            }
        }
    }

    @Test fun disabledMotionDoesNotWaitForAWaveOrStagger() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            val state = StudioState().apply {
                applyStyle(StudioLayoutStyle(mode))
                appearance.speed = UiAnimationSpeed.OFF
            }
            val taps = mutableListOf<DockItem>()
            Panel(900, 740) {
                StudioTheme(state, painting = true) {
                    CompositionLocalProvider(LocalCanvasChromeRevealed provides false) {
                        PaintingRails(state, emptyMap()) { item, _ ->
                            Box(Modifier.fillMaxSize().clickable { taps += item })
                        }
                    }
                }
            }.use { panel ->
                val bars = paintingBars(mode, state.style.floating, false, 900f, 740f)
                for (rect in bars.values) panel.click(rect.x + rect.w / 2f, rect.y + rect.h / 2f)
                assertEquals(bars.keys.toList(), taps)
            }
        }
    }

    @Test fun allEdgesSlideInFromTheirOwnSideAndScaleAroundTheCenter() {
        for (edge in PanelEdge.entries) {
            val progress = mutableStateOf(.5f)
            Panel(300, 300) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(Modifier.paintingChromeEntrance(progress, edge).size(100.dp)) {
                        Box(Modifier.fillMaxSize().testTag("rail"))
                    }
                }
            }.use { panel ->
                fun bounds() = panel.control { it.getOrNull(SemanticsProperties.TestTag) == "rail" }.boundsInRoot
                val dx = when (edge) {
                    PanelEdge.LEFT -> -13f
                    PanelEdge.RIGHT -> 13f
                    else -> 0f
                }
                val dy = when (edge) {
                    PanelEdge.TOP -> -13f
                    PanelEdge.BOTTOM -> 13f
                    else -> 0f
                }
                val halfway = bounds()
                assertEquals(150f + dx, halfway.center.x, .1f)
                assertEquals(150f + dy, halfway.center.y, .1f)
                assertEquals(97f, halfway.width, .1f)
                progress.value = 1f
                panel.settleDialog()
                val settled = bounds()
                assertEquals(150f, settled.center.x, .1f)
                assertEquals(150f, settled.center.y, .1f)
                assertEquals(100f, settled.width, .1f)
            }
        }
    }
}
