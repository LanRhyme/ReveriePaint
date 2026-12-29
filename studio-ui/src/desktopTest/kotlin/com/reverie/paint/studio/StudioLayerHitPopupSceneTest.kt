// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioLayerHitPopupSceneTest {
    @Test fun popupFollowsTheHitAndAccountsForShadowWhenClampedToWindowEdges() {
        fun place(x: Int?, y: Int?) = paintingAnchoredCardLayout(
            x, y, false, 24, 16, 12, 14, IntSize(800, 600), IntSize(264, 208),
        )
        assertEquals(Triple(IntOffset(268, 82), TransformOrigin(.5f, 1f), false), place(400, 300))
        assertEquals(Triple(IntOffset(4, 18), TransformOrigin(.08f, 0f), true), place(4, 8))
        assertEquals(Triple(IntOffset(532, 374), TransformOrigin(.92f, 1f), false), place(796, 592))
        assertEquals(Triple(IntOffset(268, 196), TransformOrigin.Center, true), place(null, null))
    }

    @Test fun hitOrderSelectionDismissalAndInvalidIndices() {
        val layers = listOf(
            StudioLayer(10, "Paper", true, false, 255, isBackground = true),
            StudioLayer(11, "Ink", true, false, 255),
            StudioLayer(
                12, "Color", true, true, 255, preview = ImageBitmap(4, 4), node = LayerNode(alpha = LayerAlpha.Clip),
            ),
        )
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            document = StudioDocument(128, 128, layers, 1, false, false, false)
        }
        val picker = state.layerHit
        val edits = mutableListOf<LayerEdit>()
        val scene = ImageComposeScene(800, 600, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                StudioLayerHitPopup(state) {
                    assertFalse(picker.visible)
                    edits.add(it)
                }
            }
        }
        var frame = 0L
        fun render() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 32_000_000L).close()
            }
        }
        fun show(indices: List<Int>) {
            picker.show(Offset(400f, 300f), indices)
            render()
        }
        fun find(label: String): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }
        fun row(label: String) = assertNotNull(generateSequence(find(label)) { it.parent }
            .firstOrNull { SemanticsActions.OnClick in it.config }, label)
        fun click(label: String) {
            assertTrue(row(label).config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        try {
            render()
            show(listOf(2, -1, 1, 5))
            assertNotNull(find("2"))
            assertNull(find("Paper"))
            assertTrue(row("Color").boundsInRoot.top < row("Ink").boundsInRoot.top)
            assertTrue(row("Ink").config[SemanticsProperties.Selected])
            assertFalse(row("Color").config[SemanticsProperties.Selected])
            assertNotNull(find(runBlocking { getString(Res.string.layer_locked) }))
            click("Color")
            assertEquals(listOf<LayerEdit>(LayerEdit.Select(2)), edits)
            assertNull(find("Ink"))
            show(listOf(1))
            assertNotNull(find("1"))
            click(runBlocking { getString(Res.string.common_close) })
            assertFalse(picker.visible)
            show(listOf(1))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            render()
            assertFalse(picker.visible)
            show(listOf(1))
            scene.sendPointerEvent(
                PointerEventType.Press, Offset(20f, 570f), type = PointerType.Mouse,
                button = PointerButton.Primary, buttons = PointerButtons(isPrimaryPressed = true),
            )
            scene.sendPointerEvent(
                PointerEventType.Release, Offset(20f, 570f), type = PointerType.Mouse, button = PointerButton.Primary,
            )
            render()
            assertFalse(picker.visible)
            show(listOf(-1, 13))
            assertFalse(picker.visible)
            assertEquals(1, edits.size)
        } finally {
            scene.close()
        }
    }
}
