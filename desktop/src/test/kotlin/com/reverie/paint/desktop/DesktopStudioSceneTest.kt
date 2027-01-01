// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.workspace.DockGeometry
import com.reverie.paint.model.workspace.RailMetrics
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skia.Image
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import java.awt.EventQueue
import java.io.File
import kotlin.test.*

/** Render the assembled studio, including its real menus, rails, theme, resources and canvas. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopStudioSceneTest {
    @Test fun minimumSizeLightWindowAtFractionalScale() = verifyWindow(800, 540, 1.5f, false)
    @Test fun widescreenDarkWorkspace() = verifyWindow(1280, 800, 1f, true)

    private fun verifyWindow(width: Int, height: Int, scale: Float, dark: Boolean) {
        // Compose effects use Dispatchers.Main (Swing). Drive layout and input on that same thread.
        val test = java.util.concurrent.FutureTask { renderWindow(width, height, scale, dark) }
        EventQueue.invokeAndWait(test)
        test.get()
    }

    private fun renderWindow(width: Int, height: Int, scale: Float, dark: Boolean) {
        val state = StudioState().apply {
            this.dark = dark
            document = StudioDocument(
                640, 420, listOf(
                    StudioLayer(0, "Background", true, true, 255),
                    StudioLayer(1, "Layer 1", true, false, 255),
                ), 1, canUndo = true, canRedo = false, modified = true,
            )
            hasCheckpoint = true
        }
        val pixels = ImageBitmap(640, 420)
        Canvas(pixels).drawRect(0f, 0f, 640f, 420f, Paint().apply { color = Color.White })
        val tiles = listOf(DisplayTile(pixels, IntOffset.Zero, Rect(0f, 0f, 640f, 420f)))
        var down = Offset.Unspecified
        var finished = false
        var cancelled = 0
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                down = Offset(x, y)
                assertEquals(scale, density)
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() { finished = true }
            override fun cancel() { cancelled++ }
        }
        val commands = mutableListOf<Command>()
        val bytes = checkNotNull(javaClass.getResourceAsStream("/icon.png")).use { it.readBytes() }
        val logo = BitmapPainter(Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() })
        val screenWidth = (width * scale).toInt()
        val screenHeight = (height * scale).toInt()
        var historyLabel = ""
        var scrubbed = -1
        state.history.scrubTo = { scrubbed = it }
        var activeMeter: DesktopTileMeter? = null
        val monitor: (DesktopTileMeter?) -> Unit = { activeMeter = it }
        var heap = ""
        var keys = ""
        var mirror = ""
        val window = object : WindowInfo {
            override val isWindowFocused = true
        }
        val scene = ImageComposeScene(screenWidth, screenHeight, Density(scale)) {
            historyLabel = stringResource(Res.string.undo_bar_a11y)
            heap = stringResource(Res.string.gear_jvm_heap)
            keys = stringResource(Res.string.shortcuts)
            mirror = stringResource(Res.string.mirror)
            RevoTheme(RevoStyle(dark = state.dark, accent = Color(0xff94ade2), radius = 14.dp)) {
                CompositionLocalProvider(LocalWindowInfo provides window) {
                    StudioWorkspace(
                        state, "Landscape.revp *", logo, input, { drawDisplayTiles(tiles, it) }, commands::add, {},
                        cursors = DesktopDockCursors,
                        canvasOverlay = if (state.performanceHudEnabled) {
                            { placement -> DesktopPerformanceHud(placement, monitor) }
                        } else null,
                    )
                }
            }
        }
        var time = 0L
        fun render() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                time += 50
                scene.render(time * 1_000_000).close()
            }
        }
        fun click(point: Offset) {
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, point, type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
                render()
            }
        }
        fun action(label: String): Offset {
            fun find(node: SemanticsNode): SemanticsNode? {
                val names = node.config.getOrNull(SemanticsProperties.ContentDescription)
                if (names?.contains(label) == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val match = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
            val bounds = match.boundsInRoot
            assertTrue(bounds.width >= 16 * scale && bounds.height >= 16 * scale, "$label at $bounds")
            return bounds.center
        }
        try {
            assertEquals(WorkspaceMode.STUDIO, state.style.mode)
            assertFalse(state.style.status)
            val original = state.workspace
            val cycle = listOf(WorkspaceMode.STUDIO) + WorkspaceMode.entries
            for (mode in cycle) {
                // Leave the painted center before measuring the next layout. The hover crosshair is an overlay.
                scene.sendPointerEvent(PointerEventType.Move, Offset(1f, 1f), type = PointerType.Mouse, timeMillis = time)
                render()
                state.applyStyle(state.style.copy(mode = mode))
                render()
                val center = if (state.studio) {
                    val canvas = DockGeometry(
                        original, width.toFloat(), height.toFloat(), rails = RailMetrics(6, wrapTools = true),
                    ).viewport.tabBody
                    Offset(canvas.x + canvas.w / 2, canvas.y + canvas.h / 2)
                } else Offset(width / 2f, height / 2f)
                val point = center * scale
                scene.render((time + 16) * 1_000_000).use { frame ->
                    if (System.getenv("REVERIE_CAPTURE_SCENES") == "1") {
                        val target = File("build/reports/scenes/${mode.name.lowercase()}-$width.png")
                        target.parentFile.mkdirs()
                        checkNotNull(frame.encodeToData()).use { target.writeBytes(it.bytes) }
                    }
                    val image = frame.toComposeImageBitmap().toPixelMap()
                    assertEquals(Color.White, image[point.x.toInt(), point.y.toInt()])
                }
                finished = false
                click(point)
                assertTrue(finished, "$mode $width, center $point, down $down, cancel count $cancelled")
                assertEquals(320f, down.x, 2f)
                assertEquals(210f, down.y, 2f)
                assertEquals(original, state.workspace)
                state.history.session.recordAction(time, fromPanel = true)
                state.history.session.align(2, 2, time)
                render()
                val history = action(historyLabel)
                assertTrue(history.y > center.y * scale, "History bar at $history in $mode")
                finished = false
                scrubbed = -1
                click(history + Offset(80f * scale, 0f))
                assertTrue(scrubbed in 3..4, "Expected redo from the right of the bar in $mode, got $scrubbed")
                assertFalse(finished, "A slider click reached the canvas in $mode")
                state.history.dismiss()
                render()
            }
            fun heapLabel(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith(heap) } == true) {
                    return node
                }
                return node.children.firstNotNullOfOrNull(::heapLabel)
            }
            assertNull(activeMeter)
            state.performanceHudEnabled = true
            render()
            assertNotNull(activeMeter)
            val hud = scene.semanticsOwners.firstNotNullOfOrNull { heapLabel(it.rootSemanticsNode) }
            finished = false
            click(assertNotNull(hud).boundsInRoot.center)
            assertTrue(finished, "The HUD intercepted a canvas stroke")
            state.performanceHudEnabled = false
            render()
            assertNull(activeMeter)
            assertTrue(scene.semanticsOwners.none { heapLabel(it.rootSemanticsNode) != null })
            state.applyStyle(state.style.copy(status = true))
            render()
            click(action(mirror))
            click(action(keys))
            assertEquals(listOf(Command.Mirror, Command.Shortcuts), commands)
        } finally {
            scene.close()
        }
    }
}
