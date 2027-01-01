// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlin.test.*
import org.jetbrains.compose.resources.stringResource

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

    @Test fun pinnedPanelAllowsPaintingAndDragCanBeCancelledOrClampedAfterResizing() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            val state = StudioState()
            val panel = if (mode == WorkspaceMode.ATTACHED) DockItem.COLOR else DockItem.LAYERS
            state.applyStyle(StudioLayoutStyle(mode, panelPinning = true))
            state.showPanel(panel)
            var narrow by mutableStateOf(false)
            var focused by mutableStateOf(true)
            val window = object : WindowInfo {
                override val isWindowFocused get() = focused
            }
            var paints = 0
            var pin = ""
            var unpin = ""
            var move = ""
            var close = ""
            val scene = ImageComposeScene(900, 740) {
                StudioTheme(state, painting = true) {
                    pin = stringResource(Res.string.layout_pin_panel)
                    unpin = stringResource(Res.string.layout_unpin_panel)
                    move = stringResource(Res.string.layout_move_panel)
                    close = stringResource(Res.string.layout_close)
                    Box(if (narrow) Modifier.size(220.dp, 174.dp) else Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().clickable { paints++ })
                        CompositionLocalProvider(LocalWindowInfo provides window) {
                            PaintingRails(state, emptyMap()) { item, _ ->
                                if (item == panel) Box(Modifier.fillMaxWidth().height(200.dp))
                            }
                        }
                    }
                }
            }
            var time = 0L
            fun render() {
                repeat(3) {
                    Snapshot.sendApplyNotifications()
                    time += 16_000_000L
                    scene.render(time).close()
                }
            }
            fun control(label: String): SemanticsNode {
                fun visit(node: SemanticsNode): SemanticsNode? {
                    if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) {
                        return node
                    }
                    return node.children.firstNotNullOfOrNull(::visit)
                }
                return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }, label)
            }
            fun send(type: PointerEventType, at: Offset) {
                scene.sendPointerEvent(
                    type, at, type = PointerType.Mouse, timeMillis = time / 1_000_000L,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
                render()
            }
            fun tap(at: Offset) {
                send(PointerEventType.Press, at)
                send(PointerEventType.Release, at)
            }
            try {
                render()
                val rest = control(move).boundsInRoot.center
                assertTrue(state.panelEvasion.panels.isEmpty())
                tap(control(pin).boundsInRoot.center)
                val visible = state.panelEvasion.panels.single()
                assertEquals(rest.y - 14f, visible.bounds.top, 1f)
                assertEquals(assertNotNull(panel.paintingPopup).width.value, visible.bounds.width, 1f)
                assertTrue(state.panelVisible(panel))
                assertNull(state.overlay)
                state.viewport.resize(900, 740, 900, 740, fitToEdges = true)
                state.panelEvasion.begin(rest.x, rest.y, 1f, 1f, 12f, null, state.guides.config)
                tap(control(close).boundsInRoot.center)
                assertTrue(state.panelVisible(panel))
                state.panelEvasion.cancel()
                tap(Offset(470f, 390f))
                assertEquals(1, paints)
                val target = Offset(460f, 320f)
                send(PointerEventType.Press, rest)
                send(PointerEventType.Move, target)
                assertNotEquals(rest, control(move).boundsInRoot.center)
                focused = false
                render()
                send(PointerEventType.Release, target)
                assertEquals(rest, control(move).boundsInRoot.center)
                focused = true
                render()
                send(PointerEventType.Press, rest)
                send(PointerEventType.Move, target)
                assertNotEquals(rest, control(move).boundsInRoot.center)
                assertTrue(state.dismissOverlayPanel())
                send(PointerEventType.Release, target)
                assertEquals(rest, control(move).boundsInRoot.center)
                send(PointerEventType.Press, rest)
                send(PointerEventType.Move, target)
                send(PointerEventType.Release, target)
                assertNotEquals(rest, control(move).boundsInRoot.center)
                assertEquals(control(move).boundsInRoot.center.y - 14f, visible.bounds.top, 1f)
                narrow = true
                render()
                for (action in listOf(unpin, close, move)) {
                    val bounds = control(action).boundsInRoot
                    assertTrue(bounds.width > 0f && bounds.height > 0f)
                    assertTrue(bounds.left >= 0 && bounds.right <= 220 && bounds.top >= 0 && bounds.bottom <= 174)
                }
                tap(control(unpin).boundsInRoot.center)
                assertTrue(state.panelEvasion.panels.isEmpty())
                assertEquals(panel, state.overlay)
                narrow = false
                render()
                assertEquals(rest, control(move).boundsInRoot.center)
                tap(control(pin).boundsInRoot.center)
                tap(control(close).boundsInRoot.center)
                assertFalse(state.panelVisible(panel))
                assertEquals(1, paints)
            } finally {
                scene.close()
            }
        }
    }

    @Test fun onlyVisibleOverlaySurfacesFadeAndRestoreAtTheBrushEnvelope() {
        val state = StudioState()
        state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED))
        state.viewport.resize(750, 690, 750, 690, fitToEdges = true)
        val tracker = state.panelEvasion
        tracker.origin = Offset(75f, 25f)
        val scene = ImageComposeScene(900, 740) {
            StudioTheme(state, painting = true) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    PaintingRails(state, emptyMap()) { item, _ ->
                        if (item == DockItem.MIXING) Box(Modifier.fillMaxSize().background(Color.Red))
                    }
                }
            }
        }
        var time = 0L
        fun sample(): Color {
            repeat(10) {
                Snapshot.sendApplyNotifications()
                scene.render(time++ * 16_000_000L).close()
            }
            return scene.render(time++ * 16_000_000L).use { it.toComposeImageBitmap().toPixelMap()[680, 370] }
        }
        // Panel starts at x=520 in root. Local x=445, radius=10, enter at 403 and leave below 395.
        fun begin(x: Float) = tracker.begin(x, 345f, 1f, 1f, 20f, null, state.guides.config)
        fun move(x: Float) = tracker.move(x, 345f, 1f, x, 345f)
        try {
            state.showPanel(DockItem.TIMELINE)
            sample()
            assertTrue(tracker.panels.isEmpty())
            state.showPanel(DockItem.MIXING)
            assertEquals(Color.Red, sample())
            val active = tracker.panels.single()
            assertEquals(Rect(520f, 110f, 844f, 630f), active.bounds)
            begin(402f)
            assertEquals(PanelFade.Reset, active.fade)
            move(403f)
            assertEquals(PanelFade.Near, active.fade)
            assertEquals(.5f, sample().green, .02f)
            move(395f)
            move(394f)
            assertEquals(PanelFade.Near, active.fade)
            move(393f)
            assertEquals(PanelFade.Away, active.fade)
            assertEquals(Color.Red, sample())
            move(410f)
            tracker.up()
            assertEquals(PanelFade.Near, active.fade)
            begin(398f)
            assertEquals(PanelFade.Near, active.fade)
            tracker.cancel()
            assertEquals(PanelFade.Reset, active.fade)
            begin(410f)
            state.appearance.autoHidePanelsOnStroke = false
            assertEquals(Color.Red, sample())
            assertTrue(tracker.panels.isEmpty())
        } finally {
            scene.close()
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun studioGuideAndTemporaryRailPalettesEvadeStrokesWithoutChangingDockedPanels() {
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                fail("A click on a floating panel reached the canvas")
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() = Unit
            override fun cancel() = Unit
        }
        for (mode in WorkspaceMode.entries) {
            val state = StudioState().apply {
                applyStyle(StudioLayoutStyle(mode, panelPinning = false))
                appearance.speed = UiAnimationSpeed.OFF
                document = StudioDocument(
                    960, 640, listOf(StudioLayer(1L, "Ink", true, false, 255)),
                    active = 0, canUndo = false, canRedo = false, modified = false,
                )
                quickColorAutoHideOnStroke = false
                if (studio) workspace = workspace.focus(DockItem.QUICK_COLOR)
            }
            val tracker = state.panelEvasion
            fun q(event: KeyEventType) = studioKey(state, KeyEvent(Key.Q, event), false, { fail() }, { fail() })
            PaintingPanelSceneTest.Panel(1240, 750) {
                StudioTheme(state, painting = true) {
                    Box(Modifier.fillMaxSize()) {
                        StudioWorkspace(state, "Ink", ColorPainter(Color.Black), input, {}, {}, {})
                        StudioGuideOverlay(state)
                    }
                }
            }.use { panel ->
                assertTrue(tracker.panels.isEmpty(), mode.name)
                if (state.studio) {
                    assertTrue(state.workspace.visible(DockItem.QUICK_COLOR))
                    state.guidePanelOpen = true
                } else {
                    assertTrue(q(KeyEventType.KeyDown))
                    assertNotNull(state.windows.temporaryColor)
                }
                panel.settleDialog()
                val surface = tracker.panels.single()
                assertFalse(surface.bounds.isEmpty)
                val point = FloatArray(2)
                val near = Offset(surface.bounds.left - 16f, surface.bounds.center.y) - tracker.origin
                state.viewport.screenToDoc(near.x, near.y, point)
                tracker.begin(point[0], point[1], 1f, 1f, 12f, null, state.guides.config)
                assertEquals(PanelFade.Near, surface.fade, mode.name)
                tracker.up()
                assertEquals(PanelFade.Near, surface.fade, mode.name)
                tracker.cancel()
                assertEquals(PanelFade.Reset, surface.fade)
                state.appearance.autoHidePanelsOnStroke = false
                panel.settleDialog()
                assertTrue(tracker.panels.isEmpty())
                state.appearance.autoHidePanelsOnStroke = true
                panel.settleDialog()
                assertEquals(surface.bounds, tracker.panels.single().bounds)
                if (state.studio) {
                    state.guidePanelOpen = false
                    assertTrue(state.workspace.visible(DockItem.QUICK_COLOR))
                } else {
                    panel.click(Res.string.common_close)
                    assertNull(state.windows.temporaryColor)
                    assertTrue(q(KeyEventType.KeyDown))
                    assertNull(state.windows.temporaryColor)
                    assertTrue(q(KeyEventType.KeyUp))
                }
                panel.settleDialog()
                assertTrue(tracker.panels.isEmpty())
            }
            assertNull(tracker.scope)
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
