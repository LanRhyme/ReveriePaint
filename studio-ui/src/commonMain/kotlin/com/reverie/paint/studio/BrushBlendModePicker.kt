/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.model.BrushCompositeIds
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import top.reverienook.revo.ui.pressScale

private fun brushBlendModeIconRes(id: String): DrawableResource {
    return when (BrushCompositeIds.canonical(id)) {
        "normal", "dissolve", "copy", "behind", "greater", "destination-in", "destination-atop",
        -> Res.drawable.ic_blend_normal
        "multiply", "darker color" -> Res.drawable.ic_blend_multiply
        "screen" -> Res.drawable.ic_blend_screen
        "darken", "alphadarken", "gamma_dark", "easy burn", "shade_ifs_illusions", "fog_darken_ifs_illusions",
        -> Res.drawable.ic_blend_darken
        "lighten", "lighter color", "gamma_light", "gamma_illumination", "easy dodge",
        "tint_ifs_illusions", "fog_lighten_ifs_illusions",
        -> Res.drawable.ic_blend_lighten
        "dodge", "luminosity_sai" -> Res.drawable.ic_blend_dodge
        "burn", "linear_burn", "marker" -> Res.drawable.ic_blend_burn
        "soft_light", "soft_light_svg", "soft_light_pegtop_delphi", "soft_light_ifs_illusions",
        -> Res.drawable.ic_blend_softlight
        "overlay", "hard_light", "vivid_light", "linear light", "pin_light", "hard mix",
        "hard_mix_photoshop", "hard_mix_softer_photoshop", "hard overlay", "flat_light", "super_light",
        "pnorm_a", "pnorm_b", "lambert_lighting", "lambert_lighting_gamma2.2",
        -> Res.drawable.ic_blend_hardlight
        "diff", "exclusion", "equivalence", "negation", "arc_tangent", "grain_extract",
        -> Res.drawable.ic_blend_difference
        "add", "linear_dodge", "glow", "reflect", "freeze", "heat", "glow_heat",
        "heat_glow", "reflect_freeze", "freeze_reflect", "heat_glow_freeze_reflect_hybrid",
        "grain_merge", "allanon", "parallel", "geometric_mean", "interpolation", "interpolation 2x",
        "penumbra a", "penumbra b", "penumbra c", "penumbra d",
        -> Res.drawable.ic_blend_add
        "subtract", "inverse_subtract", "additive_subtractive" -> Res.drawable.ic_blend_subtract
        "divide", "modulo", "modulo_continuous", "divisive_modulo", "divisive_modulo_continuous",
        "modulo_shift", "modulo_shift_continuous",
        -> Res.drawable.ic_blend_divide
        "hue", "hue_hsl", "hue_hsv", "hue_hsi" -> Res.drawable.ic_blend_hue
        "saturation", "saturation_hsl", "saturation_hsv", "saturation_hsi",
        "inc_saturation", "dec_saturation", "inc_saturation_hsl", "dec_saturation_hsl",
        "inc_saturation_hsv", "dec_saturation_hsv", "inc_saturation_hsi", "dec_saturation_hsi",
        -> Res.drawable.ic_blend_saturation
        "color", "color_hsl", "color_hsv", "color_hsi", "tint" -> Res.drawable.ic_blend_color
        "luminize", "lightness", "value", "intensity",
        "inc_luminosity", "dec_luminosity", "inc_lightness", "dec_lightness",
        "inc_value", "dec_value", "inc_intensity", "dec_intensity",
        -> Res.drawable.ic_blend_value
        else -> Res.drawable.ic_blend_normal
    }
}

