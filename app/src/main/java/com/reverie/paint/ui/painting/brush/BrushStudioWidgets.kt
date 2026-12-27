/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import com.reverie.paint.ui.painting.TextInputGuard
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import com.reverie.paint.ui.theme.PaintCornerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.noRippleClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.unit.TextUnit
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
@Composable
internal fun StudioSectionHeader(title: String, textSub: Color) {
    Text(
        text = title,
        color = textSub,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp),
    )
}

/** W-16：当前笔刷下某控件不适用时的说明文字；适用（或 v2 未激活）时返回 null */
@Composable
internal fun studioGateReason(vm: PaintViewModel, id: com.reverie.paint.core.brushstore.ControlId): String? {
    val presetId = vm.brushPresets.firstOrNull { it.index == vm.brushPresetIndex }?.id ?: return null
    val r = com.reverie.paint.core.brushstore.BrushApplicability.forId(presetId)[id] ?: return null
    return stringResource(
        when (r) {
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.MYPAINT -> R.string.brush_gate_mypaint
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.COLORSMUDGE_ONLY -> R.string.brush_gate_colorsmudge_only
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.NO_BRUSH_DEF -> R.string.brush_gate_no_brush_def
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.AUTO_TIP_ONLY -> R.string.brush_gate_auto_tip_only
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.DIRECT_PAINT_ENGINE -> R.string.brush_gate_direct_paint_engine
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.IMAGE_TIP_ONLY -> R.string.brush_gate_image_tip_only
        },
    )
}

/** W-16：不适用时整组控件变灰、拦截触摸，并在上方显示原因；reason 为 null 时原样显示 */
@Composable
internal fun StudioGated(reason: String?, textSub: Color, content: @Composable () -> Unit) {
    if (reason == null) {
        content()
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(reason, color = textSub, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = 0.38f }) { content() }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    .changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }
}

@Composable
internal fun StudioSwitchItem(
    label: String,
    checked: Boolean,
    textMain: Color = RevoTheme.colors.text,
    subtitle: String? = null,
    labelFontSize: TextUnit = 13.sp,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .noRippleClickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, color = textMain, fontSize = labelFontSize)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = RevoTheme.colors.subText,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        RevoSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
internal fun StudioRadioRow(name: String, selected: Boolean, textMain: Color, textSub: Color, onSelect: () -> Unit) {
    val colors = RevoTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.98f)
            .clip(Theme.cornerShape(10.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null) { onSelect() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            color = if (selected) colors.accent else textMain,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun StudioSliderItem(
    label: String,
    value: Double,
    min: Double,
    max: Double,
    isPercent: Boolean = false,
    unit: String = "",
    textMain: Color,
    textSub: Color,
    enabled: Boolean = true,
    valuePillBg: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
    onChange: (Double) -> Unit,
) {
    val paramUnit = when {
        isPercent -> ParamUnit.PERCENT
        unit == "°" -> ParamUnit.DEGREE
        unit == "px" -> ParamUnit.PIXEL
        else -> ParamUnit.RAW
    }
    ModernParamSlider(
        label = label,
        value = value,
        min = min,
        max = max,
        unit = paramUnit,
        enabled = enabled,
        valuePillBg = valuePillBg,
        labelFontSize = labelFontSize,
        onChange = onChange,
    )
}

@Composable
internal fun StudioSegmentedRow(
    label: String,
    options: List<Pair<Int, String>>,
    selected: Int,
    enabled: Boolean = true,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    trackColor: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
    onSelect: (Int) -> Unit,
) {
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            color = if (enabled) textMain else textSub.copy(alpha = 0.55f),
            fontSize = labelFontSize,
            fontWeight = FontWeight.Normal,
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            RevoSegmentedBar(
                count = options.size,
                selectedIndex = selectedIdx,
                onSelect = { idx ->
                    if (enabled) options.getOrNull(idx)?.let { onSelect(it.first) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
                trackColor = trackColor,
                pillColor = RevoTheme.colors.accent,
                trackCornerRadius = RevoTheme.corners.md,
                pillCornerRadius = RevoTheme.corners.sm,
                trackPadding = 3.dp,
            ) { idx, isActive ->
                Text(
                    text = options[idx].second,
                    color = if (isActive) RevoTheme.colors.onAccent else textSub,
                    fontSize = 12.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            if (!enabled) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }
        }
    }
}

@Composable
internal fun StudioSelectorRow(
    label: String,
    valueText: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    pillBg: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(Theme.cornerShape(10.dp))
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = if (enabled) textMain else textSub.copy(alpha = 0.55f),
                fontSize = labelFontSize,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(PaintCornerShape(RevoTheme.corners.sm))
                    .background(pillBg)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = valueText,
                    color = if (enabled) RevoTheme.colors.accent else textSub.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = textSub,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = textSub,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}


