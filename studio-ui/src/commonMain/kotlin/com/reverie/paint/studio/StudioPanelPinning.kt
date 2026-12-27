// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

internal val DockItem.paintingPopup: PaintingPopup?
    get() = when (this) {
        DockItem.COLOR -> PaintingPopup.Color
        DockItem.LAYERS -> PaintingPopup.Layers
        DockItem.BRUSH -> PaintingPopup.Brush
        else -> null
    }

/** Room and origin refer to the panel including its rail clearance, in the same pixels as pointer deltas. */
private class PanelDrag {
    var room = IntSize.Zero
    var origin = IntOffset.Zero
    var offset by mutableStateOf(Offset.Zero)
    var preview by mutableStateOf<Offset?>(null)

    fun fit(value: Offset) = Offset(
        value.x.coerceIn(-origin.x.toFloat(), (room.width - origin.x).toFloat()),
        value.y.coerceIn(-origin.y.toFloat(), (room.height - origin.y).toFloat()),
    )
}

@Composable
internal fun MovablePaintingPanel(
    state: StudioState,
    panel: DockItem,
    pinned: Boolean,
    anchor: Alignment,
    size: Modifier,
    surface: Modifier,
    content: @Composable () -> Unit,
) {
    val drag = remember { PanelDrag() }
    val cancel: () -> Unit = remember(drag) {
        {
            drag.preview = null
            state.cancelPanelDrag = null
        }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (!focused && state.cancelPanelDrag === cancel) cancel()
    }
    DisposableEffect(drag) {
        onDispose { if (state.cancelPanelDrag === cancel) cancel() }
    }
    val placement = Modifier.layout { measurable, constraints ->
        val box = measurable.measure(constraints)
        val host = IntSize(constraints.maxWidth, constraints.maxHeight)
        drag.room = IntSize(host.width - box.width, host.height - box.height)
        drag.origin = anchor.align(IntSize(box.width, box.height), host, layoutDirection)
        layout(host.width, host.height) {
            val position = drag.origin + drag.fit(drag.preview ?: drag.offset).round()
            box.place(position.x, position.y)
        }
    }
    Column(
        // Unpinned panels sit above the outside-click shield. Pinned panels leave the canvas interactive.
        Modifier.zIndex(if (pinned) .5f else 2f).then(placement).then(size)
            .fadeDuringStroke(state, pinned).blockPainting(if (pinned) state.panelEvasion else null),
    ) {
        val colors = RevoTheme.colors
        val move = stringResource(Res.string.layout_move_panel)
        val toggle = stringResource(if (pinned) Res.string.layout_unpin_panel else Res.string.layout_pin_panel)
        val close = stringResource(Res.string.layout_close)
        Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxSize().semantics { contentDescription = move }
                    .pointerInput(drag) {
                        detectDragGestures(
                            onDragStart = {
                                state.cancelPanelDrag?.invoke()
                                state.cancelPanelDrag = cancel
                                drag.preview = drag.fit(drag.offset)
                            },
                            onDragCancel = { if (state.cancelPanelDrag === cancel) cancel() },
                            onDragEnd = {
                                if (state.cancelPanelDrag === cancel) {
                                    drag.preview?.let { drag.offset = it }
                                    cancel()
                                }
                            },
                        ) { change, delta ->
                            change.consume()
                            drag.preview?.let { drag.preview = drag.fit(it + delta) }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.fillMaxWidth(.32f).height(4.dp)
                        .background((if (pinned) colors.accent else colors.subText).copy(alpha = .75f), CircleShape),
                )
            }
            Row(Modifier.align(Alignment.CenterEnd).background(colors.panelHi, CircleShape)) {
                RevoIconButton(
                    toggle, {
                        if (pinned) drag.offset = Offset.Zero
                        state.togglePanelPin(panel)
                    },
                    selected = pinned, size = 26.dp, iconSize = 15.dp,
                    tint = if (pinned) colors.accent else colors.subText,
                ) { tint, icon -> Icon(Icons.Rounded.PushPin, null, Modifier.size(icon), tint) }
                if (pinned) {
                    RevoIconButton(
                        close, { state.showPanel(panel, false) }, size = 26.dp, iconSize = 15.dp, tint = colors.text,
                    ) { tint, icon -> Icon(Icons.Rounded.Close, null, Modifier.size(icon), tint) }
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f, fill = false).then(surface)) { content() }
    }
}
