// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.Point2D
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
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.glassBorder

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

enum class ShapeEdit(val label: StringResource, val transform: (QuickShapeResult) -> QuickShapeResult) {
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

/** Paint hosts supply their active palette and the same smooth-corner radii as their other toolbars. */
@Immutable
data class QuickShapeBarStyle(
    val panel: Color,
    val panelHi: Color,
    val accent: Color,
    val onAccent: Color,
    val text: Color,
    val subText: Color,
    val panelRadius: Dp,
    val smallRadius: Dp,
)

/** Both hosts draw handles in screen space, independently of document rotation, mirrors and zoom. */
inline fun DrawScope.drawPaintingQuickShapeHandles(
    shape: QuickShapeResult, box: Boolean, panel: Color, accent: Color, project: (Point2D) -> Offset,
) {
    val rotation = QuickShapeGeometry.rotationHandle(shape, box)
    val stroke = Stroke(1.5.dp.toPx())
    QuickShapeGeometry.handles(shape, box).forEachIndexed { index, handle ->
        val screen = project(handle)
        drawCircle(panel.copy(alpha = .75f), 7.dp.toPx(), screen)
        drawCircle(accent.copy(alpha = .85f), 7.dp.toPx(), screen, style = stroke)
        if (index == rotation) drawCircle(accent, 3.dp.toPx(), screen)
    }
}

@Composable
fun BoxScope.PaintingQuickShapePrompt(
    type: QuickShapeType,
    holding: Boolean,
    enabled: Boolean,
    topPadding: Dp,
    style: QuickShapeBarStyle,
    onKeep: () -> Unit,
    onEdit: () -> Unit,
    onAccept: () -> Unit,
) {
    val name = stringResource(type.nameResource() ?: return)
    val corners = RevoSmoothCornerShape(style.panelRadius)
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = topPadding)
            .background(style.panel, corners).glassBorder(corners).padding(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (holding) {
            Text(
                stringResource(Res.string.quick_shape_drag_hint, name),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                color = style.text, fontSize = 12.sp,
            )
        } else {
            PaintingRailIcon(
                painterResource(Res.drawable.ic_undo), stringResource(Res.string.quick_shape_keep_freehand),
                onKeep, enabled = enabled,
            )
            RevoTextButton(enabled = enabled, onClick = onEdit) {
                Icon(painterResource(Res.drawable.ic_pencil), null, Modifier.size(16.dp))
                Text(stringResource(Res.string.quick_shape_edit_action, name), fontSize = 13.sp)
            }
            PaintingRailIcon(
                painterResource(Res.drawable.ic_check), stringResource(Res.string.quick_shape_confirm),
                onAccept, enabled = enabled, tint = style.accent,
            )
        }
    }
}

