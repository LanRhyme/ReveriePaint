// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.model.UiAnimationSpeed
import kotlin.test.*

class StudioToolPreviewTest {
    @Test fun eachDragSampleRestartsTheTimeoutAndReplacesThePreviousSlider() {
        val preview = StudioToolPreview()
        preview.show(size = false, pinned = true, flow = true)
        preview.showBrushSize()
        assertTrue(preview.visible && preview.size && preview.brushSize)
        assertFalse(preview.pinned || preview.flow)
        val revision = preview.revision
        preview.showBrushSize()
        assertEquals(revision + 1, preview.revision)
        preview.clear()
        assertFalse(preview.visible || preview.brushSize)
    }

    @Test fun sizeDragUsesTheScaledBrushAtCanvasCenterThenReturnsToTheSelectedTool() {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            viewport.resize(420, 360, 210, 180, fitToEdges = true)
            color = Color.Red
            shapeOptions = shapeOptions.copy(strokeWidth = 8f)
            liquify = liquify.copy(size = 96f)
        }
        val scene = ImageComposeScene(420, 360) {
            Box(Modifier.fillMaxSize()) {
                StudioToolPreviewOverlay(state, Modifier.align(Alignment.Center))
            }
        }
        var time = 0L
        fun frame(): PixelMap {
            repeat(2) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                scene.render(time).close()
            }
            time += 16_000_000L
            return scene.render(time).use { it.toComposeImageBitmap().toPixelMap() }
        }
        try {
            for (tool in listOf(StudioTool.Rectangle, StudioTool.Liquify)) {
                state.tool = tool
                state.diameter = 32f
                state.toolPreview.showBrushSize()
                val initial = frame()
                // With a 2x viewport scale a 32 px brush has a 32 px screen radius.
                assertEquals(Color.Red, initial[210 - 24, 180])
                assertEquals(Color.Red, initial[210 + 24, 180])
                assertEquals(0f, initial[210 + 40, 180].alpha)

                state.diameter = 48f
                state.toolPreview.showBrushSize()
                assertEquals(Color.Red, frame()[210 + 40, 180])
                state.toolPreview.show(size = true, pinned = true)
                val slider = frame()
                if (tool == StudioTool.Rectangle) {
                    assertEquals(0f, slider[210 + 24, 180].alpha)
                } else {
                    assertEquals(1f, slider[210 + 70, 180].alpha)
                    assertNotEquals(Color.Red, slider[210, 180])
                }
                assertEquals(tool, state.tool)
                state.toolPreview.clear()
                assertEquals(0f, frame()[210, 180].alpha)
            }
        } finally {
            scene.close()
        }
    }
}
