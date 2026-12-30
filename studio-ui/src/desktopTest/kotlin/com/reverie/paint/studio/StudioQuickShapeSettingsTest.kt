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
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.workspace.WorkspaceMode
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioQuickShapeSettingsTest {
    @Test fun anchoredPanelMirrorsAndUsesTheFloatingToolRail() {
        val style = StudioLayoutStyle()
        assertEquals(Alignment.TopEnd, guidePanelPlacement(style).first)
        assertEquals(Alignment.TopStart, guidePanelPlacement(style.copy(leftHand = true)).first)
        val floating = style.selectMode(WorkspaceMode.FLOATING)
        val host = floating.floating.toolRailPosition
        val expected = paintingPopupPlacement(host, floating.floating.popupInwardMarginDp(host).dp, 24.dp)
        assertEquals(expected, guidePanelPlacement(floating))
    }

    @Test fun changingCanvasSizePreservesRelativePerspectiveOrigins() {
        val guides = StudioGuides()
        val points = listOf(Point2D(10f, 40f), Point2D(90f, 40f))
        val config = guides.config.copy(mode = GuideMode.PERSPECTIVE, perspectiveVanishingPoints = points)
        val changed = guides.changed(config, 100, 200)
        assertEquals(points, changed.resolve(100, 200).perspectiveVanishingPoints)
        assertEquals(points.map { it * 2f }, changed.resolve(200, 400).perspectiveVanishingPoints)
    }

    @Test fun guidePanelAppliesEachChangeAndDismissesWithoutRollbackOnSmallWindows() {
        val state = StudioState()
        state.guidePanelOpen = true
        val scene = ImageComposeScene(800, 540, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                StudioGuideOverlay(state)
            }
        }
        var frame = 0L
        fun render() {
            repeat(10) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 60_000_000L).close()
            }
        }
        fun clickLabel(label: String) {
            fun visit(node: SemanticsNode): (() -> Boolean)? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                ) {
                    generateSequence(node) { it.parent }
                        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                        ?.let { return it }
                }
                return node.children.firstNotNullOfOrNull(::visit)
            }
            val action = scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
            assertTrue(assertNotNull(action, label)(), label)
            render()
        }
        fun click(id: StringResource) = clickLabel(runBlocking { getString(id) })
        try {
            render()
            click(Res.string.guide_tab_quickshape)
            click(Res.string.quick_shape_arc_setting)
            assertEquals(QuickShapeOptions(arcs = true), state.quickShapeOptions)
            click(Res.string.guide_tab_spatial)
            state.guides = StudioGuides(state.guides.config.copy(mode = GuideMode.GRID_2D))
            render()
            click(Res.string.guide_pill_assisted_off)
            click(Res.string.guide_pill_lines_visible)
            assertTrue(state.guides.config.assistedDrawing)
            assertFalse(state.guides.linesVisible)
            click(Res.string.guide_tab_quickshape)
            state.openGuideMode(GuideMode.SYMMETRY)
            render()
            assertTrue(state.guides.linesVisible)
            assertEquals(GuideMode.SYMMETRY, state.guides.config.mode)
            click(Res.string.guide_pill_lines_visible)
            click(Res.string.common_close)
            assertFalse(state.guidePanelOpen)
            assertTrue(state.quickShapeOptions.arcs)
            assertTrue(state.guides.config.assistedDrawing)
            assertFalse(state.guides.linesVisible)
        } finally {
            scene.close()
        }
    }
}
