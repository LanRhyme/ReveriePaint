// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CanvasFit
import com.reverie.paint.model.ReferenceViewport
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** An upright, unmirrored overview of the published tiles. Only the outline follows the main view. */
@Composable
fun StudioNavigator(state: StudioState, tiles: TileRenderer, modifier: Modifier = Modifier) {
    val view = state.viewport
    val colors = RevoTheme.colors
    val width = state.document.width
    val height = state.document.height
    val reference = state.reference
    val ready = !state.busy && width > 0 && height > 0 && view.width > 0 && view.height > 0
    val enabled = ready && !view.locked
    val label = stringResource(Res.string.navigator_area)
    val focused = LocalWindowInfo.current.isWindowFocused
    BoxWithConstraints(modifier.fillMaxSize()) {
        val controls = maxHeight >= 105.dp && maxWidth >= 104.dp
        val showScale = maxWidth >= 200.dp
        val showActual = maxWidth >= 144.dp
        Box(
            Modifier.fillMaxSize().clipToBounds().background(colors.bg)
                .semantics { contentDescription = label; if (!ready) disabled() }
                .pointerHoverIcon(if (ready) PointerIcon.Hand else PointerIcon.Default)
                .navigatorInput(state, width, height, ready && focused),
        ) {
            if (width <= 0 || height <= 0) return@Box
            val checker = rememberChecker()
            // Pan and zoom invalidate the overlay only. The document tiles remain immutable.
            Canvas(Modifier.matchParentSize().graphicsLayer()) {
                val fit = previewScale(width, height) ?: return@Canvas
                val extent = Size(width * fit, height * fit)
                val origin = center + reference.navigatorPan - Offset(extent.width, extent.height) / 2f
                drawRect(checker, origin, extent)
                withTransform({
                    translate(origin.x, origin.y)
                    scale(fit, fit, Offset.Zero)
                }) { tiles(FilterQuality.Low) }
            }
            val outline = remember { Path() }
            val shade = remember { Path() }
            val projection = remember { ReferenceViewport() }
            Canvas(Modifier.matchParentSize()) {
                val fit = previewScale(width, height) ?: return@Canvas
                val preview = center + reference.navigatorPan
                if (!projection.update(view, width, height, preview, fit)) return@Canvas
                val halfW = width * fit / 2f
                val halfH = height * fit / 2f
                shade.reset()
                shade.fillType = PathFillType.EvenOdd
                shade.addRect(Rect(preview.x - halfW, preview.y - halfH, preview.x + halfW, preview.y + halfH))
                val visible = projection.count >= 3
                if (visible) {
                    outline.reset()
                    outline.moveTo(projection.x(0), projection.y(0))
                    for (i in 1 until projection.count) outline.lineTo(projection.x(i), projection.y(i))
                    outline.close()
                    shade.addPath(outline)
                }
                drawPath(shade, Color.Black.copy(.36f))
                if (visible) {
                    drawPath(outline, Color.Black.copy(.75f), style = Stroke(3.dp.toPx()))
                    drawPath(outline, Color.White, style = Stroke(1.4.dp.toPx()))
                }
            }
        }
        if (controls) NavigatorBar(reference, top = true) {
            Row(
                Modifier.fillMaxWidth().background(colors.panel.copy(alpha = state.appearance.panels.floatingOpacity)),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionIcon(Icons.Rounded.Remove, stringResource(Res.string.zoom_out), enabled) { view.zoom(false) }
                if (showScale) {
                    Text("${(view.scale * 100).roundToInt()}%", color = colors.text, fontSize = 12.sp)
                }
                ActionIcon(Icons.Rounded.Add, stringResource(Res.string.zoom_in), enabled) { view.zoom(true) }
                ActionIcon(Icons.Rounded.FitScreen, stringResource(Res.string.fit_canvas), enabled) {
                    view.fitCanvas()
                }
                if (showActual) {
                    ActionIcon(Icons.Rounded.CropFree, stringResource(Res.string.actual_size), enabled) {
                        view.actualSize()
                    }
                }
            }
        }
    }
}

/** Overlay the controls so that hiding them does not move the preview under the pointer. */
@Composable
internal fun BoxScope.NavigatorBar(reference: ReferenceState, top: Boolean, content: @Composable () -> Unit) {
    val motion = RevoTheme.motion
    val off = motion == RevoMotion.Off
    val edge = if (top) Alignment.TopCenter else Alignment.BottomCenter
    AnimatedVisibility(
        visible = !reference.navigatorBarsCollapsed, modifier = Modifier.align(edge),
        enter = if (off) EnterTransition.None else fadeIn(motion.enterSpring()) +
            slideInVertically(motion.enterSpring()) { if (top) -it else it },
        exit = if (off) ExitTransition.None else fadeOut(motion.exitTween(150)) +
            slideOutVertically(motion.exitTween(150)) { if (top) -it else it },
    ) { content() }
}

