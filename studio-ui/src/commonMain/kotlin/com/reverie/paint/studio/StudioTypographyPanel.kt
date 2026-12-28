// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.QuickSliderInput
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.quickSliderFixed
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** Inline text controls inside the same draggable [StudioToolPanel] as the other canvas tools. */
@Composable
internal fun StudioTypographyPanel(
    config: TypographyConfig,
    fontName: String,
    focusTrigger: Int,
    onChange: (TypographyConfig) -> Unit,
    onFont: () -> Unit,
    onColor: (Rect) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onInputFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    fontOpen: Boolean = false,
) {
    var propsOpen by remember { mutableStateOf(false) }
    val window = LocalWindowInfo.current.containerSize
    val maxWidth = with(LocalDensity.current) { (window.width.toDp() - 44.dp).coerceAtLeast(220.dp) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TypographyInput(config, maxWidth, focusTrigger, onChange, onColor, onInputFocus)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            PaintingToolActionButton(
                icon = painterResource(Res.drawable.ic_text),
                label = fontName.substringBefore(" (").take(5),
                description = fontName,
                active = fontOpen,
                dropdown = true,
                onClick = onFont,
            )
            TypographyMenus(config, onChange)
            PaintingToolActionButton(
                icon = painterResource(Res.drawable.ic_sliders),
                label = stringResource(if (propsOpen) Res.string.typography_collapse else Res.string.typography_props),
                active = propsOpen || config.isBold || config.isItalic || config.isUnderline,
                onClick = { propsOpen = !propsOpen },
            )
            PaintingToolActionButton(
                icon = painterResource(Res.drawable.ic_check),
                label = stringResource(Res.string.confirm),
                primary = true,
                onClick = onConfirm,
            )
            PaintingToolActionButton(
                icon = painterResource(Res.drawable.ic_x),
                label = stringResource(Res.string.cancel),
                danger = true,
                onClick = onCancel,
            )
        }
        if (propsOpen) TypographyProperties(config, maxWidth, onChange)
    }
}

@Composable
private fun TypographyInput(
    config: TypographyConfig,
    maxWidth: Dp,
    focusTrigger: Int,
    onChange: (TypographyConfig) -> Unit,
    onColor: (Rect) -> Unit,
    onInputFocus: (Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoTheme.corners.smoothShape(10.dp)
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val publishFocus by rememberUpdatedState(onInputFocus)
    DisposableEffect(Unit) {
        onDispose { if (focused) publishFocus(false) }
    }
    LaunchedEffect(config.id, focusTrigger) {
        if (focusTrigger > 0) focus.requestFocus()
    }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val pick = stringResource(Res.string.gradient_pick_color)
    val color = remember(config.textColor) {
        val hex = config.textColor.removePrefix("#")
        val argb = hex.toLongOrNull(16)
        when {
            argb == null -> Color.Black
            hex.length == 6 -> Color(argb.toInt() or 0xff000000.toInt())
            hex.length == 8 -> Color(argb.toInt())
            else -> Color.Black
        }
    }
    Row(
        modifier = Modifier.widthIn(min = minOf(260.dp, maxWidth), max = minOf(360.dp, maxWidth)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(28.dp).onGloballyPositioned { bounds = it.boundsInRoot() }
                .clip(CircleShape).background(color).border(1.5.dp, Color.White.copy(alpha = .78f), CircleShape)
                .semantics { contentDescription = pick }
                .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { bounds?.let(onColor) },
        )
        Box(
            modifier = Modifier.weight(1f).heightIn(min = 34.dp, max = 96.dp)
                .clip(shape).background(colors.panel.copy(alpha = .78f))
                .border(1.dp, if (focused) colors.accent else colors.hairline, shape)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (config.text.isEmpty()) {
                Text(
                    stringResource(Res.string.typography_empty_placeholder),
                    color = colors.subText.copy(alpha = .7f), fontSize = 13.sp,
                )
            }
            BasicTextField(
                value = config.text,
                onValueChange = { onChange(config.copy(text = it)) },
                textStyle = TextStyle(color = colors.text, fontSize = 13.sp),
                cursorBrush = SolidColor(colors.accent),
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged {
                    if (focused != it.isFocused) {
                        focused = it.isFocused
                        publishFocus(focused)
                    }
                },
            )
        }
        if (config.text.isNotEmpty()) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(colors.panelHi.copy(alpha = .8f))
                    .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                        onChange(config.copy(text = ""))
                        focus.requestFocus()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(Res.drawable.ic_x), stringResource(Res.string.clear),
                    Modifier.size(12.dp), tint = colors.subText,
                )
            }
        }
    }
}

