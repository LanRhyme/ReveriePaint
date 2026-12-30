// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

sealed interface Resize {
    data class Image(val width: Int, val height: Int, val nearest: Boolean) : Resize
    data class Canvas(val width: Int, val height: Int, val x: Int, val y: Int) : Resize
}

@Stable
internal class ResizeOptions(
    private val originalWidth: Int,
    private val originalHeight: Int,
    val canvas: Boolean,
) {
    var width by mutableStateOf(originalWidth.toString())
        private set
    var height by mutableStateOf(originalHeight.toString())
        private set
    var proportional by mutableStateOf(!canvas)
        private set
    var horizontal by mutableIntStateOf(1)
    var vertical by mutableIntStateOf(1)
    var nearest by mutableStateOf(false)

    private fun scaled(value: String, from: Int, to: Int): String {
        val pixels = value.toIntOrNull() ?: return ""
        if (pixels <= 0 || from <= 0) return ""
        return (pixels.toDouble() * to / from).roundToInt().coerceAtLeast(1).toString()
    }

    fun changeWidth(value: String) {
        if (!numeric(value)) return
        width = value
        if (proportional) height = scaled(width, originalWidth, originalHeight)
    }

    fun changeHeight(value: String) {
        if (!numeric(value)) return
        height = value
        if (proportional) width = scaled(height, originalHeight, originalWidth)
    }

    private fun numeric(value: String) = value.length <= 9 && value.all { it in '0'..'9' }

    fun constrain(enabled: Boolean) {
        proportional = enabled
        if (enabled) height = scaled(width, originalWidth, originalHeight)
    }

    val changed get() = width.toIntOrNull() != originalWidth || height.toIntOrNull() != originalHeight
    val clips get() = canvas && ((width.toIntOrNull() ?: 0) < originalWidth ||
        (height.toIntOrNull() ?: 0) < originalHeight)

    fun plan(limits: RasterLimits, layers: Int): Resize? = plan(limits, layers, 0, null)

    fun plan(
        limits: RasterLimits, document: StudioDocument, selectionCount: Int, timeline: RasterTimeline?,
    ): Resize? {
        val planes = document.layers.size + document.layers.count { it.node.hasMask }
        return plan(limits, planes, selectionCount, timeline)
    }

    private fun plan(limits: RasterLimits, planes: Int, selectionCount: Int, timeline: RasterTimeline?): Resize? {
        val w = width.toIntOrNull() ?: return null
        val h = height.toIntOrNull() ?: return null
        if (!limits.fitsDocument(w, h, planes, selectionCount, timeline)) return null
        if (!canvas) return Resize.Image(w, h, nearest)
        return Resize.Canvas(w, h, (w - originalWidth) * horizontal / 2, (h - originalHeight) * vertical / 2)
    }
}

@Composable
fun ResizeDialog(
    document: StudioDocument,
    canvas: Boolean,
    limits: RasterLimits,
    dismiss: () -> Unit,
    confirm: (Resize) -> Unit,
) = ResizeDialogContent(document, canvas, limits, 0, null, dismiss, confirm)

@Composable
fun ResizeDialog(
    state: StudioState, canvas: Boolean, limits: RasterLimits, dismiss: () -> Unit, confirm: (Resize) -> Unit,
) = ResizeDialogContent(
    state.document, canvas, limits, state.savedSelections.items.size, state.animation.timeline, dismiss, confirm,
)

@Composable
private fun ResizeDialogContent(
    document: StudioDocument, canvas: Boolean, limits: RasterLimits,
    selectionCount: Int, timeline: RasterTimeline?, dismiss: () -> Unit, confirm: (Resize) -> Unit,
) {
    val options = remember(document.width, document.height, canvas) {
        ResizeOptions(document.width, document.height, canvas)
    }
    val plan = options.plan(limits, document, selectionCount, timeline)
    val colors = RevoTheme.colors
    RevoDialogSurface(dismiss, maxWidth = 460.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(if (canvas) Res.string.resize_canvas else Res.string.resize_image),
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.text,
            )
            Text(
                stringResource(Res.string.resize_original, document.width, document.height),
                color = colors.subText, fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val width = stringResource(Res.string.width)
                val height = stringResource(Res.string.height)
                RevoTextInput(options.width, options::changeWidth, width, Modifier.weight(1f), label = "$width (px)")
                RevoTextInput(options.height, options::changeHeight,
                    height, Modifier.weight(1f), label = "$height (px)")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RevoCheckbox(options.proportional, options::constrain)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.keep_proportions), color = colors.text)
            }
            if (canvas) {
                Text(stringResource(Res.string.canvas_anchor), color = colors.text)
                RevoSegmentedBar(
                    listOf(Res.string.anchor_left, Res.string.anchor_center, Res.string.anchor_right)
                        .map { stringResource(it) },
                    options.horizontal, { options.horizontal = it },
                )
                RevoSegmentedBar(
                    listOf(Res.string.anchor_top, Res.string.anchor_middle, Res.string.anchor_bottom)
                        .map { stringResource(it) },
                    options.vertical, { options.vertical = it },
                )
            } else {
                RevoSegmentedBar(
                    listOf(stringResource(Res.string.resize_smooth), stringResource(Res.string.resize_nearest)),
                    if (options.nearest) 1 else 0, { options.nearest = it == 1 },
                )
            }
            val hint = when {
                plan == null -> Res.string.resize_limit
                options.clips -> Res.string.canvas_shrink
                canvas -> Res.string.canvas_extend
                else -> Res.string.resize_hint
            }
            Text(stringResource(hint), color = colors.subText, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton({ plan?.let(confirm) }, enabled = options.changed && plan != null) {
                    Text(stringResource(Res.string.confirm))
                }
            }
        }
    }
}
