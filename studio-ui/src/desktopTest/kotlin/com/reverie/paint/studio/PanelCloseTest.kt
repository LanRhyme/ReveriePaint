// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.workspace.PaletteAnchor
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.abs
import kotlin.test.*

class PanelCloseTest {
    @Test fun temporaryColorClosesWithoutChangingTheDockedPickerOrItsTab() {
        val state = StudioState().apply { quickColorTab = 1 }
        val windows = state.windows
        state.windows = windows.copy(temporaryColor = PaletteAnchor(40f, 30f))
        checkClose(198, 290, button = 22, icon = 14) { StudioQuickColor(state) }
        assertEquals(windows, state.windows)
        assertSame(windows.layout, state.workspace)
        assertEquals(1, state.quickColorTab)
    }

    @Test fun assistCenterDismissesOnceWithoutChangingTheGuidesOrQuickShape() {
        val state = StudioState().apply { guidePanelOpen = true }
        val guides = state.guides
        val options = state.quickShapeOptions
        var dismissals = 0
        checkClose(360, 480, button = 24, icon = 16) {
            if (state.guidePanelOpen) StudioGuidePanel(state) {
                dismissals++
                state.guidePanelOpen = false
            }
        }
        assertEquals(1, dismissals)
        assertFalse(state.guidePanelOpen)
        assertEquals(guides, state.guides)
        assertEquals(options, state.quickShapeOptions)
    }

    private fun checkClose(width: Int, height: Int, button: Int, icon: Int, content: @Composable () -> Unit) {
        val label = runBlocking { getString(Res.string.common_close) }
        val style = RevoStyle(motion = RevoMotion.Off)
        val scene = ImageComposeScene(width, height, coroutineContext = Dispatchers.Unconfined) {
            RevoTheme(style) { Box(Modifier.background(RevoTheme.colors.panel)) { content() } }
        }
        var time = 0L
        fun settle() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                scene.render(time++ * 16_000_000L).close()
            }
        }
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        fun closeLabel() = scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        try {
            settle()
            val target = generateSequence(assertNotNull(closeLabel())) { it.parent }
                .first { SemanticsActions.OnClick in it.config }
            assertFalse(SemanticsProperties.Disabled in target.config)
            assertFalse(SemanticsProperties.Text in target.config)
            val bounds = target.boundsInRoot
            assertEquals(button.toFloat(), bounds.width)
            assertEquals(button.toFloat(), bounds.height)

            // Compare just the icon with the shared vector on the actual button surface.
            val pixels = scene.render(time++ * 16_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
            val left = bounds.center.x.toInt() - icon / 2
            val top = bounds.center.y.toInt() - icon / 2
            val background = pixels[left, top]
            val reference = ImageComposeScene(icon, icon, coroutineContext = Dispatchers.Unconfined) {
                RevoTheme(style) {
                    Icon(
                        painterResource(Res.drawable.ic_x), null, Modifier.size(icon.dp).background(background),
                        RevoTheme.colors.subText,
                    )
                }
            }
            try {
                val expected = reference.render(0L).use { it.toComposeImageBitmap().toPixelMap() }
                assertNotEquals(background, expected[icon / 2, icon / 2])
                for (y in 0 until icon) for (x in 0 until icon) {
                    val a = pixels[left + x, top + y]
                    val b = expected[x, y]
                    val error = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
                    assertTrue(error < .02f, "Close icon pixel ($x, $y): expected $b, got $a")
                }
            } finally {
                reference.close()
            }

            // Hit the padding outside the glyph, relative to the accessible target.
            val point = Offset(bounds.right - 2f, bounds.center.y)
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, point, type = PointerType.Mouse, timeMillis = time * 16,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
                settle()
                if (type == PointerEventType.Press) assertNotNull(closeLabel())
            }
            assertNull(closeLabel())
        } finally {
            scene.close()
        }
    }
}