internal class ShapeMenu(type: QuickShapeType, box: Boolean, contour: Boolean) {
    val capabilities = quickShapeEditCapabilities(type, boxHandles = box, contour = contour)
    val primary = when (type) {
        QuickShapeType.TRIANGLE -> ShapeEdit.Equilateral
        QuickShapeType.CIRCLE -> ShapeEdit.Ellipse
        QuickShapeType.ELLIPSE -> ShapeEdit.Circle
        QuickShapeType.RECTANGLE, QuickShapeType.QUADRILATERAL -> ShapeEdit.Square
        else -> null
    }
    val groups = buildList<List<ShapeEdit>> {
        if (capabilities.showConversions) {
            add(buildList {
                add(ShapeEdit.Parallelogram)
                add(ShapeEdit.Rectangle)
                if (type == QuickShapeType.CONTOUR) add(ShapeEdit.Square)
            })
        }
        if (capabilities.showSnap) add(listOf(ShapeEdit.Horizontal, ShapeEdit.Vertical, ShapeEdit.Diagonal))
        if (capabilities.showRotateScale) {
            add(buildList {
                if (capabilities.showRotate) {
                    add(ShapeEdit.Counterclockwise)
                    add(ShapeEdit.Clockwise)
                }
                if (capabilities.showScale) {
                    add(ShapeEdit.Smaller)
                    add(ShapeEdit.Larger)
                }
            })
        }
        if (capabilities.showContourMode) add(listOf(ShapeEdit.Straight, ShapeEdit.Curved))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaintingQuickShapeBar(
    type: QuickShapeType,
    boxHandles: Boolean,
    contour: Boolean,
    curved: Boolean,
    committing: Boolean,
    reshapeHeld: Boolean,
    onReshapePointer: (PointerId?) -> Unit,
    style: QuickShapeBarStyle,
    onKeep: () -> Unit,
    onAccept: () -> Unit,
    onAction: (ShapeEdit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = stringResource(type.nameResource() ?: return)
    val menu = remember(type, boxHandles, contour) { ShapeMenu(type, boxHandles, contour) }
    val reshapeCallback by rememberUpdatedState(onReshapePointer)
    val enabled = !committing && !reshapeHeld
    var expanded by remember { mutableStateOf(false) }
    val corners = RevoSmoothCornerShape(style.panelRadius)
    Column(
        modifier.widthIn(max = 370.dp).background(style.panel, corners).glassBorder(corners).padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaintingRailIcon(
                painterResource(Res.drawable.ic_undo), stringResource(Res.string.quick_shape_keep_freehand),
                onKeep, enabled = enabled,
            )
            Text(
                name, color = style.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp),
            )
            menu.primary?.let { conversion ->
                RevoTextButton(enabled = enabled, onClick = { onAction(conversion) }) {
                    Text(stringResource(conversion.label), fontSize = 11.sp)
                }
            }
            PaintingRailIcon(
                painterResource(Res.drawable.ic_sliders), stringResource(Res.string.selection_props),
                { expanded = !expanded }, selected = expanded, enabled = enabled,
            )
            PaintingRailIcon(
                painterResource(Res.drawable.ic_check), stringResource(Res.string.common_done),
                onAccept, enabled = enabled, tint = style.accent,
            )
        }
        if (!expanded) return@Column
        Text(
            stringResource(menu.capabilities.hint.hintResource()), color = style.subText, fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
        )
        for (row in menu.groups) {
            if (row.first() != ShapeEdit.Parallelogram) Spacer(Modifier.height(5.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (action in row) {
                    val selected = when (action) {
                        ShapeEdit.Straight -> !curved
                        ShapeEdit.Curved -> curved
                        else -> false
                    }
                    RevoTextButton(enabled = enabled, primary = selected, onClick = { onAction(action) }) {
                        Text(stringResource(action.label), fontSize = 11.sp)
                    }
                }
            }
        }
        if (menu.capabilities.showHoldReshape) {
            Spacer(Modifier.height(6.dp))
            DisposableEffect(Unit) { onDispose { reshapeCallback(null) } }
            QuickShapeHoldChip(
                label = stringResource(Res.string.quick_shape_hold_contour),
                style = style, held = reshapeHeld, enabled = !committing, onPointer = { reshapeCallback(it) },
            )
        }
    }
}

@Composable
private fun QuickShapeHoldChip(
    label: String,
    style: QuickShapeBarStyle,
    held: Boolean,
    enabled: Boolean,
    onPointer: (PointerId?) -> Unit,
) {
    val shape = RevoSmoothCornerShape(style.smallRadius)
    val callback by rememberUpdatedState(onPointer)
    Box(
        Modifier.semantics { contentDescription = label }
            .height(32.dp)
            .graphicsLayer { alpha = if (enabled) 1f else .4f }
            .clip(shape)
            .background(if (held) style.accent else style.panelHi)
            .pointerInput(enabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    if (enabled) callback(down.id)
                    try {
                        do {
                            val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            pointer?.consume()
                        } while (pointer != null && pointer.pressed)
                    } finally {
                        callback(null)
                    }
                }
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label, color = if (held) style.onAccent else style.text, fontSize = 11.sp,
            fontWeight = if (held) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
