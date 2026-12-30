// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** The hosts supply the backing surface (glass on Android) and engine callbacks. */
@Composable
fun PaintingFilterTopBar(
    title: String,
    value: String?,
    progress: Float,
    comparing: Boolean,
    onCompare: (Boolean) -> Unit,
    onSlide: ((Float) -> Unit)?,
    onEdit: () -> Unit,
) {
    val colors = RevoTheme.colors
    val compare by rememberUpdatedState(onCompare)
    val slide by rememberUpdatedState(onSlide)
    Row(
        Modifier.animateContentSize(RevoTheme.motion.exitTween(180)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            title, Modifier.weight(1f, fill = false), color = colors.text, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (value != null) {
            Box(
                Modifier.width(72.dp).height(24.dp).progressSemantics(progress)
                    .semantics { setProgress { slide?.invoke(it.coerceIn(0f, 1f)); slide != null } }
                    // The title identifies the filter and active parameter. A second finger can
                    // switch rows while dragging. Cancel that gesture but keep ordinary value updates.
                    .pointerInput(title) {
                        detectTapGestures { point ->
                            slide?.invoke((point.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                    }
                    .pointerInput(title) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            slide?.invoke((change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.hairline)) {
                    Box(
                        Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp)
                            .clip(CircleShape).background(colors.accent),
                    )
                }
            }
            Text(
                value, color = colors.accentHi, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                    .clickable(enabled = onSlide != null, onClick = onEdit)
                    .padding(horizontal = 4.dp, vertical = 2.dp).widthIn(min = 36.dp),
                maxLines = 1, softWrap = false,
            )
        }
        Box(Modifier.width(1.dp).height(14.dp).background(colors.hairline))
        val tint = if (comparing) colors.accentHi else colors.text
        Row(
            Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    compare(true)
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) break
                        }
                    } finally {
                        compare(false)
                    }
                }
            }.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painterResource(if (comparing) Res.drawable.ic_eye else Res.drawable.ic_eye_off),
                stringResource(Res.string.filter_hold_compare_tip), Modifier.size(13.dp), tint,
            )
            Text(
                stringResource(if (comparing) Res.string.filter_compare_original else Res.string.filter_compare_diff),
                color = tint, fontSize = 11.sp, fontWeight = if (comparing) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, softWrap = false,
            )
        }
    }
}

@Composable
fun PaintingFilterDock(
    filterId: Int,
    parameter: String?,
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    editSingle: (() -> Unit)? = null,
    controls: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val motion = RevoTheme.motion
    var expanded by remember(filterId) { mutableStateOf(false) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (controls != null) {
            AnimatedVisibility(
                expanded, modifier = Modifier.weight(1f, fill = false),
                enter = motion.expandEnter(), exit = motion.collapseExit(),
            ) {
                val width = when (filterId) {
                    13 -> 240.dp
                    30 -> 280.dp
                    else -> 260.dp
                }
                Column(
                    Modifier.width(width).heightIn(max = if (filterId == 13) 300.dp else 260.dp)
                        .then(if (filterId == 13) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = controls,
                )
            }
        }
        FlowRow(
            Modifier.animateContentSize(motion.exitTween(180)),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterAction(Res.drawable.ic_undo, stringResource(Res.string.reset), onClick = onReset)
            if (editSingle != null || controls != null) {
                val label = when {
                    expanded -> stringResource(Res.string.collapse)
                    filterId == 13 -> stringResource(Res.string.filter_name_curves_short)
                    filterId == 30 -> stringResource(Res.string.filter_name_gradient_mini)
                    else -> parameter ?: stringResource(Res.string.filter_params)
                }
                FilterAction(
                    Res.drawable.ic_sliders, label, selected = expanded,
                    modifier = Modifier.widthIn(min = if (expanded) 68.dp else 84.dp),
                ) {
                    if (editSingle != null) editSingle() else expanded = !expanded
                }
            }
            Spacer(Modifier.width(4.dp))
            FilterAction(
                Res.drawable.ic_x, stringResource(Res.string.common_discard), danger = true, onClick = onCancel,
            )
            FilterAction(
                Res.drawable.ic_check, stringResource(Res.string.common_apply), primary = true, onClick = onApply,
            )
        }
    }
}

@Composable
private fun FilterAction(
    icon: DrawableResource, label: String, primary: Boolean = false, danger: Boolean = false,
    selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val bg = when {
        primary -> colors.accent
        danger -> colors.error.copy(alpha = .2f)
        selected -> colors.accent.copy(alpha = .25f)
        else -> colors.panel.copy(alpha = .7f)
    }
    val content = when {
        primary -> colors.onAccent
        danger -> colors.error
        selected -> colors.accentHi
        else -> colors.text
    }
    Row(
        modifier.clip(CircleShape).background(bg).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), content)
        Text(
            label, color = content, fontSize = 12.sp,
            fontWeight = if (primary || selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