private fun DrawScope.previewScale(width: Int, height: Int) =
    navigatorFit(size.width.roundToInt(), size.height.roundToInt(), width, height)

// Match ReferenceViewportOverlay's 5% margin, independent of the main canvas fit preference.
internal fun navigatorFit(w: Int, h: Int, docWidth: Int, docHeight: Int) =
    CanvasFit.scale(w, h, docWidth, docHeight, toEdges = true)?.times(.95f)

private fun ReferenceViewport.update(
    viewport: StudioViewport, docWidth: Int, docHeight: Int, center: Offset, fit: Float,
): Boolean {
    if (viewport.width <= 0 || viewport.height <= 0) return false
    val view = viewport.view
    updateMain(
        viewport.width, viewport.height, docWidth, docHeight, viewport.scale, view.rotation,
        view.panX, view.panY, viewport.mirrored, viewport.flippedY,
    )
    project(center.x, center.y, docWidth * fit, docHeight * fit, 0f)
    return true
}

private fun StudioViewport.centerOn(frame: ReferenceViewport) {
    pan(frame.targetPanX - view.panX, frame.targetPanY - view.panY)
}

private fun Modifier.navigatorInput(state: StudioState, width: Int, height: Int, enabled: Boolean) =
    pointerInput(state, state.reference, width, height, enabled) {
        if (!enabled) return@pointerInput
        val viewport = state.viewport
        val reference = state.reference
        var lastTap: Long? = null
        // The drag's projection stays fixed while the separately drawn overlay follows each pan.
        val frame = ReferenceViewport()
        val anchor = FloatArray(2)
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Press && event.type != PointerEventType.Scroll) continue
                val down = event.changes.firstOrNull() ?: continue
                val at = down.position
                if (down.isConsumed || !at.isFinite) continue
                val area = size
                val fit = navigatorFit(area.width, area.height, width, height) ?: continue
                val origin = reference.navigatorPan
                val center = Offset(area.width / 2f, area.height / 2f) + origin
                if (!frame.update(viewport, width, height, center, fit)) continue
                if (event.type == PointerEventType.Scroll) {
                    if (viewport.locked) continue
                    lastTap = null
                    val delta = down.scrollDelta.y
                    if (!delta.isFinite() || delta == 0f || !frame.mainPoint(at.x, at.y, anchor)) continue
                    if (anchor[0] >= 0f && anchor[0] < viewport.width &&
                        anchor[1] >= 0f && anchor[1] < viewport.height
                    ) {
                        viewport.scroll(delta, state.appearance.gestures.wheelPercent, anchor[0], anchor[1])
                    } else if (frame.centerAt(at.x, at.y)) {
                        viewport.centerOn(frame)
                        viewport.scroll(delta, state.appearance.gestures.wheelPercent)
                    }
                    down.consume()
                    continue
                }
                if (!down.changedToDown()) continue
                if (down.type == PointerType.Mouse && !event.buttons.isPrimaryPressed) continue
                val grabbed = frame.beginDrag(at.x, at.y)
                down.consume()
                val original = viewport.view
                val mirrored = viewport.mirrored
                val flippedY = viewport.flippedY
                val main = IntSize(viewport.width, viewport.height)
                val locked = viewport.locked
                var last = original
                fun sameView() = locked == viewport.locked && last == viewport.view &&
                    mirrored == viewport.mirrored && flippedY == viewport.flippedY &&
                    main.width == viewport.width && main.height == viewport.height
                val slop = if (down.type == PointerType.Mouse) 2.dp.toPx() else viewConfiguration.touchSlop
                var moved = false
                var released = false
                try {
                    while (size == area && sameView()) {
                        val next = awaitPointerEvent()
                        val point = next.changes.firstOrNull { it.id == down.id } ?: break
                        val p = point.position
                        if (point.isConsumed || !p.isFinite || size != area || !sameView() ||
                            next.changes.any { it.id != down.id && it.pressed }
                        ) break
                        point.consume()
                        val delta = p - at
                        if (delta.getDistance() > slop) moved = true
                        if (moved) {
                            lastTap = null
                            if (!grabbed) reference.navigatorPan = origin + delta
                            else if (!locked && frame.dragTo(p.x, p.y)) viewport.centerOn(frame)
                            last = viewport.view
                        }
                        if (!point.pressed) {
                            val now = point.uptimeMillis
                            if (!moved && now - down.uptimeMillis in 0L..299L) {
                                val previous = lastTap
                                if (previous != null && now - previous in 0L..299L) {
                                    reference.navigatorPan = Offset.Zero
                                    lastTap = null
                                } else {
                                    reference.navigatorBarsCollapsed = !reference.navigatorBarsCollapsed
                                    lastTap = now
                                }
                            }
                            released = true
                            break
                        }
                    }
                } finally {
                    if (!released) {
                        lastTap = null
                        if (!grabbed) reference.navigatorPan = origin
                        else if (sameView()) viewport.pan(original.panX - last.panX, original.panY - last.panY)
                    }
                }
            }
        }
    }
