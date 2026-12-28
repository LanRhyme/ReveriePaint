// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.model.workspace.WorkspaceMode
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioFlowSliderTest {
    @Test fun flowModeRetainsTheActiveToolsOwnStrengthOrOpacity() {
        val state = StudioState()
        state.quickSliderMode = 1
        for (tool in listOf(
            StudioTool.Fill, StudioTool.EncloseFill, StudioTool.LinearGradient, StudioTool.RadialGradient,
            StudioTool.Liquify, StudioTool.Line, StudioTool.Rectangle,
        )) {
            state.tool = tool
            assertFalse(state.flowSecondary, tool.name)
        }
        state.tool = StudioTool.Eraser
        assertTrue(state.flowSecondary)
        state.tool = StudioTool.Brush
        assertTrue(state.flowSecondary)
        state.quickSliderMode = 0
        assertFalse(state.flowSecondary)
        assertEquals("0.0%", quickSliderPercent(0f))
        assertEquals("4.6%", quickSliderPercent(.046f))
        assertEquals("10%", quickSliderPercent(.1f))
        assertEquals("100%", quickSliderPercent(1f))
    }

    @Test fun trackOriginIsIndependentOfFontMetricsButRespectsFontScaling() {
        for (scale in listOf(1f, 2f)) {
            for (horizontal in listOf(true, false)) {
                var origin = Offset.Unspecified
                val scene = ImageComposeScene(300, 300) {
                    CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                            PaintingQuickSliderGroup(horizontal, "F", 130.dp) { modifier ->
                                Box(modifier.onGloballyPositioned { origin = it.positionInRoot() })
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    val gap = (if (horizontal) 10f else 15f) * scale + 4f
                    assertEquals(gap, if (horizontal) origin.x else origin.y)
                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test fun railSelectsOneSecondaryControlOrShowsAllThreeWithoutOverlap() {
        val state = StudioState()
        for (mode in WorkspaceMode.entries) {
            state.applyStyle(StudioLayoutStyle(mode))
            for (vertical in listOf(true, false)) {
                val lanes = if (mode == WorkspaceMode.STUDIO) 3 else 1
                val width = if (vertical) lanes * 36 + 8 else 520
                val height = if (vertical) 520 else lanes * 36 + 8
                val scene = ImageComposeScene(width, height) {
                    RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                        StudioSliders(state, RailFlow(vertical, lanes), includeColor = true)
                    }
                }
                var time = 0L
                fun labels(): Map<String, Offset> {
                    repeat(3) {
                        Snapshot.sendApplyNotifications()
                        time += 16_000_000L
                        scene.render(time).close()
                    }
                    val found = mutableMapOf<String, Offset>()
                    fun visit(node: SemanticsNode) {
                        node.config.getOrNull(SemanticsProperties.Text)?.forEach {
                            if (it.text in listOf("S", "O", "F")) found[it.text] = node.boundsInRoot.center
                        }
                        node.children.forEach(::visit)
                    }
                    scene.semanticsOwners.forEach { visit(it.rootSemanticsNode) }
                    return found
                }
                try {
                    state.quickSliderMode = 0
                    val three = setOf("S", "O", "F")
                    assertEquals(if (lanes == 3) three else setOf("S", "O"), labels().keys)
                    state.quickSliderMode = 1
                    val shown = labels()
                    assertEquals(if (lanes == 3) three else setOf("S", "F"), shown.keys)
                    if (lanes == 3) {
                        fun cross(label: String) = shown.getValue(label).let { if (vertical) it.x else it.y }
                        assertTrue(cross("F") - cross("O") >= 32f)
                        assertTrue(cross("O") - cross("S") >= 32f)
                    }
                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test fun draggingFlowUpdatesOnlyTheActivePresetAndReleasesTheCorrectPreview() {
        val state = StudioState().apply {
            quickSliderMode = 1
            opacity = .23f
            brushFlow = .15f
            presets.active = StudioPreset("Test.kpp", 1f, 0f, .2f)
        }
        val rail = ImageComposeScene(400, 48) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioSliders(state, RailFlow(vertical = false, lanes = 1))
            }
        }
        var time = 0L
        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                rail.render(time).close()
            }
        }
        fun pointer(type: PointerEventType, x: Float) {
            rail.sendPointerEvent(
                type, Offset(x, 24f), type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
        }
        try {
            render()
            pointer(PointerEventType.Press, 375f)
            pointer(PointerEventType.Move, 295f)
            render()
            assertTrue(state.toolPreview.pinned && state.toolPreview.flow)
            assertTrue(state.brushFlow in 0.25f..0.75f)
            assertEquals(.23f, state.opacity)
            assertEquals(.15f, state.portableBrushFlow)
            pointer(PointerEventType.Release, 295f)
            assertFalse(state.toolPreview.pinned)
            state.toolPreview.show(size = false)
            assertFalse(state.toolPreview.flow)
        } finally {
            rail.close()
        }
    }
}
