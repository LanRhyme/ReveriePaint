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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ReferenceViewport
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** The preview has its own transform. Only the projected outline follows main canvas navigation. */
@Composable
fun StudioNavigator(
    state: StudioState, tiles: TileRenderer, modifier: Modifier = Modifier, open: (() -> Unit)? = null,
) {
    val view = state.viewport
    val colors = RevoTheme.colors
    val width = state.document.width
    val height = state.document.height
    val reference = state.reference
    val ready = !state.busy && width > 0 && height > 0 && view.width > 0 && view.height > 0
    val enabled = ready && !view.locked
    val label = stringResource(Res.string.navigator_area)
    val focused = LocalWindowInfo.current.isWindowFocused
    val filter = rememberReferenceFilter(reference.grayscale)
    val paint = remember(filter) { filter?.let { Paint().apply { colorFilter = it } } }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val controls = maxHeight >= 105.dp && maxWidth >= 104.dp
        val showScale = maxWidth >= 264.dp
        val showActual = maxWidth >= 208.dp
        Box(
            Modifier.fillMaxSize().clipToBounds().background(colors.bg)
                .semantics { contentDescription = label; if (!ready) disabled() }
                .pointerHoverIcon(if (ready) PointerIcon.Hand else PointerIcon.Default)
                .referenceInput(state, width, height, navigator = true, enabled = ready && focused),
        ) {
            if (width <= 0 || height <= 0) return@Box
            val checker = rememberChecker()
            // Keep the grayscale layer bounded by the panel even when zooming far into a large document.
            Canvas(Modifier.matchParentSize().graphicsLayer()) {
                // Draw the checker in panel pixels, independently of document resolution and preview zoom.
                drawExtent(reference, width, height) { origin, extent -> drawRect(checker, origin, extent) }
                if (paint == null) drawPreviewTiles(reference, width, height, tiles)
                else drawContext.canvas.withSaveLayer(Rect(Offset.Zero, size), paint) {
                    drawPreviewTiles(reference, width, height, tiles)
                }
            }
            val outline = remember { Path() }
            val projection = remember { ReferenceViewport() }
            Canvas(Modifier.matchParentSize()) {
                if (!state.referenceShowViewport) return@Canvas
                val fit = referenceFit(size.width.roundToInt(), size.height.roundToInt(), width, height, true)
                    ?: return@Canvas
                if (!projection.update(view, width, height, center, fit, reference)) return@Canvas
                val visible = projection.count >= 3
                outline.reset()
                if (visible) {
                    outline.moveTo(projection.x(0), projection.y(0))
                    for (i in 1 until projection.count) outline.lineTo(projection.x(i), projection.y(i))
                    outline.close()
                }
                clipPath(outline, ClipOp.Difference) {
                    drawExtent(reference, width, height) { origin, extent ->
                        drawRect(Color.Black.copy(.36f), origin, extent)
                    }
                }
                if (visible) {
                    drawPath(outline, Color.Black.copy(.75f), style = Stroke(3.dp.toPx()))
                    drawPath(outline, Color.White, style = Stroke(1.4.dp.toPx()))
                }
            }
            ReferenceLoupe(state)
        }
        if (controls) ReferenceToolbar(state, open) {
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

private fun DrawScope.drawPreviewTiles(reference: ReferenceState, width: Int, height: Int, tiles: TileRenderer) {
    drawReference(reference.navigator, reference.flipped, width, height, navigator = true) { tiles(FilterQuality.Low) }
}

private inline fun DrawScope.drawExtent(
    reference: ReferenceState, width: Int, height: Int, draw: DrawScope.(Offset, Size) -> Unit,
) {
    val fit = referenceFit(size.width.roundToInt(), size.height.roundToInt(), width, height, true) ?: return
    val scale = fit * reference.navigator.zoom
    val preview = center + reference.navigatorPan
    val extent = Size(width * scale, height * scale)
    rotate(reference.navigator.rotation, preview) {
        draw(preview - Offset(extent.width, extent.height) * .5f, extent)
    }
}

/** Overlay the controls so that hiding them does not move the preview under the pointer. */
@Composable
internal fun BoxScope.NavigatorBar(
    reference: ReferenceState, top: Boolean, forceVisible: Boolean = false, content: @Composable () -> Unit,
) {
    val motion = RevoTheme.motion
    val off = motion == RevoMotion.Off
    val edge = if (top) Alignment.TopCenter else Alignment.BottomCenter
    AnimatedVisibility(
        visible = forceVisible || !reference.navigatorBarsCollapsed, modifier = Modifier.align(edge),
        enter = if (off) EnterTransition.None else fadeIn(motion.enterSpring()) +
            slideInVertically(motion.enterSpring()) { if (top) -it else it },
        exit = if (off) ExitTransition.None else fadeOut(motion.exitTween(150)) +
            slideOutVertically(motion.exitTween(150)) { if (top) -it else it },
    ) { content() }
}

internal fun ReferenceViewport.update(
    viewport: StudioViewport, docWidth: Int, docHeight: Int, center: Offset, fit: Float, reference: ReferenceState,
): Boolean {
    if (viewport.width <= 0 || viewport.height <= 0) return false
    val view = viewport.view
    updateMain(
        viewport.width, viewport.height, docWidth, docHeight, viewport.scale, view.rotation,
        view.panX, view.panY, viewport.mirrored, viewport.flippedY,
    )
    val preview = center + reference.navigatorPan
    val scale = fit * reference.navigator.zoom
    project(
        preview.x, preview.y, docWidth * if (reference.flipped) -scale else scale,
        docHeight * scale, reference.navigator.rotation,
    )
    return true
}
