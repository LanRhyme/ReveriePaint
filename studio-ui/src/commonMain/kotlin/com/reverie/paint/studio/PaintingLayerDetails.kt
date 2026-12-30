// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
fun PaintingLayerToggle(
    icon: Painter,
    text: String,
    on: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(
                    value = on,
                    enabled = enabled,
                    role = Role.Switch,
                    interactionSource = null,
                    indication = null,
                    onValueChange = { onClick() },
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint =
                if (enabled && on) {
                    RevoTheme.colors.accent
                } else if (enabled) {
                    RevoTheme.colors.icon
                } else {
                    RevoTheme.colors.subText.copy(alpha = 0.4f)
                },
            modifier = Modifier.size(17.dp),
        )
        Text(
            text,
            color = if (enabled) RevoTheme.colors.text else RevoTheme.colors.subText.copy(alpha = 0.5f),
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        // 只缩放开关（48 × 28 → 36 × 21 dp），整行仍按面板密度响应点击。
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * 0.75f, density.fontScale),
        ) {
            RevoSwitch(
                checked = on,
                onCheckedChange = null,
                enabled = enabled,
            )
        }
    }
}

@Composable
fun PaintingLayerHeading(title: String, back: String, onBack: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(Res.drawable.ic_chevron), back, Modifier.size(18.dp).rotate(180f), colors.icon)
        }
        Text(
            title, Modifier.weight(1f), colors.text, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
}

@Composable
fun PaintingLayerBlendRow(title: String, mode: String, editable: Boolean, onClick: () -> Unit) {
    PaintingLayerPickerRow(painterResource(Res.drawable.ic_layerstack), title, mode, editable, true, onClick)
}

@Composable
fun PaintingLayerFiltersRow(editable: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    PaintingLayerPickerRow(
        painterResource(Res.drawable.ic_sliders), stringResource(Res.string.layer_filters_and_color),
        null, editable, enabled, onClick,
    )
}

@Composable
private fun PaintingLayerPickerRow(
    icon: Painter, title: String, mode: String?, editable: Boolean, enabled: Boolean, onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            icon, null, Modifier.size(18.dp),
            if (editable) colors.icon else colors.subText.copy(alpha = .45f),
        )
        Text(
            title, Modifier.weight(1f), if (editable) colors.text else colors.subText.copy(alpha = .55f),
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (mode != null) Text(mode, color = colors.subText, fontSize = 13.sp)
        Icon(painterResource(Res.drawable.ic_chevron), null, Modifier.size(16.dp), colors.subText)
    }
}

@Composable
fun PaintingLayerAction(icon: Painter, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(17.dp), if (enabled) colors.icon else colors.subText.copy(alpha = .35f))
        Text(text, color = if (enabled) colors.text else colors.subText.copy(alpha = .45f), fontSize = 13.sp)
    }
}

@Composable
fun PaintingLayerOpacity(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    enabled: Boolean = true,
    sliderModifier: Modifier = Modifier,
    readout: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 13.sp)
        readout()
    }
    RevoSlider(
        value = value, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(20.dp).then(sliderModifier),
        enabled = enabled,
    )
    PaintingLayerDivider()
}

@Composable
fun PaintingLayerDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(RevoTheme.colors.hairline))
}

@Composable
fun PaintingLayerOpacityReadout(value: Float, enabled: Boolean = true, onConfirm: (Float) -> Unit) {
    val fraction = if (value.isFinite()) value.coerceIn(0f, 1f) else 1f
    val display = "${(fraction * 100).roundToInt()}%"
    if (!enabled) {
        Text(display, color = RevoTheme.colors.subText, fontSize = 13.sp)
        return
    }
    val number = ((fraction * 10000).roundToInt() / 100.0).toString().removeSuffix(".0")
    PaintNumberField(
        NumberInputSpec(number, 0.0..100.0, decimals = 2, unit = "%"),
        Modifier.heightIn(min = 22.dp), display, fontSize = 13.sp,
    ) {
        if (it.isFinite()) onConfirm((it / 100.0).toFloat().coerceIn(0f, 1f))
    }
}

@Composable
fun PaintingLayerCopyAndRename(
    canDuplicate: Boolean,
    canRename: Boolean,
    duplicate: () -> Unit,
    rename: () -> Unit,
) {
    PaintingLayerAction(
        painterResource(Res.drawable.ic_copy), stringResource(Res.string.layer_op_duplicate), canDuplicate, duplicate,
    )
    PaintingLayerAction(
        painterResource(Res.drawable.ic_rename), stringResource(Res.string.layer_op_rename), canRename, rename,
    )
}

/** The host supplies badges and gesture modifiers for collaboration, renaming, groups and masks. */
@Composable
fun PaintingLayerCaption(
    name: String, selected: Boolean, modifier: Modifier,
    nameModifier: Modifier = Modifier,
    badges: @Composable RowScope.() -> Unit = {},
    attributes: @Composable RowScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            badges()
            Text(
                name, nameModifier, RevoTheme.colors.text, fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = attributes,
        )
    }
}

/** Standard paint-layer actions. Hierarchy, selection and node-specific actions are supplied by the host. */
@Composable
fun PaintingLayerOperations(
    locked: Boolean,
    alphaLocked: Boolean,
    canClear: Boolean,
    canDelete: Boolean,
    canFlip: Boolean,
    canMerge: Boolean,
    canLock: Boolean,
    canLockAlpha: Boolean,
    clear: () -> Unit,
    delete: () -> Unit,
    flipHorizontal: () -> Unit,
    flipVertical: () -> Unit,
    merge: () -> Unit,
    toggleLock: () -> Unit,
    toggleAlpha: () -> Unit,
    showPixelActions: Boolean = true,
    showAlpha: Boolean = true,
    deleteLabel: String = stringResource(Res.string.layer_op_delete_layer),
    hierarchy: @Composable () -> Unit = {},
    selection: @Composable () -> Unit = {},
) {
    if (showPixelActions) {
        PaintingLayerAction(painterResource(Res.drawable.ic_clear_layer), stringResource(Res.string.layer_clear),
            canClear, clear)
    }
    PaintingLayerAction(painterResource(Res.drawable.ic_trash), deleteLabel, canDelete, delete)
    hierarchy()
    if (showPixelActions) {
        PaintingLayerAction(painterResource(Res.drawable.ic_flip_h), stringResource(Res.string.layer_op_flip_h),
            canFlip, flipHorizontal)
        PaintingLayerAction(painterResource(Res.drawable.ic_flip_v), stringResource(Res.string.layer_op_flip_v),
            canFlip, flipVertical)
    }
    PaintingLayerAction(painterResource(Res.drawable.ic_merge_down), stringResource(Res.string.layer_op_merge_down),
        canMerge, merge)
    selection()
    PaintingLayerToggle(painterResource(Res.drawable.ic_lock), stringResource(Res.string.layer_op_lock_layer),
        locked, canLock, toggleLock)
    if (showAlpha) {
        PaintingLayerToggle(painterResource(Res.drawable.ic_alpha_lock), stringResource(Res.string.layer_op_alpha_lock),
            alphaLocked, canLockAlpha, toggleAlpha)
    }
}
