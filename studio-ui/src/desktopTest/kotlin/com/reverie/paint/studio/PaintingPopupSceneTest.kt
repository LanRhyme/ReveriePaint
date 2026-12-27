// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.StudioTheme
import kotlin.test.*

class PaintingPopupSceneTest {
    @Test fun attachedPanelsFollowTheirRailsAndOutsidePressDismisses() {
        for (leftHand in listOf(false, true)) {
            val state = StudioState()
            state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED, leftHand))
            val bounds = mutableMapOf<DockItem, androidx.compose.ui.geometry.Rect>()
            val scene = ImageComposeScene(1000, 800) {
                StudioTheme(state, painting = true) {
                    PaintingRails(state, emptyMap()) { item, _ ->
                        if (item == state.overlay) {
                            val size = if (item == DockItem.BRUSH) Modifier.fillMaxSize()
                                else Modifier.fillMaxWidth().height(200.dp)
                            Box(size.onGloballyPositioned { bounds[item] = it.boundsInRoot() })
                        }
                    }
                }
            }
            var frame = 0L
            fun update() {
                repeat(3) {
                    Snapshot.sendApplyNotifications()
                    scene.render(frame++ * 16_000_000L).close()
                }
            }
            try {
                for ((item, popup) in listOf(
                    DockItem.COLOR to PaintingPopup.Color,
                    DockItem.LAYERS to PaintingPopup.Layers,
                    DockItem.BRUSH to PaintingPopup.Brush,
                )) {
                    state.showPanel(item)
                    update()
                    val rect = assertNotNull(bounds[item])
                    assertEquals(popup.width.value, rect.width)
                    val right = if (item == DockItem.LAYERS) !leftHand else leftHand
                    val gap = if (right) 1000f - rect.right else rect.left
                    when (item) {
                        DockItem.COLOR -> { assertEquals(44f, gap); assertEquals(784f, rect.bottom) }
                        DockItem.LAYERS -> { assertEquals(8f, gap); assertEquals(44f, rect.top) }
                        else -> { assertEquals(48f, gap); assertEquals(600f, rect.height) }
                    }
                    for (event in listOf(PointerEventType.Press, PointerEventType.Release)) {
                        scene.sendPointerEvent(
                            event, Offset(500f, 380f), type = PointerType.Mouse,
                            buttons = PointerButtons(isPrimaryPressed = event == PointerEventType.Press),
                            button = PointerButton.Primary,
                        )
                        update()
                    }
                    assertNull(state.overlay)
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test fun floatingPanelPlacementTracksSharedRailSlotsAndScale() {
        for (edge in PanelEdge.entries) for (alignment in PanelAlignment.entries) {
            val position = PanelPosition(edge, alignment)
            val config = FloatingUiConfig(
                enabled = true, sliderRailPosition = position, topBarPosition = position,
                toolRailPosition = position, scale = 1.25f,
            )
            val expected = paintingPopupPlacement(position, config.popupInwardMarginDp(position).dp)
            for (popup in PaintingPopup.entries) assertEquals(expected, popup.placement(config, leftHand = false))
        }
    }
}
