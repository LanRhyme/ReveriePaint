// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.workspace.WorkspaceMode
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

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
    val visible = state.tool.selects && !state.quickShape.active
    val saved = state.savedSelections
    StudioToolPanel(
        state, { saved.panelOffset }, { saved.panelOffset = it }, visible, ToolPanelSlide.Selection,
    ) {
        val tool = if (visible) state.tool else state.lastTool
        val lasso = state.lasso
        if (lasso.count > 0 && onLasso != null) {
            PaintingSelectionDrawingBar(
                count = lasso.count, onUndo = { state.undoLassoPoint() }, onCancel = lasso::clear,
                canFinish = state.available(Command.FinishLasso),
                onFinish = { state.finishLasso(onLasso) },
                segments = tool == StudioTool.Lasso && lasso.mode == LassoSubMode.HYBRID,
                polygon = tool == StudioTool.SelectPolygon,
            )
        } else {
            val colorSelects = tool.colorSelects
            val vector = state.document.current?.targetsVector == true
            val hasClipboard = !vector || (state.document.canDrawVector && state.hasLayerRoom)
            PaintingSelectionPanel(
                options = if (colorSelects && state.selectionPropsOpen) state.selectionOptions else null,
                contiguous = tool == StudioTool.MagicWand,
                allowReference = true,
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
                    canErase = state.available(Command.EraseSelection),
                    onErase = { onCommand(Command.EraseSelection) },
                    onDeselect = { onCommand(Command.Deselect) },
                    allowSameLayerCopyCut = !vector,
                    onCopyOrCut = if (!hasClipboard) null else { cut, newLayer ->
                        if (state.document.selection == null) saved.selectionRequired()
                        else onCommand(when {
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
                    onLassoMode = if (tool == StudioTool.Lasso && onLasso != null) {
                        { lasso.mode = it }
                    } else null,
                )
            }
        }
    }
}

internal enum class ToolPanelSlide(val heightDivisor: Int, val exitMillis: Int) {
    Selection(1, 200), Picker(2, 180),
}

@Composable
internal fun StudioToolPanel(
    state: StudioState,
    position: () -> Offset,
    onOffset: (Offset) -> Unit,
    visible: Boolean = true,
    slide: ToolPanelSlide? = null,
    content: @Composable () -> Unit,
) {
    val motion = RevoTheme.motion
    val visibility = if (slide == null || motion == RevoMotion.Off) null else {
        remember { MutableTransitionState(visible) }.also { it.targetState = visible }
    }
    if (!visible && (visibility == null || visibility.isIdle)) return
    val style = state.style
    val bottom = remember(style) { style.floating.toolPanelBottomDp(style.mode == WorkspaceMode.FLOATING) }
    var origin by remember { mutableStateOf(Offset.Unspecified) }
    var host by remember { mutableStateOf(IntSize.Zero) }
    val opacity = state.appearance.panels.floatingOpacity
    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned {
            host = it.size
            origin = it.positionInRoot()
        }.padding(bottom = bottom.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // Measure at the actual canvas width before capturing an edge anchor for a restored offset.
        val placement = Modifier.widthIn(max = (maxWidth - 16.dp).coerceAtLeast(240.dp)).paintingToolPanelDrag(
            host.width.toFloat(), host.height.toFloat(), host.width >= host.height, origin, position(), onOffset,
        )
        val background = toolPanelGlass(LocalToolGlass.current, opacity)
        if (visibility == null || slide == null) {
            PaintingToolFloatPanel(placement, opacity, background = background, content = content)
        } else {
            // Keep the drag anchor outside the slide so animation never changes the saved position.
            val guard = if (visible) Modifier else Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
            AnimatedVisibility(
                visibleState = visibility, modifier = placement,
                enter = fadeIn(motion.enterSpring()) +
                    slideInVertically(motion.enterSpring()) { it / slide.heightDivisor },
                exit = fadeOut(motion.exitTween(slide.exitMillis)) +
                    slideOutVertically(motion.exitTween(slide.exitMillis)) { it / slide.heightDivisor },
            ) {
                // Follow the translated content. A guard outside placement misses a dragged panel on exit.
                PaintingToolFloatPanel(guard, opacity, background = background, content = content)
            }
        }
    }
}
