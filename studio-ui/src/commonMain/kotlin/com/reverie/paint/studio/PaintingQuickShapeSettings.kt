/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.reverie.paint.model.QuickShapeStrokeCapture
import com.reverie.paint.studio.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingQuickShapeSettings(
    options: QuickShapeOptions,
    modifier: Modifier = Modifier,
    useShift: Boolean,
    update: (QuickShapeOptions) -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 第一层：总开关与停顿延迟卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(RevoTheme.corners.lg))
                .background(RevoTheme.colors.panelHi.copy(alpha = 0.60f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickShapeOption(
                title = Res.string.quick_shape_setting,
                hint = if (useShift) Res.string.quick_shape_shift_hint
                    else Res.string.quick_shape_settings_master_hint,
                enabled = options.enabled,
                onChanged = { update(options.copy(enabled = it)) },
            )

            if (options.enabled) {
                QuickShapeHoldDelaySlider(
                    delayMs = options.delayMs,
                    onDelayChange = { update(options.copy(delayMs = it)) },
                )
            }
        }

        // 第二层：图元识别分类折叠卡片
        if (options.enabled) {
            QuickShapeFoldableSection(
                title = Res.string.quick_shape_group_recognition,
                initialExpanded = true,
            ) {
                QuickShapeOption(
                    title = Res.string.quick_shape_quad_setting,
                    hint = Res.string.quick_shape_quad_hint,
                    enabled = options.quadrilaterals,
                    onChanged = { update(options.copy(quadrilaterals = it)) },
                )
                QuickShapeOption(
                    title = Res.string.quick_shape_curve_setting,
                    hint = Res.string.quick_shape_curve_hint,
                    enabled = options.curves,
                    onChanged = { update(options.copy(curves = it)) },
                )
                QuickShapeOption(
                    title = Res.string.quick_shape_arc_setting,
                    hint = Res.string.quick_shape_arc_setting_hint,
                    enabled = options.arcs,
                    onChanged = { update(options.copy(arcs = it)) },
                )
                QuickShapeOption(
                    title = Res.string.quick_shape_relaxed,
                    hint = Res.string.quick_shape_settings_relaxed_hint,
                    enabled = options.relaxed,
                    onChanged = { update(options.copy(relaxed = it)) },
                )
            }

            // 第三层：编辑手柄与对齐分类折叠卡片
            QuickShapeFoldableSection(
                title = Res.string.quick_shape_group_edit_handles,
                initialExpanded = false,
            ) {
                QuickShapeOption(
                    title = Res.string.quick_shape_angle_snap,
                    hint = Res.string.quick_shape_angle_snap_hint,
                    enabled = options.snap,
                    onChanged = { update(options.copy(snap = it)) },
                )
                QuickShapeOption(
                    title = Res.string.quick_shape_per_point_pressure,
                    hint = Res.string.quick_shape_per_point_pressure_hint,
                    enabled = options.perPointPressure,
                    onChanged = { update(options.copy(perPointPressure = it)) },
                )
                QuickShapeOption(
                    title = Res.string.quick_shape_box_handles,
                    hint = Res.string.quick_shape_settings_box_handles_hint,
                    enabled = options.boxHandles,
                    onChanged = { update(options.copy(boxHandles = it)) },
                )
                if (options.boxHandles) {
                    Box(modifier = Modifier.padding(start = 14.dp)) {
                        QuickShapeOption(
                            title = Res.string.quick_shape_contour_setting,
                            hint = if (useShift) Res.string.quick_shape_shift_contour_hint
                                else Res.string.quick_shape_settings_contour_hint,
                            enabled = options.contour,
                            onChanged = { update(options.copy(contour = it)) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 分类独立折叠卡片
 */
@Composable
private fun QuickShapeFoldableSection(
    title: StringResource,
    initialExpanded: Boolean = true,
    content: @Composable () -> Unit,
) {
    var isExpanded by rememberSaveable { mutableStateOf(initialExpanded) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.lg))
            .background(RevoTheme.colors.panelHi.copy(alpha = 0.55f))
            .animateContentSize()
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(RevoTheme.corners.md))
                .clickable { isExpanded = !isExpanded }
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(title),
                color = RevoTheme.colors.accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                painter = painterResource(Res.drawable.ic_chevron_down),
                contentDescription = null,
                tint = RevoTheme.colors.subText,
                modifier = Modifier
                    .size(15.dp)
                    .rotate(if (isExpanded) 180f else 0f),
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun QuickShapeOption(
    title: StringResource,
    hint: StringResource,
    enabled: Boolean,
    onChanged: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
        ) {
            Text(
                stringResource(title), color = RevoTheme.colors.text, fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(stringResource(hint), color = RevoTheme.colors.subText, fontSize = 10.5.sp, lineHeight = 13.sp)
        }
        val name = stringResource(title)
        RevoSwitch(enabled, onChanged, Modifier.semantics { contentDescription = name })
    }
}

@Composable
private fun QuickShapeHoldDelaySlider(
    delayMs: Int,
    onDelayChange: (Int) -> Unit,
) {
    val label = stringResource(Res.string.quick_shape_hold_delay)
    val low = QuickShapeStrokeCapture.MIN_HOLD_DELAY_MS
    val high = QuickShapeStrokeCapture.MAX_HOLD_DELAY_MS
    fun adjust(ms: Float) = onDelayChange(QuickShapeStrokeCapture.holdDelayMs((ms / 50f).roundToInt() * 50))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(RevoTheme.colors.panelHi.copy(alpha = 0.50f))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = RevoTheme.colors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            PaintNumberField(
                NumberInputSpec(delayMs.toString(), low.toDouble()..high.toDouble(), unit = "ms"),
                display = stringResource(Res.string.quick_shape_hold_delay_ms, delayMs),
                fontSize = 11.5.sp,
            ) { adjust(it.toFloat()) }
        }
        RevoSlider(
            value = delayMs.toFloat(),
            onValueChange = ::adjust,
            valueRange = low.toFloat()..high.toFloat(),
            modifier = Modifier.fillMaxWidth().height(18.dp).semantics { contentDescription = label },
        )
        Text(
            text = stringResource(Res.string.quick_shape_hold_delay_hint),
            color = RevoTheme.colors.subText,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
        )
    }
}
