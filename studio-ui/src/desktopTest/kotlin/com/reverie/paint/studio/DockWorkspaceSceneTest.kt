// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.workspace.*
import com.reverie.paint.model.workspace.DockItem.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

/** Exercise real Compose hit paths without creating an AWT window or requiring a display server. */
class DockWorkspaceSceneTest {
    private class Host(val speed: RevoMotion = RevoMotion.Smooth) : AutoCloseable {
        private val window = object : WindowInfo {
            override val isWindowFocused get() = focused
        }
        var focused by mutableStateOf(true)
        var workspace by mutableStateOf(
            Workspace(CANVAS.single(), listOf(DockWindow(LAYERS.single(), DockRect(160f, 120f, 280f, 360f)))),
        )
        val commits = mutableListOf<Workspace>()
        var mounts = 0
        var disposals = 0
        var canvasClicks = 0
        var canvasOrigin = Offset.Unspecified
        private var time = 0L
        private var appliedWorkspace: Workspace? = null
        private var appliedFocus: Boolean? = null

        // 1200 × 800 dp plus a host inset. Using fractional density catches px/dp and origin errors.
        private val scene = ImageComposeScene(1530, 1040, Density(1.25f)) {
            RevoTheme(RevoStyle(motion = speed)) {
                CompositionLocalProvider(LocalWindowInfo provides window) {
                    val layout = workspace
                    val hasFocus = window.isWindowFocused
                    SideEffect {
                        appliedWorkspace = layout
                        appliedFocus = hasFocus
                    }
                    DockWorkspace(
                        layout, { commits += it; workspace = it }, { it.name },
                        modifier = Modifier.padding(start = 24.dp, top = 32.dp), cursors = DesktopDockCursors,
                    ) { item, _ ->
                        if (item == CANVAS) {
                            DisposableEffect(Unit) {
                                mounts++
                                onDispose { disposals++ }
                            }
                            Box(
                                Modifier.fillMaxSize().onGloballyPositioned { canvasOrigin = it.positionInRoot() }
                                    .clickable { canvasClicks++ },
                            )
                        } else {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        init { frame() }

        fun frame() {
            // A host write (lock, focus loss, layout replacement) can reach the recomposer one
            // frame later. Do not press a stale handle while its pointer input is being replaced.
            repeat(8) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
                if (appliedWorkspace == workspace && appliedFocus == focused) return
            }
            error("The workspace scene did not apply the latest layout and focus")
        }

        fun pointer(event: PointerEventType, x: Float, y: Float, shift: Boolean = false) {
            scene.sendPointerEvent(
                event, position = Offset(x + 24, y + 32) * 1.25f, type = PointerType.Mouse,
                timeMillis = time, buttons = PointerButtons(isPrimaryPressed = event != Release),
                button = if (event == Move) null else PointerButton.Primary,
                keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = shift),
            )
            frame()
        }

        fun click(x: Float, y: Float) {
            pointer(Press, x, y)
            pointer(Release, x, y)
        }

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        fun escape() {
            assertTrue(scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            frame()
        }

        override fun close() = scene.close()
    }

    @Test fun dragIntoDockResizeAndFloatWithShiftKeepsCanvasMounted() = Host().use { host ->
        with(host) {
            click(240f, 220f)
            assertEquals(0, canvasClicks, "a blank floating pane must block input to the canvas")
            pointer(Press, 260f, 133f)
            pointer(Move, 2f, 350f)
            assertTrue(commits.isEmpty())
            pointer(Release, 2f, 350f)
            assertEquals(listOf(LAYERS, CANVAS), commits.single().main.items)

            fun dividerX() = DockGeometry(workspace, 1200f, 800f).dividers.single().grip.x
            val before = dividerX()
            pointer(Press, before + 3, 320f)
            pointer(Move, before + 43, 330f)
            pointer(Release, before + 43, 330f)
            assertEquals(before + 40, dividerX(), .1f)

            pointer(Press, 140f, 13f)
            pointer(Move, 1198f, 340f, shift = true)
            pointer(Release, 1198f, 340f, shift = true)
            assertEquals(LAYERS.single(), workspace.windows.single().root)
            assertEquals(1, mounts)
            assertEquals(0, disposals)
        }
    }

    @Test fun joiningTheCanvasTabHidesItWithoutDisposingAndLockAllowsSelection() {
        val host = Host()
        host.use {
            with(host) {
                pointer(Press, 260f, 133f)
                pointer(Move, 1050f, 13f)
                pointer(Release, 1050f, 13f)
                assertEquals(Tabs(listOf(CANVAS, LAYERS), LAYERS), workspace.main)
                click(200f, 200f)
                assertEquals(0, canvasClicks)
                workspace = workspace.copy(locked = true)
                frame()
                click(230f, 13f)
                assertTrue(workspace.visible(CANVAS))
                assertTrue(workspace.locked)
                click(200f, 200f)
                assertEquals(1, canvasClicks)
                click(13f, 13f)
                assertFalse(workspace.locked)
                assertEquals(1, mounts)
                assertEquals(0, disposals)
            }
        }
        assertEquals(1, host.disposals)
    }

    @Test fun rapidTabChangesAndReorderLeaveTheCanvasAtItsOriginalPixelOrigin() {
        for (motion in RevoMotion.entries) Host(motion).use { host ->
            with(host) {
                val start = canvasOrigin
                workspace = Workspace(Tabs(listOf(CANVAS, LAYERS, COLOR), CANVAS), locked = true)
                frame()
                click(590f, 13f)
                assertTrue(workspace.visible(LAYERS))
                click(990f, 13f)
                assertTrue(workspace.visible(COLOR))
                click(590f, 13f)
                workspace = Workspace(Tabs(listOf(COLOR, CANVAS, LAYERS), LAYERS), locked = true)
                frame()
                click(590f, 13f)
                assertTrue(workspace.visible(CANVAS))
                click(100f, 100f)
                assertEquals(1, canvasClicks)
                assertEquals(start, canvasOrigin)
                assertEquals(1, mounts)
                assertEquals(0, disposals)
            }
        }
    }

    @Test fun resizingThenClosingAFloatingPanelKeepsItsRestoreBounds() = Host().use { host ->
        with(host) {
            pointer(Press, 430f, 470f)
            pointer(Move, 526f, 550f)
            assertTrue(commits.isEmpty())
            pointer(Release, 526f, 550f)
            val resized = workspace.windows.single()
            assertEquals(DockRect(160f, 120f, 376f, 440f), resized.bounds)
            click(524f, 133f)
            assertTrue(workspace.windows.isEmpty())
            assertEquals(LAYERS, workspace.hidden.single().item)
            workspace = workspace.focus(LAYERS).copy(locked = true)
            frame()
            assertEquals(resized, workspace.windows.single())
            click(524f, 133f)
            assertTrue(workspace.visible(LAYERS))
            assertEquals(2, commits.size)
            assertEquals(1, mounts)
            assertEquals(0, disposals)
        }
    }

    @Test fun draggingTheCanvasTabOutAndBackKeepsOneCanvas() = Host().use { host ->
        with(host) {
            pointer(Press, 500f, 13f)
            pointer(Move, 640f, 340f, shift = true)
            pointer(Release, 640f, 340f, shift = true)
            assertEquals(EmptyDock, workspace.main)
            val canvas = workspace.windows.last()
            assertEquals(CANVAS.single(), canvas.root)
            pointer(Press, canvas.bounds.x + 100f, canvas.bounds.y + 13f)
            pointer(Move, 600f, 400f)
            pointer(Release, 600f, 400f)
            assertEquals(CANVAS.single(), workspace.main)
            assertEquals(LAYERS.single(), workspace.windows.single().root)
            assertEquals(1, mounts)
            assertEquals(0, disposals)
        }
    }

    @Test fun escapeLostFocusAndLayoutReplacementCancelThePointerSequence() = Host().use { host ->
        with(host) {
            for (cancel in listOf<() -> Unit>(
                { escape() },
                { focused = false },
                { workspace = workspace.copy(locked = true) },
            )) {
                pointer(Press, 260f, 133f)
                pointer(Move, 2f, 330f)
                cancel()
                frame()
                pointer(Release, 2f, 330f)
                focused = true
                frame()
                assertTrue(commits.isEmpty())
            }
            assertEquals(1, mounts)
            assertEquals(0, disposals)
        }
    }
}
