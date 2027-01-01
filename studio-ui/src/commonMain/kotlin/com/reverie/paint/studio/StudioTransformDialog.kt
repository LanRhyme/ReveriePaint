// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toIntSize
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun StudioTransformDialog(
    state: StudioState,
    preview: ImageBitmap?,
    requestPreview: (StudioTransform) -> Unit,
    apply: (StudioTransform) -> Unit,
    dismiss: () -> Unit,
    source: CanvasArea = state.document.transformSource,
) {
    TransformDetailsDialog(state, preview, requestPreview, apply, dismiss, source, null)
}

@Composable
internal fun TransformDetailsDialog(
    state: StudioState,
    preview: ImageBitmap?,
    requestPreview: (StudioTransform) -> Unit,
    apply: (StudioTransform) -> Unit,
    dismiss: () -> Unit,
    source: CanvasArea,
    initial: TransformDraft?,
) {
    val document = state.document
    val draft = remember(state, document.width, document.height, document.current?.id, source, initial) {
        TransformDraft(initial)
    }
    val transform = draft.value
    val intersects = transform.intersects(document, source)
    val grid = state.guides.config.takeIf { it.mode == GuideMode.GRID_2D }
    val request by rememberUpdatedState(requestPreview)
    // A published image must never request another preview or invalidate the active gesture.
    LaunchedEffect(draft, transform) {
        if (document.width > 0 && document.height > 0) request(transform)
    }
    DisposableEffect(state) {
        state.editingText = true
        onDispose { state.editingText = false }
    }
    val colors = RevoTheme.colors
    RevoDialogSurface(dismiss, maxWidth = 892.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(Icons.Rounded.Close, stringResource(Res.string.cancel), onClick = dismiss)
            Text(
                stringResource(Res.string.transform_title), Modifier.weight(1f).padding(start = 4.dp),
                fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = colors.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            PaintingRailIcon(
                painterResource(Res.drawable.ic_undo), stringResource(Res.string.undo), draft::undo,
                enabled = draft.canUndo,
            )
            ActionIcon(Icons.Rounded.Restore, stringResource(Res.string.transform_reset), onClick = draft::reset)
            Spacer(Modifier.width(4.dp))
            RevoTextButton(
                { apply(transform) }, primary = true,
                enabled = !state.busy && state.transformTargets().isNotEmpty() && draft.valid && intersects,
            ) { Text(stringResource(Res.string.transform_apply)) }
        }
        Spacer(Modifier.height(12.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            val height = maxHeight.coerceAtMost(446.dp)
            if (maxWidth >= 584.dp) {
                Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    TransformPreview(document, draft, preview, grid, Modifier.weight(1.28f).fillMaxHeight(), source)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        TransformControls(document, draft, grid != null, source)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    val previewHeight = height.coerceIn(84.dp, 228.dp)
                    TransformPreview(document, draft, preview, grid, Modifier.fillMaxWidth().height(previewHeight), source)
                    Spacer(Modifier.height(12.dp))
                    TransformControls(document, draft, grid != null, source)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val status = when {
            !draft.valid -> Res.string.transform_invalid
            !intersects -> Res.string.transform_outside
            else -> Res.string.transform_clip
        }
        Text(
            stringResource(status), fontSize = 12.sp, lineHeight = 16.sp,
            color = if (draft.valid && intersects) colors.subText else colors.error,
            // Reserve both lines to keep the projection still when dragging across a canvas edge.
            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TransformControls(document: StudioDocument, draft: TransformDraft, grid: Boolean, source: CanvasArea) {
    val colors = RevoTheme.colors
    var showNudge by remember(draft) { mutableStateOf(false) }
    val selection = document.selection != null
    val target = if (selection) Res.string.transform_selection else Res.string.transform_layer
    val value = draft.value
    @Composable
    fun RowScope.Input(field: TransformField, resource: StringResource) {
        val label = stringResource(resource)
        RevoTextInput(
            draft.display(field), { draft.edit(field, it) }, label,
            Modifier.weight(1f).semantics { contentDescription = label },
            label = label, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
    }
    val space = Arrangement.spacedBy(8.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = space) {
        Text(
            stringResource(target, source.width, source.height), fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, color = colors.text,
        )
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Input(TransformField.X, Res.string.transform_x)
            Input(TransformField.Y, Res.string.transform_y)
            PaintingTransformNudgeToggle(showNudge, compact = true) { showNudge = !showNudge }
        }
        if (showNudge) {
            PaintingTransformNudge(
                onPressStart = draft::beginGesture, onNudge = draft::nudge,
                onPressEnd = { draft.endGesture() }, modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        Row(horizontalArrangement = space) {
            Input(TransformField.ScaleX, Res.string.transform_scale_x)
            Input(TransformField.ScaleY, Res.string.transform_scale_y)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TransformToggle(
                Res.string.keep_proportions, draft.locked, Modifier.weight(1f), draft::constrain,
            )
            ActionIcon(Icons.Rounded.SwapHoriz, stringResource(Res.string.transform_flip_x)) {
                draft.update(value.copy(scaleX = -value.scaleX))
            }
            ActionIcon(Icons.Rounded.SwapVert, stringResource(Res.string.transform_flip_y)) {
                draft.update(value.copy(scaleY = -value.scaleY))
            }
        }
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Input(TransformField.Rotation, Res.string.transform_rotation)
            ActionIcon(Icons.Rounded.Rotate90DegreesCcw, stringResource(Res.string.transform_ccw)) {
                draft.update(value.copy(rotation = wrappedRotation(value.rotation - 90f)))
            }
            ActionIcon(Icons.Rounded.Rotate90DegreesCw, stringResource(Res.string.transform_cw)) {
                draft.update(value.copy(rotation = wrappedRotation(value.rotation + 90f)))
            }
            val halfTurn = stringResource(Res.string.transform_rotate_180)
            RevoTooltip(halfTurn, placement = RevoTooltipPlacement.Above) {
                PaintingRailIcon(
                    painterResource(Res.drawable.ic_refresh), halfTurn,
                    { draft.update(value.copy(rotation = wrappedRotation(value.rotation + 180f))) },
                )
            }
        }
        TransformToggle(if (grid) Res.string.transform_grid else Res.string.transform_snap, draft.snap) {
            draft.snap = it
        }
        Text(stringResource(Res.string.transform_hint), fontSize = 12.sp, lineHeight = 16.sp, color = colors.subText)
        if (selection) {
            Text(
                stringResource(Res.string.transform_bounds), fontSize = 12.sp,
                lineHeight = 16.sp, color = colors.subText,
            )
        }
        // Keep the last control reachable at the end of a short viewport even when both hints wrap.
        RevoSegmentedBar(
            listOf(stringResource(Res.string.resize_smooth), stringResource(Res.string.resize_nearest)),
            if (value.nearest) 1 else 0, { draft.update(value.copy(nearest = it == 1)) },
        )
    }
}

@Composable
private fun TransformToggle(
    title: StringResource, checked: Boolean, modifier: Modifier = Modifier, change: (Boolean) -> Unit,
) {
    Row(
        modifier.heightIn(min = 32.dp).toggleable(checked, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoCheckbox(checked, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(title), fontSize = 13.sp, color = RevoTheme.colors.text)
    }
}

@Composable
internal fun TransformPreview(
    document: StudioDocument,
    draft: TransformDraft,
    preview: ImageBitmap?,
    grid: DrawingGuideConfig?,
    modifier: Modifier,
    source: CanvasArea = document.transformSource,
) {
    val width = document.width
    val height = document.height
    val enabled = LocalWindowInfo.current.isWindowFocused && width > 0 && height > 0
    val label = stringResource(Res.string.transform_preview)
    val colors = RevoTheme.colors
    val checker = rememberChecker()
    val contrast = rememberFrameContrast()
    var active by remember(draft) { mutableIntStateOf(-1) }
    Box(
        modifier.clip(RevoTheme.current.smoothCardShape).background(colors.panelHi)
            .semantics { contentDescription = label }
            .pointerHoverIcon(PointerIcon.Hand)
            .transformGestures(draft, grid, enabled, source, width, height) { active = it },
        contentAlignment = Alignment.Center,
    ) {
        if (width <= 0 || height <= 0) return@Box
        Canvas(Modifier.matchParentSize()) {
            if (size.minDimension <= 0f) return@Canvas
            val frame = TransformFrame(width, height, source, draft.value, size.toIntSize(), density, active)
            val rect = frame.canvas
            contrast.draw(this, frame, active) {
                drawRect(colors.panelHi)
                drawRect(checker, rect.topLeft, rect.size)
                if (preview != null && preview.width > 0 && preview.height > 0) {
                    withTransform({
                        translate(rect.left, rect.top)
                        scale(rect.width / preview.width, rect.height / preview.height, Offset.Zero)
                    }) {
                        val quality = if (draft.value.nearest) FilterQuality.None else FilterQuality.Low
                        drawImage(preview, filterQuality = quality)
                    }
                }
            }
            drawTransformHandles(frame, active, colors.accent)
        }
        if (preview == null) RevoCircularProgressIndicator(modifier = Modifier.size(24.dp))
    }
}


internal fun Modifier.transformGestures(
    draft: TransformDraft, grid: DrawingGuideConfig?, enabled: Boolean, source: CanvasArea,
    width: Int, height: Int, viewport: StudioViewport? = null, wheelPercent: Int = 100,
    puppetPreview: () -> StudioPuppetPreview? = { null }, input: StudioTransformInput? = null,
    onHandle: (Int) -> Unit,
): Modifier = pointerInput(draft, grid, enabled, source, viewport, width, height, wheelPercent, input) {
    if (!enabled) return@pointerInput
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (viewport != null && event.type == PointerEventType.Scroll) {
                val change = event.changes.firstOrNull() ?: continue
                val pos = change.position
                viewport.scroll(change.scrollDelta.y, wheelPercent, pos.x, pos.y)
                change.consume()
                continue
            }
            if (viewport != null && event.type == PointerEventType.Press && event.buttons.isTertiaryPressed) {
                val down = event.changes.firstOrNull { it.changedToDown() } ?: continue
                down.consume()
                while (true) {
                    val p = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val delta = p.positionChange()
                    viewport.pan(delta.x, delta.y)
                    p.consume()
                    if (!p.pressed) break
                }
                continue
            }
            if (!draft.valid || event.type != PointerEventType.Press) continue
            val down = event.changes.firstOrNull { it.changedToDown() } ?: continue
            if (down.type == PointerType.Mouse && !event.buttons.isPrimaryPressed) continue
            val start = down.position
            if (!start.isFinite) continue
            val initial = draft.value
            val area = size
            val frame = if (viewport == null) TransformFrame(width, height, source, initial, area, density)
            else CanvasTransformFrame(viewport, source, initial, area, density)
            down.consume()
            val pin = initial.puppet?.let {
                PuppetGesture.begin(
                    it, draft.selectedPin, puppetPreview(), frame.toDocument(start), density / maxOf(.01f, frame.fit),
                )
            }
            if (initial.puppet != null) {
                draft.startPinGesture(pin)
                if (pin == null) continue
            } else {
                draft.beginGesture()
            }
            val handle = if (pin == null) frame.hit(start) else TransformFrame.Handle.Move
            val uniform = if (viewport == null) draft.locked else draft.mode == TransformMode.STANDARD
            onHandle(pin?.index ?: frame.activeIndex(handle))
            var last = draft.value
            var released = false
            val drag = input?.let { frame.beginFrameDrag(handle, start, grid, it.copyOnly) }
            try {
                if (input != null && drag != null) input.begin(frame, drag, event.keyboardModifiers)
                while (true) {
                    val next = awaitPointerEvent()
                    if (pin != null && next.changes.any { it.id != down.id && it.pressed }) break
                    val p = next.changes.firstOrNull { it.id == down.id } ?: break
                    val expected = input?.published ?: last
                    if (p.isConsumed || !p.position.isFinite || area != size || expected != draft.value) break
                    p.consume()
                    val snap = draft.snap || next.keyboardModifiers.isShiftPressed
                    if (input != null && drag != null) {
                        input.move(p.position, next.keyboardModifiers)
                    } else {
                        last = if (pin == null) frame.drag(handle, start, p.position, uniform, snap, grid)
                        else initial.copy(puppet = pin.drag(frame.toDocument(p.position)))
                        draft.update(last)
                    }
                    if (!p.pressed) {
                        released = true
                        break
                    }
                }
            } finally {
                val expected = input?.published ?: last
                input?.finish()
                onHandle(-1)
                draft.endGesture(cancelled = !released && expected == draft.value)
            }
        }
    }
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTransformHandles(
    frame: TransformFrame, active: Int, accent: Color,
) {
    if (frame.perspective || frame.mesh != null) drawTransformPointHandles(frame, active, accent)
    else drawPaintingTransformControls(frame.controls, active, accent)
}
