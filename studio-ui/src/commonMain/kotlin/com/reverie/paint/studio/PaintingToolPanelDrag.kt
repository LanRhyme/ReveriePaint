// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor

/** The host is the painting surface, which may be inset by docked panels on desktop. */
@Composable
fun Modifier.paintingToolPanelDrag(
    hostWidth: Float,
    hostHeight: Float,
    landscape: Boolean,
    originInRoot: Offset = Offset.Zero,
    initialOffset: Offset = Offset.Zero,
    onOffset: (Offset) -> Unit = {},
): Modifier {
    val hostW by rememberUpdatedState(hostWidth)
    val hostH by rememberUpdatedState(hostHeight)
    val origin by rememberUpdatedState(originInRoot)
    val publish by rememberUpdatedState(onOffset)
    val keep = with(LocalDensity.current) { 48.dp.toPx() }
    val focused = LocalWindowInfo.current.isWindowFocused
    val out = remember { WindowOrigin() }
    var delta by remember { mutableStateOf(initialOffset) }
    var panelSize by remember { mutableStateOf(IntSize.Zero) }
    var restInRoot by remember { mutableStateOf(Offset.Unspecified) }
    var dragging by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<FloatingEdgeAnchor?>(null) }
    val ready = restInRoot.isSpecified && originInRoot.isSpecified
    val rest = if (ready) restInRoot - originInRoot else Offset.Zero

    fun place(next: Offset) {
        delta = next
        publish(next)
    }

    fun rememberEdge() {
        dragging = false
        if (!restInRoot.isSpecified || !origin.isSpecified) return
        val pos = restInRoot - origin + delta
        anchor = captureEdgeAnchor(pos.x, pos.y, panelSize.width.toFloat(), panelSize.height.toFloat(), hostW, hostH)
    }

    // A previous tool session may have used a larger canvas. Re-clamp its saved offset on first layout.
    LaunchedEffect(ready, panelSize, hostWidth, hostHeight) {
        if (ready && !dragging && anchor == null && delta != Offset.Zero) rememberEdge()
    }
    FloatingEdgeAnchorRebaseEffect(
        enabled = true, isDragging = dragging, anchor = anchor, hostW = hostWidth, hostH = hostHeight,
        isLandscape = landscape, restX = rest.x, restY = rest.y, hasRestOrigin = ready,
        panelW = panelSize.width.toFloat(), panelH = panelSize.height.toFloat(),
        keepInsidePx = keep, currentOffset = delta, out = out, onApplyOffset = ::place,
    )
    return offset { delta.round() }
        .onSizeChanged { panelSize = it }
        .onGloballyPositioned { restInRoot = computeFloatingRestOrigin(it.positionInRoot(), delta) }
        .pointerInput(focused, keep) {
            if (!focused) return@pointerInput
            detectDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = ::rememberEdge,
                onDragCancel = ::rememberEdge,
            ) { change, drag ->
                if (!restInRoot.isSpecified || !origin.isSpecified) return@detectDragGestures
                change.consume()
                val base = restInRoot - origin
                place(clampFloatingDragOffset(
                    base.x, base.y, delta, drag, hostW, hostH, panelSize.width.toFloat(), panelSize.height.toFloat(),
                    keepInsidePx = keep, out = out,
                ))
            }
        }
}
