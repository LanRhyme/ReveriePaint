// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.floor

@Stable
class ReferenceState {
    var loading by mutableStateOf(false)
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    var fileName by mutableStateOf("")
        private set
    var sample by mutableStateOf(false)
    val viewport = StudioViewport()
    // Switching tabs must not move either the reference image or the document overview.
    internal var navigatorPan by mutableStateOf(Offset.Zero)
    internal var navigatorBarsCollapsed by mutableStateOf(false)
    private val position = FloatArray(2)
    private val pixel = IntArray(1)

    fun install(name: String, next: ImageBitmap?) {
        image = next
        fileName = name
        sample = false
        viewport.reset()
    }

    fun colorAt(x: Float, y: Float): Color? {
        val bitmap = image ?: return null
        viewport.screenToDoc(x, y, position)
        val col = floor(position[0]).toInt()
        val row = floor(position[1]).toInt()
        if (col !in 0 until bitmap.width || row !in 0 until bitmap.height) return null
        bitmap.readPixels(pixel, col, row, 1, 1)
        return if (pixel[0] ushr 24 == 0) null else Color(pixel[0])
    }
}

@Composable
fun StudioOverview(state: StudioState, tiles: TileRenderer, open: () -> Unit) {
    if (state.showNavigator) {
        Box(Modifier.fillMaxSize()) {
            StudioNavigator(state, tiles)
            NavigatorBar(state.reference, top = false) { OverviewTabs(state) }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { StudioReference(state, open) }
            OverviewTabs(state)
        }
    }
}

@Composable
private fun OverviewTabs(state: StudioState) {
    Box(Modifier.fillMaxWidth().padding(6.dp)) {
        RevoSegmentedBar(
            listOf(stringResource(Res.string.panel_reference), stringResource(Res.string.panel_navigator)),
            if (state.showNavigator) 1 else 0, { state.showNavigator = it == 1 },
        )
    }
}

@Composable
private fun StudioReference(state: StudioState, open: () -> Unit) {
    val reference = state.reference
    val viewport = reference.viewport
    val image = reference.image
    val colors = RevoTheme.colors
    val openText = stringResource(Res.string.reference_open)
    if (image == null) {
        Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
            RevoButton(open, enabled = !reference.loading) {
                Text(stringResource(if (reference.loading) Res.string.working else Res.string.reference_choose))
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(6.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionIcon(Icons.Rounded.FolderOpen, openText, enabled = !reference.loading, onClick = open)
            ActionIcon(Icons.Rounded.FitScreen, stringResource(Res.string.fit_canvas)) { viewport.fitCanvas() }
            ActionIcon(Icons.Rounded.Flip, stringResource(Res.string.mirror), selected = viewport.mirrored) {
                viewport.mirror()
            }
            ActionIcon(
                Icons.Rounded.Colorize, stringResource(Res.string.reference_sample), selected = reference.sample,
            ) { reference.sample = !reference.sample }
            ActionIcon(
                Icons.Rounded.DeleteOutline, stringResource(Res.string.reference_remove), enabled = !reference.loading,
            ) { reference.install("", null) }
            Text(reference.fileName, color = colors.subText, fontSize = 12.sp, maxLines = 1)
        }
        val cursor = if (reference.sample) PointerIcon.Crosshair else PointerIcon.Hand
        key(image) {
            Canvas(
                Modifier.fillMaxWidth().weight(1f).clipToBounds().background(colors.bg)
                    .onSizeChanged { viewport.resize(it.width, it.height, image.width, image.height) }
                    .pointerHoverIcon(cursor)
                    .pointerInput(reference) {
                        awaitPointerEventScope {
                            var picking = false
                            var active: PointerId? = null
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { active == null || it.id == active } ?: continue
                                val p = change.position
                                if (change.isConsumed || !p.isFinite) {
                                    active = null
                                    continue
                                }
                                if (event.type == PointerEventType.Scroll) {
                                    if (change.scrollDelta.y != 0f) viewport.zoom(change.scrollDelta.y < 0f, p.x, p.y)
                                    change.consume()
                                    continue
                                }
                                if (change.changedToDown()) {
                                    active = change.id
                                    picking = reference.sample || event.keyboardModifiers.isAltPressed ||
                                        event.buttons.isSecondaryPressed
                                }
                                if (active == null) continue
                                if (picking) {
                                    reference.colorAt(p.x, p.y)?.let { state.selectColor(it) }
                                } else if (!change.changedToDown()) {
                                    val delta = p - change.previousPosition
                                    viewport.pan(delta.x, delta.y)
                                }
                                if (change.changedToUp()) active = null
                                change.consume()
                            }
                        }
                    },
            ) {
                val scale = viewport.scale
                withTransform({
                    translate(center.x + viewport.view.panX, center.y + viewport.view.panY)
                    scale(if (viewport.mirrored) -scale else scale, scale, Offset.Zero)
                    translate(-image.width / 2f, -image.height / 2f)
                }) {
                    drawImage(image)
                }
            }
        }
        Text(
            stringResource(Res.string.reference_hint), color = colors.subText, fontSize = 11.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
