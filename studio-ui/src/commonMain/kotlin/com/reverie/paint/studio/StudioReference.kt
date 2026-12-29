// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CanvasFit
import com.reverie.paint.model.CanvasViewportTransform
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.ReferenceViewState
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal val referenceIdentity = CanvasViewportTransform(1f, 0f, 0f, 0f)

data class ReferenceImage(val name: String, val bitmap: ImageBitmap)

@Stable
class ReferenceState {
    var loading by mutableStateOf(false)
    var images by mutableStateOf<List<ReferenceImage>>(emptyList())
        private set
    val image get() = images.firstOrNull()?.bitmap
    var fileName by mutableStateOf("")
        private set
    internal var layout by mutableStateOf(referenceImageLayout(emptyList()))
        private set
    var sample by mutableStateOf(false)
    var grayscale by mutableStateOf(false)
    var flipped by mutableStateOf(false)
    // The two previews share display options but keep independent transforms across tab switches.
    internal var picture by mutableStateOf(referenceIdentity)
    internal var navigator by mutableStateOf(referenceIdentity)
    internal val navigatorPan get() = Offset(navigator.panX, navigator.panY)
    internal var navigatorBarsCollapsed by mutableStateOf(false)
    internal var samplePoint by mutableStateOf(Offset.Unspecified)
    internal var picked by mutableStateOf<Color?>(null)
    private val pixel = IntArray(1)

    fun install(name: String, next: ImageBitmap?) {
        // A single-image load can have a name before its bitmap is available.
        install(if (next == null) emptyList() else listOf(ReferenceImage(name, next)), name)
    }

    fun install(images: List<ReferenceImage>) = install(images, images.firstOrNull()?.name.orEmpty())

    private fun install(images: List<ReferenceImage>, name: String) {
        this.images = images.toList()
        fileName = name
        layout = referenceImageLayout(this.images.map { IntSize(it.bitmap.width, it.bitmap.height) })
        sample = false
        picture = referenceIdentity
    }

    fun resetRotation() {
        picture = picture.copy(rotation = 0f)
        navigator = navigator.copy(rotation = 0f)
    }

    fun centerNavigator() {
        navigator = referenceIdentity.copy(zoom = navigator.zoom)
    }

    internal fun imagePixel(index: Int, x: Int, y: Int): Color? {
        val bitmap = images.getOrNull(index)?.bitmap ?: return null
        if (x !in 0 until bitmap.width || y !in 0 until bitmap.height) return null
        bitmap.readPixels(pixel, x, y, 1, 1)
        return if (pixel[0] ushr 24 == 0) null else Color(pixel[0])
    }
}

fun StudioState.referenceViewState() = with(reference) {
    ReferenceViewState(
        open = panelVisible(DockItem.REFERENCE), grayscale = grayscale, flipped = flipped,
        tab = if (showNavigator) 1 else 0, collapsed = navigatorBarsCollapsed,
        zoom = picture.zoom, rotation = picture.rotation, panX = picture.panX, panY = picture.panY,
        canvasZoom = navigator.zoom, canvasRotation = navigator.rotation,
        canvasPanX = navigator.panX, canvasPanY = navigator.panY,
    )
}

fun StudioState.restoreReferenceView(state: ReferenceViewState) {
    showNavigator = state.tab == 1
    with(reference) {
        grayscale = state.grayscale
        flipped = state.flipped
        navigatorBarsCollapsed = state.collapsed
        picture = CanvasViewportTransform(state.zoom, state.rotation, state.panX, state.panY)
        navigator = CanvasViewportTransform(
            state.canvasZoom, state.canvasRotation, state.canvasPanX, state.canvasPanY,
        )
        if (!referenceAllowRotation) resetRotation()
    }
}

@Composable
fun StudioOverview(state: StudioState, tiles: TileRenderer, open: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (state.showNavigator) StudioNavigator(state, tiles, open = open)
        else StudioReference(state, open)
        val empty = !state.showNavigator && state.reference.image == null
        NavigatorBar(state.reference, top = false, forceVisible = empty) {
            PaintingReferenceTabs(
                activeTab = if (state.showNavigator) 1 else 0,
                onTabSelect = { tab ->
                    state.showNavigator = tab == 1
                    if (tab == 0 && state.reference.image == null && !state.reference.loading) open()
                },
            )
        }
    }
}

