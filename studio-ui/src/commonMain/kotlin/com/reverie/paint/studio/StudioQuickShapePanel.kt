// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.QuickShapeConversions
import com.reverie.paint.model.QuickShapeEditHint
import com.reverie.paint.model.QuickShapeGeometry
import com.reverie.paint.model.QuickShapeHold
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeType
import com.reverie.paint.model.quickShapeEditCapabilities
import com.reverie.paint.studio.resources.*
import kotlin.math.PI
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/** Match the Android editor's handles, without painting a second copy of the native brush stroke. */
internal fun DrawScope.drawQuickShapeHandles(state: StudioState, accent: Color) {
    val draft = state.quickShape
    if (draft.stage != ShapeStage.Editing) return
    val shape = draft.shape ?: return
    val box = draft.options.boxHandles
    val rotation = QuickShapeGeometry.rotationHandle(shape, box)
    val stroke = Stroke(1.5.dp.toPx())
    val background = if (state.dark) Color.Black else Color.White
    QuickShapeGeometry.handles(shape, box).forEachIndexed { index, handle ->
        val screen = state.viewport.docToScreen(Offset(handle.x, handle.y))
        drawCircle(background.copy(alpha = .75f), 7.dp.toPx(), screen)
        drawCircle(accent.copy(alpha = .85f), 7.dp.toPx(), screen, style = stroke)
        if (index == rotation) drawCircle(accent, 3.dp.toPx(), screen)
    }
}

private fun QuickShapeType.nameResource() = when (this) {
    QuickShapeType.NONE -> null
    QuickShapeType.LINE -> Res.string.quick_shape_line
    QuickShapeType.ARC -> Res.string.quick_shape_arc
    QuickShapeType.CIRCLE -> Res.string.quick_shape_circle
    QuickShapeType.ELLIPSE -> Res.string.quick_shape_ellipse
    QuickShapeType.RECTANGLE -> Res.string.quick_shape_rectangle
    QuickShapeType.TRIANGLE -> Res.string.quick_shape_triangle
    QuickShapeType.CONTOUR -> Res.string.quick_shape_contour
    QuickShapeType.QUADRILATERAL -> Res.string.quick_shape_quad
    QuickShapeType.CURVE -> Res.string.quick_shape_curve
}

private fun QuickShapeEditHint.hintResource() = when (this) {
    QuickShapeEditHint.LINE -> Res.string.quick_shape_hint_line
    QuickShapeEditHint.TRIANGLE -> Res.string.quick_shape_hint_triangle
    QuickShapeEditHint.CIRCLE -> Res.string.quick_shape_hint_circle
    QuickShapeEditHint.ELLIPSE -> Res.string.quick_shape_hint_ellipse
    QuickShapeEditHint.CONTOUR -> Res.string.quick_shape_hint_contour
    QuickShapeEditHint.QUAD -> Res.string.quick_shape_hint_quad
    QuickShapeEditHint.CURVE -> Res.string.quick_shape_curve_edit_hint
    QuickShapeEditHint.ARC -> Res.string.quick_shape_arc_edit_hint
    QuickShapeEditHint.BOX -> Res.string.quick_shape_box_edit_hint
    QuickShapeEditHint.GENERIC -> Res.string.quick_shape_hint_generic
}

