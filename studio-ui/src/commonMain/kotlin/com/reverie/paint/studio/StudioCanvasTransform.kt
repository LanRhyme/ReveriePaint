// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.TransformMode
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTheme

/** One draft per settled operation. A preview update must never replace the active gesture. */
class StudioCanvasTransform(
    val source: CanvasArea,
    preview: () -> ImageBitmap?,
    val requestPreview: (StudioTransform) -> Unit,
    val apply: (StudioTransform) -> Unit,
    val dismiss: () -> Unit,
    val allowAdvanced: Boolean = true,
    val clipboard: Boolean = false,
    val puppetPreview: () -> StudioPuppetPreview? = { null },
) : StudioCanvasEdit(preview) {
    internal val draft = TransformDraft()
    internal val input = StudioTransformInput(draft, copyOnly = !allowAdvanced)
    internal var details by mutableStateOf(false)
    internal var values by mutableStateOf(false)
    internal var activeHandle by mutableIntStateOf(-1)

    internal fun canApply(state: StudioState): Boolean {
        val value = draft.value
        if (activeHandle >= 0 || !state.available(Command.Transform) || !draft.valid ||
            (!allowAdvanced && !value.affine) || !value.intersects(state.document, source)
        ) return false
        val puppet = value.puppet ?: return true
        val solved = puppetPreview() ?: return false
        return solved.plan == puppet && solved.hasMesh
    }

    fun key(state: StudioState, event: KeyEvent): Boolean {
        if (details || values || state.toolPopupOpen) return false
        if (input.key(event)) return true
        if (event.type != KeyEventType.KeyDown) return true
        if (event.key == Key.Escape) {
            dismiss()
            return true
        }
        if (activeHandle >= 0 || event.isAltPressed || event.isMetaPressed) return true
        val step = if (event.isShiftPressed) 10f else 1f
        when {
            event.isCtrlPressed -> if (event.key == Key.Z && !event.isShiftPressed) draft.undo()
            event.key == Key.Enter || event.key == Key.NumPadEnter -> if (canApply(state)) apply(draft.value)
            event.key == Key.Delete || event.key == Key.Backspace -> draft.deletePin()
            event.key == Key.DirectionLeft -> draft.nudge(-step, 0f)
            event.key == Key.DirectionRight -> draft.nudge(step, 0f)
            event.key == Key.DirectionUp -> draft.nudge(0f, -step)
            event.key == Key.DirectionDown -> draft.nudge(0f, step)
        }
        return true
    }
}

@Composable
internal fun CanvasTransformOverlay(
    state: StudioState,
    editor: StudioCanvasTransform,
    modifier: Modifier = Modifier,
) {
    val draft = editor.draft
    val document = state.document
    val grid = state.guides.config.takeIf { it.mode == GuideMode.GRID_2D }
    val focused = LocalWindowInfo.current.isWindowFocused
    val enabled = focused && !editor.details && !editor.values && !state.busy
    DisposableEffect(editor, enabled) {
        onDispose { editor.input.clearKeys() }
    }
    val label = stringResource(Res.string.transform_preview)
    val accent = RevoTheme.colors.accent
    val viewport = state.viewport
    val style = state.style
    val bottom = remember(style) { style.floating.toolPanelBottomDp(style.mode == WorkspaceMode.FLOATING) }
    if (editor.values) {
        val close = { editor.values = false }
        RevoDialogSurface(onDismissRequest = close, maxWidth = 360.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PaintingTransformValues(
                    draft.value.pose(editor.source), draft.mode == TransformMode.STANDARD, 32768f, close,
                    canApply = { next ->
                        val plan = draft.value.placed(next)
                        plan.valid && plan.destination(editor.source)?.valid != false
                    },
                ) { next, locked ->
                    draft.applyPose(next, locked)
                    close()
                }
            }
        }
    }
    if (editor.details) {
        TransformDetailsDialog(
            state, editor.preview(), editor.requestPreview, editor.apply, { editor.details = false }, editor.source, draft,
        )
    } else {
        // A reference-only gesture changes the handles, never the pixels sent to the worker.
        val value = draft.value
        val plan = if (value.shape.pivot == null) value else value.copy(shape = value.shape.copy(pivot = null))
        LaunchedEffect(editor, plan) { editor.requestPreview(plan) }
    }
    val solution = if (draft.value.puppet != null) editor.puppetPreview() else null
    if (solution != null && solution.plan == draft.value.puppet && !solution.hasMesh) {
        LaunchedEffect(editor, solution.plan.density) {
            state.actions.show(Res.string.recent_unavailable, Res.drawable.ic_tf_puppet)
        }
    }
    val wire = remember { Path() }
    var origin by remember { mutableStateOf(Offset.Unspecified) }
    Box(
        modifier.fillMaxSize().clipToBounds().onGloballyPositioned { origin = it.positionInRoot() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Canvas(
            Modifier.matchParentSize().semantics { contentDescription = label }
                .pointerHoverIcon(PointerIcon.Hand)
                .transformGestures(
                    draft, grid, enabled, editor.source, document.width, document.height,
                    viewport, state.appearance.gestures.wheelPercent, editor.puppetPreview, editor.input,
                ) { editor.activeHandle = it },
        ) {
            if (size.minDimension <= 0f || viewport.width <= 0 || viewport.height <= 0) return@Canvas
            val frame = CanvasTransformFrame(
                viewport, editor.source, draft.value, size.toIntSize(), density, editor.activeHandle,
            )
            val puppet = draft.value.puppet
            if (puppet != null) {
                if (draft.showPuppetMesh && solution != null && solution.plan.density == puppet.density) {
                    drawPuppetWire(frame, solution, wire)
                }
                drawPuppetPins(frame, puppet, draft.selectedPin, accent)
            } else {
                drawTransformHandles(frame, editor.activeHandle, accent)
            }
        }
        StudioTransformPanel(
            draft, editor.source, editor.allowAdvanced, editor.canApply(state),
            { editor.details = true }, { editor.values = true }, editor.input, editor.dismiss,
            { if (editor.canApply(state)) editor.apply(draft.value) },
            Modifier.padding(horizontal = 8.dp).padding(bottom = bottom.dp),
            opacity = state.appearance.panels.floatingOpacity,
            panelModifier = Modifier.paintingToolPanelDrag(
                viewport.width.toFloat(), viewport.height.toFloat(), viewport.width >= viewport.height, origin,
            ),
        )
    }
}
