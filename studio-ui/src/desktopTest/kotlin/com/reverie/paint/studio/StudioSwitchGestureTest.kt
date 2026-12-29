// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.studio.create.CanvasOption
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StudioSwitchGestureTest {
    @Test fun canvasOptionsDragInBothDirections() = checkGestures(endPadding = 8f) { checked, change ->
        CanvasOption(
            "Animation", "Static frame", checked, change,
            compact = LocalLayoutDirection.current == LayoutDirection.Rtl, modifier = Modifier.fillMaxWidth(),
        )
    }

    @Test fun brushSwitchFollowsTheThumb() = checkGestures(endPadding = 0f) { checked, change ->
        StudioSwitchItem("Mask", checked, onCheckedChange = change)
    }

    @Test fun layoutSwitchFollowsTheThumb() = checkGestures(endPadding = 16f) { checked, change ->
        StudioSwitchSetting("Lock", checked, change)
    }

    private fun checkGestures(
        endPadding: Float,
        content: @Composable (Boolean, (Boolean) -> Unit) -> Unit,
    ) {
        for (direction in LayoutDirection.entries) {
            val changes = mutableListOf<Boolean>()
            var checked by mutableStateOf(false)
            val window = object : WindowInfo { override val isWindowFocused = true }
            val scene = ImageComposeScene(200, 100) {
                RevoTheme(RevoStyle()) {
                    CompositionLocalProvider(LocalWindowInfo provides window, LocalLayoutDirection provides direction) {
                        content(checked) {
                            checked = it
                            changes.add(it)
                        }
                    }
                }
            }
            try {
                var time = 0L
                fun render() {
                    repeat(4) {
                        Snapshot.sendApplyNotifications()
                        time += 16
                        scene.render(time * 1_000_000).close()
                    }
                }
                render()
                fun switches(node: SemanticsNode): List<SemanticsNode> = buildList {
                    if (node.config.getOrNull(SemanticsProperties.Role) == Role.Switch) add(node)
                    node.children.forEach { addAll(switches(it)) }
                }
                fun control() = scene.semanticsOwners.flatMap { switches(it.rootSemanticsNode) }.single()
                val bounds = control().boundsInRoot
                fun pointer(type: PointerEventType, fromEnd: Float) {
                    val x = if (direction == LayoutDirection.Ltr) bounds.right - fromEnd else bounds.left + fromEnd
                    scene.sendPointerEvent(
                        type, Offset(x, bounds.center.y), type = PointerType.Mouse, timeMillis = time,
                        buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                        button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                    )
                    render()
                }
                fun gesture(start: Float, vararg moves: Float) {
                    pointer(PointerEventType.Press, start)
                    moves.forEach { pointer(PointerEventType.Move, it) }
                    pointer(PointerEventType.Release, moves.lastOrNull() ?: start)
                }

                // A 48 dp switch and 20 dp of travel between the two thumb centers.
                val off = endPadding + 34f
                val on = endPadding + 14f
                gesture(off, on, off)
                assertTrue(changes.isEmpty())
                gesture(off, on)
                assertEquals(listOf(true), changes)
                gesture(on, off)
                gesture(off)
                gesture(120f)
                assertEquals(listOf(true, false, true, false), changes)
                assertTrue(control().config[SemanticsActions.OnClick].action?.invoke() == true)
                assertEquals(listOf(true, false, true, false, true), changes)
            } finally {
                scene.close()
            }
        }
    }
}