@Composable
internal fun BoxScope.StudioQuickShapePanel(state: StudioState) {
    val draft = state.quickShape
    val shape = draft.shape ?: return
    val name = stringResource(shape.type.nameResource() ?: return)
    var position by remember { mutableStateOf(Offset.Zero) }
    var expanded by remember { mutableStateOf(false) }
    val editing = draft.stage == ShapeStage.Editing
    val colors = RevoTheme.colors
    StudioToolPanel(state, { position }, { position = it }) {
        if (draft.stage == ShapeStage.Holding) {
            Text(stringResource(Res.string.quick_shape_drag_hint, name), color = colors.text, fontSize = 12.sp)
            return@StudioToolPanel
        }
        Column(
            Modifier.widthIn(max = 370.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                PaintingToolActionButton(
                    painterResource(Res.drawable.ic_undo), stringResource(Res.string.quick_shape_keep_freehand),
                    showLabel = false, onClick = { draft.keepFreehand() },
                )
                if (editing) {
                    Text(
                        name, Modifier.weight(1f, fill = false), color = colors.text,
                        fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    PaintingToolActionButton(
                        painterResource(Res.drawable.ic_sliders), stringResource(Res.string.selection_props),
                        active = expanded, showLabel = false, onClick = { expanded = !expanded },
                    )
                } else {
                    RevoTextButton(onClick = { draft.edit() }, modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            stringResource(Res.string.quick_shape_edit_action, name),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                PaintingToolActionButton(
                    painterResource(Res.drawable.ic_check),
                    stringResource(if (editing) Res.string.common_done else Res.string.confirm),
                    primary = true, showLabel = false, onClick = { draft.accept() },
                )
            }
            if (editing && expanded) QuickShapeProperties(draft, shape)
        }
    }
}

internal enum class ShapeEdit(val label: StringResource, val transform: (QuickShapeResult) -> QuickShapeResult) {
    Equilateral(Res.string.quick_shape_equilateral, QuickShapeHold::regularize),
    Ellipse(Res.string.quick_shape_to_ellipse, { it.copy(type = QuickShapeType.ELLIPSE) }),
    Circle(Res.string.quick_shape_to_circle, QuickShapeHold::regularize),
    Parallelogram(Res.string.quick_shape_to_parallelogram, {
        QuickShapeConversions.convert(it, QuickShapeConversions.Target.PARALLELOGRAM)
    }),
    Rectangle(Res.string.quick_shape_to_rectangle, {
        QuickShapeConversions.convert(it, QuickShapeConversions.Target.RECTANGLE)
    }),
    Square(Res.string.quick_shape_to_square, {
        QuickShapeConversions.convert(it, QuickShapeConversions.Target.SQUARE)
    }),
    Horizontal(Res.string.quick_shape_snap_horizontal, { QuickShapeGeometry.snappedToAngle(it, 0f) }),
    Vertical(Res.string.quick_shape_snap_vertical, { QuickShapeGeometry.snappedToAngle(it, 90f) }),
    Diagonal(Res.string.quick_shape_snap_diagonal, { QuickShapeGeometry.snappedToAngle(it, 45f) }),
    Counterclockwise(Res.string.quick_shape_rotate_ccw, { QuickShapeGeometry.rotatedBy(it, -PI.toFloat() / 12) }),
    Clockwise(Res.string.quick_shape_rotate_cw, { QuickShapeGeometry.rotatedBy(it, PI.toFloat() / 12) }),
    Smaller(Res.string.quick_shape_scale_down, { QuickShapeGeometry.scaledBy(it, .8f) }),
    Larger(Res.string.quick_shape_scale_up, { QuickShapeGeometry.scaledBy(it, 1.25f) }),
    Straight(Res.string.quick_shape_contour_straight, { QuickShapeGeometry.setContourCurved(it, false) }),
    Curved(Res.string.quick_shape_contour_curved, { QuickShapeGeometry.setContourCurved(it, true) }),
}

internal fun shapeEdits(type: QuickShapeType, box: Boolean, contour: Boolean) = buildList {
    val caps = quickShapeEditCapabilities(type, boxHandles = box, contour = contour)
    if (type == QuickShapeType.TRIANGLE) add(ShapeEdit.Equilateral)
    if (caps.showCircleEllipse) add(if (type == QuickShapeType.CIRCLE) ShapeEdit.Ellipse else ShapeEdit.Circle)
    if (caps.showConversions) {
        add(ShapeEdit.Square)
        add(ShapeEdit.Parallelogram)
        add(ShapeEdit.Rectangle)
    }
    if (caps.showSnap) {
        add(ShapeEdit.Horizontal)
        add(ShapeEdit.Vertical)
        add(ShapeEdit.Diagonal)
    }
    if (caps.showRotate) {
        add(ShapeEdit.Counterclockwise)
        add(ShapeEdit.Clockwise)
    }
    if (caps.showScale) {
        add(ShapeEdit.Smaller)
        add(ShapeEdit.Larger)
    }
    if (caps.showContourMode) {
        add(ShapeEdit.Straight)
        add(ShapeEdit.Curved)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickShapeProperties(draft: StudioQuickShape, shape: QuickShapeResult) {
    val options = draft.options
    val caps = remember(shape.type, options) {
        quickShapeEditCapabilities(shape.type, boxHandles = options.boxHandles, contour = options.contour)
    }
    val actions = remember(shape.type, options) { shapeEdits(shape.type, options.boxHandles, options.contour) }
    Column(
        Modifier.widthIn(max = 370.dp).heightIn(max = 172.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val hint = if (caps.showHoldReshape) Res.string.quick_shape_reshape_shift else caps.hint.hintResource()
        Text(stringResource(hint), color = RevoTheme.colors.subText, fontSize = 11.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (action in actions) {
                val selected = when (action) {
                    ShapeEdit.Straight -> !shape.contourCurved
                    ShapeEdit.Curved -> shape.contourCurved
                    else -> false
                }
                RevoTextButton(
                    primary = selected, onClick = { draft.shape?.let { draft.change(action.transform(it)) } },
                ) { Text(stringResource(action.label), fontSize = 11.sp) }
            }
        }
    }
}
