// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.workspace.WorkspaceMode
import kotlin.math.roundToInt

/** Reserve the same bottom rail stack on both hosts, outside the optional timeline. */
fun FloatingUiConfig.toolPanelBottomDp(floating: Boolean = enabled): Int {
    if (!floating) return 24
    val bars = listOf(topBarPosition, toolRailPosition, sliderRailPosition).count { it.edge == PanelEdge.BOTTOM }
    return if (bars == 0) 24 else marginDp + 48 * bars
}

@Composable
internal fun StudioSelectionPanel(
    state: StudioState,
    onCommand: (Command) -> Unit,
    onLasso: ((IntArray, StudioDocument) -> Unit)?,
    savedEnabled: Boolean,
    onSelectionModifiers: ((SelectionOptions) -> Unit)? = null,
) {
    val style = state.style
    val bottom = remember(style) { style.floating.toolPanelBottomDp(style.mode == WorkspaceMode.FLOATING) }
    val lasso = state.lasso
    val hasSelection = state.document.selection != null
    val saved = state.savedSelections
    var size by remember { mutableStateOf(IntSize.Zero) }
    var host by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier.fillMaxSize().padding(bottom = bottom.dp).onSizeChanged { host = it },
        contentAlignment = Alignment.BottomCenter,
    ) {
        fun clamp(offset: Offset): Offset {
            val dx = ((host.width - size.width) / 2f).coerceAtLeast(0f)
            val dy = (host.height - size.height).coerceAtLeast(0).toFloat()
            return Offset(offset.x.coerceIn(-dx, dx), offset.y.coerceIn(-dy, 0f))
        }
        if (state.tool.colorSelects) {
            val top = remember(style) { style.floating.toolPanelTopPadding(style.mode == WorkspaceMode.FLOATING) }
            PaintingToleranceHud(
                visible = state.toleranceDrag.visible, value = state.selectionOptions.tolerance,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = top),
            )
        }
        PaintingToolFloatPanel(
            modifier = Modifier.widthIn(max = maxPanelWidth(host))
                .offset { clamp(saved.panelOffset).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .onSizeChanged { size = it }
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        saved.panelOffset = clamp(clamp(saved.panelOffset) + drag)
                    }
                },
            opacity = state.appearance.panels.floatingOpacity,
        ) {
            if (lasso.count > 0 && onLasso != null) {
                PaintingSelectionDrawingBar(
                    count = lasso.count, onUndo = lasso::undo, onCancel = lasso::clear,
                    canFinish = lasso.canFinish && !lasso.drawing,
                    onFinish = { lasso.finish(state.document, onLasso) },
                    segments = state.tool == StudioTool.Lasso && lasso.mode == LassoSubMode.HYBRID,
                    polygon = state.tool == StudioTool.SelectPolygon,
                )
            } else {
                val colorSelects = state.tool.colorSelects
                PaintingSelectionPanel(
                    options = if (colorSelects && state.selectionPropsOpen) state.selectionOptions else null,
                    contiguous = state.tool == StudioTool.MagicWand,
                    allowReference = false,
                    onTolerance = { state.selectionOptions = state.selectionOptions.copy(tolerance = it) },
                    onSample = { state.selectionOptions = state.selectionOptions.copy(sampleLayers = it) },
                    onGap = { state.selectionOptions = state.selectionOptions.copy(closeGap = it) },
                    onFeather = { state.selectionOptions = state.selectionOptions.copy(feather = it) },
                    onExpand = { state.selectionOptions = state.selectionOptions.copy(expand = it) },
                    onSmooth = { state.selectionOptions = state.selectionOptions.copy(smooth = it) },
                    onApply = onSelectionModifiers?.let { apply -> { apply(state.selectionOptions) } },
                ) {
                    PaintingSelectionToolbar(
                        mode = state.selectionMode,
                        onMode = { state.selectionMode = it },
                        onInvert = { onCommand(Command.InvertSelection) },
                        canErase = hasSelection && state.available(Command.Clear),
                        onErase = { if (state.document.selection != null) onCommand(Command.Clear) },
                        onDeselect = { onCommand(Command.Deselect) },
                        onCopyOrCut = { cut, newLayer ->
                            onCommand(when {
                                cut && newLayer -> Command.CutSelectionNew
                                cut -> Command.CutSelectionHere
                                newLayer -> Command.CopySelectionNew
                                else -> Command.CopySelectionHere
                            })
                        },
                        onSave = if (savedEnabled) ({ saved.open = !saved.open }) else null,
                        saveOpen = saved.open,
                        propsOpen = state.selectionPropsOpen,
                        onToggleProps = if (colorSelects) {
                            { state.selectionPropsOpen = !state.selectionPropsOpen }
                        } else null,
                        lassoMode = lasso.mode,
                        onLassoMode = if (state.tool == StudioTool.Lasso && onLasso != null) {
                            { lasso.mode = it }
                        } else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun maxPanelWidth(host: IntSize) = with(androidx.compose.ui.platform.LocalDensity.current) {
    (host.width.toDp() - 16.dp).coerceAtLeast(240.dp)
}