/** Keep settings reachable even while the document controls scroll in a narrow dock. */
@Composable
internal fun BoxScope.ReferenceToolbar(
    state: StudioState, open: (() -> Unit)?, forceVisible: Boolean = false, content: @Composable () -> Unit,
) {
    val reference = state.reference
    NavigatorBar(reference, top = true, forceVisible = forceVisible) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(DragGripSpec.REFERENCE_TOP_BAR_HEIGHT_DP.dp)
                .background(RevoTheme.colors.panel.copy(alpha = .92f)),
        ) {
            val showTitle = maxWidth >= if (state.showNavigator) 340.dp else 265.dp
            val padding = if (maxWidth >= 180.dp) 10.dp else 2.dp
            Row(
                Modifier.fillMaxSize().padding(horizontal = padding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showTitle) Text(
                    stringResource(Res.string.reference_title), color = RevoTheme.colors.text,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 74.dp),
                )
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = if (state.showNavigator) Arrangement.Center else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) { content() }
                ActionIcon(
                    vectorResource(Res.drawable.ic_flip_horizontal), stringResource(Res.string.reference_flip_h),
                    selected = reference.flipped,
                ) { reference.flipped = !reference.flipped }
                ReferenceOptions(state, open)
            }
        }
    }
}

@Composable
private fun StudioReference(state: StudioState, open: () -> Unit) {
    val reference = state.reference
    val images = reference.images
    val layout = reference.layout
    val colors = RevoTheme.colors
    val focused = LocalWindowInfo.current.isWindowFocused
    val filter = rememberReferenceFilter(reference.grayscale)
    Box(Modifier.fillMaxSize().clipToBounds().background(colors.bg), contentAlignment = Alignment.Center) {
        if (images.isEmpty()) {
            RevoButton(open, enabled = !reference.loading) {
                Text(stringResource(if (reference.loading) Res.string.working else Res.string.reference_add_image))
            }
        } else key(layout) {
            Canvas(
                Modifier.fillMaxSize()
                    .pointerHoverIcon(if (reference.sample) PointerIcon.Crosshair else PointerIcon.Hand)
                    .referenceInput(state, navigator = false, enabled = focused),
            ) {
                drawReferenceImages(layout, reference.picture, reference.flipped, filter) { images[it].bitmap }
            }
            ReferenceLoupe(state)
        }
        ReferenceToolbar(state, open, forceVisible = images.isEmpty()) {
            if (images.isNotEmpty()) {
                ActionIcon(Icons.Rounded.FitScreen, stringResource(Res.string.fit_canvas)) {
                    reference.picture = referenceIdentity
                }
                ActionIcon(
                    vectorResource(Res.drawable.ic_picker), stringResource(Res.string.reference_sample),
                    selected = reference.sample,
                ) { reference.sample = !reference.sample }
            }
            ActionIcon(
                vectorResource(Res.drawable.ic_image), stringResource(Res.string.reference_album_title),
                enabled = !reference.loading, selected = images.isNotEmpty(), onClick = open,
            )
        }
    }
}

@Composable
fun rememberReferenceFilter(grayscale: Boolean): ColorFilter? = remember(grayscale) {
    if (grayscale) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null
}

@Composable
internal fun BoxScope.ReferenceLoupe(state: StudioState) {
    Canvas(Modifier.matchParentSize()) {
        val picked = state.reference.picked ?: return@Canvas
        drawColorLoupe(state.reference.samplePoint, state.color, picked, loupeStyle = state.sampling.loupe)
    }
}

internal fun referenceFit(w: Int, h: Int, docWidth: Int, docHeight: Int, navigator: Boolean) =
    CanvasFit.scale(w, h, docWidth, docHeight, toEdges = true)?.times(if (navigator) .95f else .92f)

internal inline fun DrawScope.drawReference(
    view: CanvasViewportTransform, flipped: Boolean, width: Int, height: Int, navigator: Boolean,
    draw: DrawScope.() -> Unit,
) {
    val fit = referenceFit(size.width.roundToInt(), size.height.roundToInt(), width, height, navigator) ?: return
    val scale = fit * view.zoom
    withTransform({
        translate(center.x + view.panX, center.y + view.panY)
        rotate(view.rotation, Offset.Zero)
        scale(if (flipped) -scale else scale, scale, Offset.Zero)
        translate(-width / 2f, -height / 2f)
    }, draw)
}
