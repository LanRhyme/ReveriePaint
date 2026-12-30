// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.LayerComp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** A null result is pending. A delivered null image means that this comp could not be rendered. */
internal class CompPreview(val image: ImageBitmap?)

@Composable
internal fun rememberCompPreview(state: StudioState, comp: LayerComp, maxSide: Int): CompPreview? {
    val document = state.document
    val request = state.layerCompPreview
    var preview by remember(comp, document, maxSide, request) { mutableStateOf<CompPreview?>(null) }
    DisposableEffect(comp, document, maxSide, request) {
        var visible = true
        request?.invoke(comp, maxSide) { if (visible) preview = CompPreview(it) }
        onDispose { visible = false }
    }
    return preview
}

/** Only the visible page requests a detailed image. Paging never modifies the canvas. */
@Composable
internal fun CompPreviewPage(
    state: StudioState, index: Int, back: () -> Unit, show: (LayerComp) -> Unit, apply: (LayerComp) -> Unit,
) {
    val items = state.layerComps.items
    val comp = items[index]
    val colors = RevoTheme.colors
    val result = rememberCompPreview(state, comp, 1024)
    val previous = items.getOrNull(index - 1)
    val next = items.getOrNull(index + 1)
    val focus = remember { FocusRequester() }
    RevoDialogSurface(back, modifier = Modifier.padding(vertical = 16.dp), maxWidth = 880.dp) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(
            Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> previous?.let(show)
                    Key.DirectionRight -> next?.let(show)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.focusRequester(focus).focusable(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaintingLayerButton(
                    painterResource(Res.drawable.ic_arrow_left), stringResource(Res.string.common_back), onClick = back,
                )
                Text(
                    comp.name, Modifier.weight(1f), color = colors.text, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text("${index + 1} / ${items.size}", color = colors.subText, fontSize = 12.sp)
            }
            Box(
                Modifier.fillMaxWidth().weight(1f).background(colors.bg),
                contentAlignment = Alignment.Center,
            ) {
                val image = result?.image
                when {
                    result == null -> RevoCircularProgressIndicator(modifier = Modifier.size(24.dp))
                    image == null -> Text(stringResource(Res.string.comp_error), color = colors.error)
                    else -> Image(
                        image, null, Modifier.aspectRatio(image.width.toFloat() / image.height)
                            .background(rememberChecker()),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RevoIconButton(
                    stringResource(Res.string.comp_previous), { previous?.let(show) },
                    size = 36.dp, enabled = previous != null,
                ) { tint, size ->
                    Icon(painterResource(Res.drawable.ic_chevron), null, Modifier.size(size).rotate(180f), tint)
                }
                RevoTextButton(
                    onClick = { apply(comp) }, modifier = Modifier.weight(1f), primary = true,
                    enabled = result?.image != null && state.canUseLayerComps(),
                ) {
                    Text(stringResource(Res.string.common_apply))
                }
                RevoIconButton(
                    stringResource(Res.string.comp_next), { next?.let(show) },
                    size = 36.dp, enabled = next != null,
                ) { tint, size ->
                    Icon(painterResource(Res.drawable.ic_chevron), null, Modifier.size(size), tint)
                }
            }
        }
    }
}

@Composable
internal fun CompExportProgress(progress: Pair<Int, Int>, cancel: (() -> Unit)?) {
    var stopping by remember { mutableStateOf(false) }
    fun stop() {
        if (!stopping && cancel != null) {
            stopping = true
            cancel()
        }
    }
    RevoDialogSurface(onDismissRequest = ::stop, maxWidth = 360.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RevoCircularProgressIndicator(modifier = Modifier.size(24.dp))
            Text(
                stringResource(Res.string.comp_rendering, progress.first, progress.second),
                color = RevoTheme.colors.text,
            )
        }
        if (cancel != null) {
            RevoTextButton(onClick = ::stop, modifier = Modifier.align(Alignment.End), enabled = !stopping) {
                Text(stringResource(Res.string.common_cancel))
            }
        }
    }
}