@Composable
fun BrushBlendModeSelectorRow(
    label: String,
    currentId: String,
    eraserModeActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    pillBg: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
) {
    val colors = RevoTheme.colors
    val entry = remember(currentId) { findBrushBlendEntry(currentId) }
    val displayName = entry?.labelRes?.let { stringResource(it) } ?: currentId
    val subtitle = when {
        eraserModeActive -> stringResource(Res.string.blend_picker_eraser_override_hint)
        entry?.hintRes != null -> stringResource(entry.hintRes)
        else -> null
    }
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = textMain,
                fontSize = labelFontSize,
                fontWeight = FontWeight.Normal,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(pillBg)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Icon(
                    painter = painterResource(brushBlendModeIconRes(currentId)),
                    contentDescription = null,
                    tint = if (eraserModeActive) textSub else colors.accent,
                    modifier = Modifier.size(14.dp),
                )
                when {
                    entry?.isBrushUnsupported == true -> BlendBadge(
                        text = stringResource(Res.string.blend_badge_brush_unsupported),
                        tint = textSub,
                    )
                    entry?.isBrushSpecial == true -> BlendBadge(
                        text = stringResource(Res.string.blend_badge_brush_special),
                        tint = colors.accent,
                    )
                }
                Text(
                    text = displayName,
                    color = if (eraserModeActive) textSub else colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    painter = painterResource(Res.drawable.ic_chevron),
                    contentDescription = null,
                    tint = textSub,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        if (subtitle != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = if (eraserModeActive) colors.accent.copy(alpha = 0.9f) else textSub,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private sealed interface BlendPickerRow {
    data class CategoryHeader(val id: String, val label: String) : BlendPickerRow
    data class EntryItem(val entry: BrushBlendEntry, val localizedLabel: String) : BlendPickerRow
}

@Composable
fun BrushBlendModePickerDialog(
    currentId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    availableIds: Set<String>? = null,
    inputGuard: @Composable () -> Unit = {},
) {
    val colors = RevoTheme.colors
    val canonicalCurrent = remember(currentId) { BrushCompositeIds.canonical(currentId) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }

    // issue #260: copy / destination-in / destination-atop 在画笔层按 dab 矩形合成会清空方块像素,
    // 下发引擎时已等价降级 (BrushCompositeIds.forStroke), 这里同步从选择器隐藏, 避免"选了没效果"。
    val visibleCategories = remember(availableIds) { brushBlendCategories(availableIds) }
    val visibleEntries = remember(visibleCategories) { visibleCategories.flatMap { it.entries } }
    val quickIds = remember(visibleEntries) {
        BRUSH_BLEND_QUICK_IDS.filter { id -> visibleEntries.any { it.id == id } }
    }

    val categoryLabels = visibleCategories.associate { cat ->
        cat.id to stringResource(cat.labelRes)
    }
    val localizedLabels = visibleEntries.associate { entry ->
        entry.id to stringResource(entry.labelRes)
    }

    val trimmedQuery = searchQuery.trim()
    val rows: List<BlendPickerRow> = remember(trimmedQuery, selectedCategoryId, categoryLabels, localizedLabels) {
        if (trimmedQuery.isNotEmpty()) {
            val q = trimmedQuery.lowercase()
            visibleEntries.mapNotNull { entry ->
                val label = localizedLabels[entry.id] ?: entry.englishName
                val matched = label.lowercase().contains(q) ||
                    entry.englishName.lowercase().contains(q) ||
                    entry.id.lowercase().contains(q)
                if (matched) BlendPickerRow.EntryItem(entry, label) else null
            }
        } else {
            val cats = if (selectedCategoryId == null) {
                visibleCategories
            } else {
                visibleCategories.filter { it.id == selectedCategoryId }
            }
            buildList {
                for (cat in cats) {
                    if (selectedCategoryId == null) {
                        add(BlendPickerRow.CategoryHeader(cat.id, categoryLabels[cat.id].orEmpty()))
                    }
                    for (entry in cat.entries) {
                        add(BlendPickerRow.EntryItem(entry, localizedLabels[entry.id] ?: entry.englishName))
                    }
                }
            }
        }
    }

    val selectedRowIndex = remember(rows, canonicalCurrent) {
        rows.indexOfFirst { it is BlendPickerRow.EntryItem && it.entry.id == canonicalCurrent }
    }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (selectedRowIndex > 1) {
            listState.scrollToItem((selectedRowIndex - 2).coerceAtLeast(0))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        inputGuard()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.scrim)
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .fillMaxHeight(0.82f)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.panel))
                    .background(colors.panel)
                    .clickable(enabled = false) {}
                    .padding(18.dp),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(Res.string.blend_picker_title),
                            color = colors.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        RevoIconButton(
                            stringResource(Res.string.common_close), onDismiss, size = 30.dp, iconSize = 16.dp,
                        ) { _, size ->
                            Icon(painterResource(Res.drawable.ic_x), null, Modifier.size(size), colors.subText)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Search Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                            .background(colors.panelHi)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_search),
                            contentDescription = null,
                            tint = colors.subText,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(Res.string.blend_picker_search_hint),
                                    color = colors.subText.copy(alpha = 0.65f),
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = colors.text, fontSize = 13.sp),
                                cursorBrush = SolidColor(colors.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_x),
                                contentDescription = null,
                                tint = colors.subText,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable(interactionSource = null, indication = null) { searchQuery = "" },
                            )
                        }
                    }

                    if (trimmedQuery.isEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))

                        // Quick Picks
                        Text(
                            text = stringResource(Res.string.blend_picker_quick_label),
                            color = colors.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(end = 4.dp),
                        ) {
                            items(quickIds) { quickId ->
                                val isSelected = quickId == canonicalCurrent
                                val qEntry = findBrushBlendEntry(quickId)
                                val qLabel = qEntry?.labelRes?.let { stringResource(it) } ?: quickId
                                val chipInteraction = remember(quickId) { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .pressScale(chipInteraction, pressedScale = 0.94f)
                                        .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                                        .background(if (isSelected) colors.accent else colors.panelHi)
                                        .clickable(interactionSource = chipInteraction, indication = null) {
                                            onSelect(quickId)
                                            onDismiss()
                                        }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = qLabel,
                                        color = if (isSelected) colors.onAccent else colors.text,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Category Filter Chips
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(end = 4.dp),
                        ) {
                            item(key = "ALL") {
                                val active = selectedCategoryId == null
                                BlendCategoryChip(
                                    label = stringResource(Res.string.blend_picker_all_category),
                                    selected = active,
                                    onClick = { selectedCategoryId = null },
                                )
                            }
                            items(visibleCategories, key = { it.id }) { cat ->
                                val active = selectedCategoryId == cat.id
                                BlendCategoryChip(
                                    label = categoryLabels[cat.id].orEmpty(),
                                    selected = active,
                                    onClick = { selectedCategoryId = if (active) null else cat.id },
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.8.dp)
                            .background(colors.text.copy(alpha = 0.06f)),
                    )

                    // Blend Mode List
                    if (rows.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(Res.string.blend_picker_empty),
                                color = colors.subText,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                            items(
                                items = rows,
                                key = { row ->
                                    when (row) {
                                        is BlendPickerRow.CategoryHeader -> "hdr_${row.id}"
                                        is BlendPickerRow.EntryItem -> "op_${row.entry.id}"
                                    }
                                },
                            ) { row ->
                                when (row) {
                                    is BlendPickerRow.CategoryHeader -> {
                                        Text(
                                            text = row.label,
                                            color = colors.subText.copy(alpha = 0.72f),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.4.sp,
                                            modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp),
                                        )
                                    }
                                    is BlendPickerRow.EntryItem -> {
                                        val entry = row.entry
                                        val isSelected = entry.id == canonicalCurrent
                                        val hintText = entry.hintRes?.let { stringResource(it) }
                                        val rowInteraction = remember(entry.id) { MutableInteractionSource() }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .pressScale(rowInteraction, pressedScale = 0.98f)
                                                .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                                                .background(
                                                    if (isSelected) colors.accent.copy(alpha = 0.14f)
                                                    else Color.Transparent,
                                                )
                                                .clickable(interactionSource = rowInteraction, indication = null) {
                                                    onSelect(entry.id)
                                                    onDismiss()
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                painter = painterResource(brushBlendModeIconRes(entry.id)),
                                                contentDescription = null,
                                                tint = if (isSelected) colors.accent else colors.icon,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Text(
                                                        text = row.localizedLabel,
                                                        color = if (isSelected) colors.accent else colors.text,
                                                        fontSize = 13.sp,
                                                        fontWeight = if (isSelected) {
                                                            FontWeight.SemiBold
                                                        } else FontWeight.Normal,
                                                    )
                                                    when {
                                                        entry.isBrushUnsupported -> BlendBadge(
                                                            text = stringResource(
                                                                Res.string.blend_badge_brush_unsupported,
                                                            ),
                                                            tint = colors.subText,
                                                        )
                                                        entry.isBrushSpecial -> BlendBadge(
                                                            text = stringResource(Res.string.blend_badge_brush_special),
                                                            tint = colors.accent,
                                                        )
                                                    }
                                                }
                                                val translated = !row.localizedLabel.equals(
                                                    entry.englishName, ignoreCase = true,
                                                )
                                                val meta = if (translated) {
                                                    "${entry.englishName} · ${entry.id}"
                                                } else {
                                                    entry.id
                                                }
                                                Text(
                                                    text = if (hintText != null) "$meta · $hintText" else meta,
                                                    color = colors.subText,
                                                    fontSize = 10.5.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (isSelected) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Icon(
                                                    painter = painterResource(Res.drawable.ic_check),
                                                    contentDescription = null,
                                                    tint = colors.accent,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            }
                            RevoTopRightScrollIndicator(
                                listState = listState,
                                topPadding = 6.dp,
                                endPadding = 2.dp,
                                minOverflowRatio = 0.75f,
                                minOverflowDp = 180.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlendCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .pressScale(interaction, pressedScale = 0.94f)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .background(if (selected) colors.accent.copy(alpha = 0.16f) else colors.panelHi)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.accent else colors.subText,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** 混合模式小徽标: 笔刷专用 / 画笔不适用 */
@Composable
private fun BlendBadge(text: String, tint: Color) {
    Text(
        text = text,
        color = tint,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
            .background(tint.copy(alpha = 0.16f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}