@Composable
private fun TypographyMenus(config: TypographyConfig, onChange: (TypographyConfig) -> Unit) {
    val horizontal = stringResource(Res.string.typography_horizontal)
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) },
        items = listOf(
            PaintingToolItem(0, Res.drawable.ic_text_horizontal, horizontal),
            PaintingToolItem(1, Res.drawable.ic_text_vertical_rtl, stringResource(Res.string.typography_vertical_rtl)),
            PaintingToolItem(2, Res.drawable.ic_text_vertical_ltr, stringResource(Res.string.typography_vertical_ltr)),
        ),
        selected = if (!config.isVertical) 0 else if (config.verticalRtl) 1 else 2,
        labelOverride = if (config.isVertical) stringResource(Res.string.typography_vertical) else horizontal,
        onSelect = { mode ->
            onChange(
                if (mode == 0) config.copy(isVertical = false)
                else config.copy(isVertical = true, verticalRtl = mode == 1),
            )
        },
    )
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) },
        items = listOf(
            PaintingToolItem(0, Res.drawable.ic_align_left, stringResource(Res.string.typography_align_left)),
            PaintingToolItem(1, Res.drawable.ic_align_center, stringResource(Res.string.typography_align_center)),
            PaintingToolItem(2, Res.drawable.ic_align_right, stringResource(Res.string.typography_align_right)),
        ),
        selected = config.alignment,
        onSelect = { onChange(config.copy(alignment = it)) },
    )
}

@Composable
private fun TypographyProperties(config: TypographyConfig, maxWidth: Dp, onChange: (TypographyConfig) -> Unit) {
    Column(
        modifier = Modifier.widthIn(min = minOf(280.dp, maxWidth), max = minOf(340.dp, maxWidth))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PaintingToolFloatChip("B", selected = config.isBold) { onChange(config.copy(isBold = !config.isBold)) }
                PaintingToolFloatChip("I", selected = config.isItalic) {
                    onChange(config.copy(isItalic = !config.isItalic))
                }
                PaintingToolFloatChip("U", selected = config.isUnderline) {
                    onChange(config.copy(isUnderline = !config.isUnderline))
                }
            }
            PaintingToolFloatChip(stringResource(Res.string.typography_snap), selected = config.snapEnabled) {
                onChange(config.copy(snapEnabled = !config.snapEnabled))
            }
        }
        TypographySlider(Res.string.typography_font_size, config.fontSize, 12f..240f, "px") {
            onChange(config.copy(fontSize = it))
        }
        TypographySlider(Res.string.typography_letter_spacing, config.letterSpacingSp, -4f..32f, "px") {
            onChange(config.copy(letterSpacingSp = it))
        }
        TypographySlider(Res.string.typography_line_height, config.lineHeightMultiplier, .8f..2.5f, "") {
            onChange(config.copy(lineHeightMultiplier = it))
        }
    }
}

@Composable
private fun TypographySlider(
    title: StringResource,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String,
    onValue: (Float) -> Unit,
) {
    val label = stringResource(title)
    var edit by remember { mutableStateOf(false) }
    val text = if (unit == "px") value.roundToInt().toString() + unit else quickSliderFixed(value.toDouble(), 1) + "x"
    PaintingToolFloatSlider(
        label, text, range, value.coerceIn(range), onValue, labelWidth = 56.dp, onEdit = { edit = true },
    )
    if (edit) {
        TrackToolPopup()
        val input = remember(range, unit) { QuickSliderInput.slider(range.start, range.endInclusive, unit) }
        val spec = NumberInputSpec(input.text(value.toDouble()), input.range, input.decimals, unit)
        val dismiss = { edit = false }
        RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 240.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Res.string.color_num_dialog_title, label),
                    color = RevoTheme.colors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
                Text(
                    stringResource(
                        Res.string.color_num_dialog_range, input.text(input.range.start),
                        input.text(input.range.endInclusive), unit,
                    ),
                    color = RevoTheme.colors.subText, fontSize = 12.sp,
                )
                Spacer(Modifier.height(10.dp))
                PaintNumberPad(spec, null, dismiss) { number ->
                    input.toParameter(number)?.let {
                        onValue(it.toFloat().coerceIn(range))
                        dismiss()
                    }
                }
            }
        }
    }
}
