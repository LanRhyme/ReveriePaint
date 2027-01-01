// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import com.reverie.paint.studio.paintingPlural
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.*
import com.reverie.paint.studio.PaintNumberField
import com.reverie.paint.studio.NumberInputSpec
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.*

// The Android host leaves this unspecified and uses its native paragraph metrics.
internal val LocalCreationLineHeight = staticCompositionLocalOf { TextUnit.Unspecified }

@Composable
internal fun CreationLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit,
    fontWeight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val body = LocalTextStyle.current
    val line = LocalCreationLineHeight.current
    // Skia adds font-dependent leading to explicit line heights for fallback glyphs.
    // Center the natural text inside the theme line, allowing taller glyphs to expand it.
    val frame = if (line.isSp) {
        modifier.heightIn(min = with(LocalDensity.current) { line.toDp() }).wrapContentHeight()
    } else modifier
    Text(
        text, frame, color = color, fontSize = fontSize, fontWeight = fontWeight,
        maxLines = maxLines, overflow = overflow,
        style = if (line.isSp) body.copy(lineHeight = TextUnit.Unspecified) else body,
    )
}

@Composable
fun CanvasPresetList(
    presets: List<CanvasPresetItem>,
    maxLayersFor: (Int, Int) -> Int,
    large: (Int, Int) -> Boolean,
    state: LazyListState,
    width: Int,
    height: Int,
    selectedPaper: CanvasPresetItem?,
    paperModifier: Modifier,
    onSelect: (CanvasPresetItem) -> Unit,
    onDelete: (CanvasPresetItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (presets.isEmpty()) {
        SavedPresetsEmptyState(modifier.fillMaxHeight())
        return
    }
    Box(modifier.fillMaxHeight()) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            items(presets, key = { it.id }) { item ->
                val selected = item == selectedPaper
                CanvasPresetCard(
                    item = item,
                    large = large,
                    isSelected = selected,
                    paperModifier = if (selected) paperModifier else Modifier,
                    frameWidth = if (selected) width else item.width,
                    frameHeight = if (selected) height else item.height,
                    maxLayers = remember(item.width, item.height) {
                        maxLayersFor(item.width, item.height)
                    },
                    onClick = { onSelect(item) },
                    onDelete = if (item.isCustom) ({ onDelete(item) }) else null,
                )
            }
        }
        RevoTopRightScrollIndicator(listState = state)
    }
}

@Composable
fun PaperCanvasPreview(
    widthVal: Int,
    heightVal: Int,
    maxLayers: Int,
    onOrientationChange: (Boolean) -> Unit,
    infinite: Boolean,
    ratioLabel: String,
    lowLayerHint: StringResource = Res.string.create_layer_warning_low,
    paperModifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().background(colors.panel, RevoSmoothCornerShape(RevoTheme.corners.card))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PaperThumbnail(
            widthVal, heightVal,
            modifier = Modifier.weight(0.38f).height(110.dp)
                .background(colors.panelHi, RevoSmoothCornerShape(RevoTheme.corners.md)).padding(14.dp),
            highlighted = true,
            infinite = infinite,
            paperModifier = paperModifier,
            preview = true,
        )
        Column(Modifier.weight(0.62f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CreationLabel(
                if (infinite) stringResource(Res.string.infinite_canvas_name) else ratioLabel,
                color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            CreationLabel(
                "$widthVal × $heightVal px",
                color = colors.text, fontWeight = FontWeight.Medium, fontSize = 13.sp,
            )
            val limited = !infinite && maxLayers in 1..9
            if (infinite || maxLayers > 0) {
                CreationLabel(
                    if (infinite) stringResource(Res.string.create_initial_frame)
                    else paintingPlural(Res.plurals.create_max_layers_desc, maxLayers, maxLayers),
                    color = if (limited) colors.warning else colors.subText,
                    fontSize = 12.sp,
                )
            }
            if (limited) {
                CreationLabel(stringResource(lowLayerHint), color = colors.warning, fontSize = 11.sp)
            }
            RevoSegmentedBar(
                count = 2,
                selectedIndex = if (widthVal >= heightVal) 0 else 1,
                onSelect = { onOrientationChange(it == 0) },
                modifier = Modifier.fillMaxWidth().height(34.dp),
                trackCornerRadius = RevoTheme.corners.card,
                pillCornerRadius = RevoTheme.corners.lg,
                trackPadding = 2.dp,
            ) { index, active ->
                val label = if (index == 0) {
                    Res.string.create_orientation_landscape
                } else {
                    Res.string.create_orientation_portrait
                }
                Text(
                    stringResource(label),
                    color = if (active) colors.onAccent else colors.subText,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PaperThumbnail(
    width: Int,
    height: Int,
    modifier: Modifier,
    highlighted: Boolean,
    infinite: Boolean,
    paperModifier: Modifier,
    preview: Boolean = false,
) {
    val colors = RevoTheme.colors
    val ink by animateColorAsState(
        if (highlighted) colors.accent else colors.subText, RevoTheme.motion.effects(), label = "presetInk",
    )
    val ratio = width.coerceAtLeast(1).toFloat() / height.coerceAtLeast(1)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        if (infinite) {
            Icon(
                painterResource(Res.drawable.ic_infinity), null,
                paperModifier.size(minOf(maxWidth, maxHeight)), tint = ink,
            )
            return@BoxWithConstraints
        }
        val shape = RevoSmoothCornerShape(if (preview) RevoTheme.corners.md else RevoTheme.corners.xs)
        val stroke = if (preview) 1.5.dp else .5.dp
        Box(
            paperModifier
                .background(ink.copy(alpha = if (highlighted) 0.18f else 0.08f), shape)
                .border(stroke, ink.copy(alpha = if (highlighted) 0.9f else 0.5f), shape)
                .revoResize(Alignment.Center, durationMillis = 255, enabled = preview)
                .size(
                    minOf(maxWidth, maxHeight * ratio).coerceAtLeast(2.dp),
                    minOf(maxHeight, maxWidth / ratio).coerceAtLeast(2.dp),
                ),
        )
    }
}

@Composable
fun CanvasDimensionsCard(
    unit: CanvasUnit,
    onUnitChange: (CanvasUnit) -> Unit,
    width: String,
    onWidthChange: (String) -> Unit,
    height: String,
    onHeightChange: (String) -> Unit,
    ppi: String,
    onPpiChange: (String) -> Unit,
    convertedHint: String,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RevoTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
            .background(colors.panel)
            .padding(16.dp)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            CreationLabel(
                stringResource(Res.string.create_size_and_res),
                modifier = Modifier.padding(end = 8.dp),
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
            RevoSegmentedBar(
                count = CanvasUnit.entries.size,
                selectedIndex = unit.ordinal,
                onSelect = { onUnitChange(CanvasUnit.entries[it]) },
                modifier = Modifier.width(144.dp).height(32.dp),
                trackPadding = 2.dp,
            ) { index, active ->
                Text(
                    CanvasUnit.entries[index].symbol,
                    color = if (active) colors.onAccent else colors.subText,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SizeInputField(
                label = stringResource(Res.string.create_width),
                unit = unit,
                dpi = ppi.toIntOrNull() ?: 300,
                value = width,
                onValueChange = onWidthChange,
                modifier = Modifier.weight(1f)
            )
            RevoIconButton(
                description = stringResource(Res.string.create_swap_dimensions),
                onClick = onSwap,
                modifier = Modifier.align(Alignment.Bottom).padding(bottom = 7.dp),
                size = 36.dp,
                iconSize = 18.dp,
                tint = colors.accent,
            ) { tint, size ->
                Icon(painterResource(Res.drawable.ic_flip_horizontal), null, Modifier.size(size), tint)
            }
            SizeInputField(
                label = stringResource(Res.string.create_height),
                unit = unit,
                dpi = ppi.toIntOrNull() ?: 300,
                value = height,
                onValueChange = onHeightChange,
                modifier = Modifier.weight(1f)
            )
        }

        if (convertedHint.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            CreationLabel(
                text = convertedHint,
                color = colors.subText,
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        Spacer(Modifier.height(12.dp))

        // DPI Row: Label & Direct Number Input Field
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CreationLabel(stringResource(Res.string.create_dpi_label), color = colors.subText, fontSize = 12.sp)

            Row(
                modifier = Modifier
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(colors.panelHi)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val line = LocalCreationLineHeight.current
                val field = Modifier.width(46.dp).heightIn(min = 24.dp)
                // Align the readout with the unit without changing the number pad's text style.
                PaintNumberField(
                    NumberInputSpec(ppi, MIN_CANVAS_DPI.toDouble()..MAX_CANVAS_DPI.toDouble(), unit = "DPI"),
                    if (line.isSp) field.height(with(LocalDensity.current) { line.toDp() })
                        .wrapContentHeight(unbounded = true) else field,
                ) { onPpiChange(it.toInt().toString()) }
                CreationLabel(
                    text = "DPI",
                    color = colors.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // DPI Quick Preset Chips: 72, 150, 300, 350, 600
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(72, 150, 300, 350, 600).forEach { ppiOption ->
                val isSelected = ppi == ppiOption.toString()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                        .background(if (isSelected) colors.accent else colors.panelHi)
                        .clickable { onPpiChange(ppiOption.toString()) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CreationLabel(
                        "$ppiOption",
                        color = if (isSelected) colors.onAccent else colors.text,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
fun CreateButton(onCreate: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    RevoTextButton(onClick = onCreate, enabled = enabled, modifier = modifier.heightIn(min = 48.dp), primary = true) {
        CreationLabel(stringResource(Res.string.create_title), fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun CreateCanvasActions(
    onSavePreset: () -> Unit, onCreate: () -> Unit, enabled: Boolean = true, allowSave: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoTextButton(
            onClick = onSavePreset, enabled = enabled && allowSave,
            modifier = Modifier.weight(0.45f).heightIn(min = 48.dp),
            contentColor = RevoTheme.colors.text,
        ) {
            Icon(painterResource(Res.drawable.ic_bookmark_plus), null, Modifier.size(16.dp))
            CreationLabel(stringResource(Res.string.create_save_preset_btn), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        CreateButton(onCreate, Modifier.weight(0.55f), enabled)
    }
}

@Composable
private fun CanvasPresetCard(
    item: CanvasPresetItem,
    large: (Int, Int) -> Boolean,
    isSelected: Boolean,
    paperModifier: Modifier,
    frameWidth: Int,
    frameHeight: Int,
    maxLayers: Int,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = RevoTheme.colors
    val itemSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics { selected = isSelected }
            .pressScale(itemSource, pressedScale = 0.98f)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
            .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else colors.panel)
            .clickable(interactionSource = itemSource, indication = LocalIndication.current) { onClick() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PaperThumbnail(
            item.width, item.height,
            modifier = Modifier.size(44.dp)
                .background(colors.panelHi, RevoSmoothCornerShape(RevoTheme.corners.md)).padding(8.dp),
            highlighted = isSelected,
            infinite = item.isInfinite,
            paperModifier = paperModifier,
        )
        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CreationLabel(
                    text = item.name,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isSelected) colors.accent else colors.text,
                    fontSize = 15.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                )
                val isLargePreset = remember(item.width, item.height) {
                    large(item.width, item.height)
                }
                if (item.isInfinite) {
                    RevoBadge(text = stringResource(Res.string.beta_badge), dense = true)
                } else if (isLargePreset) {
                    Box(
                        modifier = Modifier
                            .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                            .background(colors.warning.copy(alpha = 0.15f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        CreationLabel(
                            stringResource(Res.string.create_large_canvas_tag),
                            color = colors.warning,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            val description = if (item.isCustom && item.description.isBlank()) {
                stringResource(Res.string.create_custom_preset_desc_format, item.name)
            } else item.description
            if (description.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                CreationLabel(
                    text = description,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.subText,
                    fontSize = 12.sp,
                    maxLines = if (item.isInfinite) 2 else 1,
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(horizontalAlignment = Alignment.End) {
            CreationLabel(
                text = "$frameWidth × $frameHeight",
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(3.dp))
            CreationLabel(
                text = when {
                    item.isInfinite -> stringResource(Res.string.create_initial_frame)
                    maxLayers <= 0 -> stringResource(Res.string.create_over_budget)
                    else -> paintingPlural(Res.plurals.create_preset_stat_format, maxLayers, item.defaultPpi, maxLayers)
                },
                color = if (!item.isInfinite && maxLayers <= 0) colors.warning else colors.subText,
                fontSize = 11.sp
            )
        }

        if (onDelete != null) {
            Spacer(Modifier.width(6.dp))
            RevoIconButton(
                description = stringResource(Res.string.create_preset_delete_title),
                onClick = onDelete,
                size = 32.dp,
                iconSize = 16.dp,
                tint = colors.subText,
            ) { tint, size ->
                Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(size), tint)
            }
        }
    }
}

@Composable
private fun SavedPresetsEmptyState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        RevoEmptyState(
            title = stringResource(Res.string.create_no_saved_presets_title),
            description = stringResource(Res.string.create_no_saved_presets_desc),
            icon = { Icon(painterResource(Res.drawable.ic_bookmark_plus), null, Modifier.size(24.dp)) },
        )
    }
}

@Composable
fun SegmentedTabSwitcher(
    tabs: List<String>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RevoTheme.colors
    RevoSegmentedBar(
        count = tabs.size,
        selectedIndex = selectedIndex,
        onSelect = onTabSelected,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp),
        trackColor = if (RevoTheme.current.dark) colors.panelHi else colors.panel,
        pillColor = colors.accent,
        trackCornerRadius = RevoTheme.corners.card,
        pillCornerRadius = RevoTheme.corners.lg,
        trackPadding = 3.dp,
    ) { index, isActive ->
        Text(
            text = tabs[index],
            overflow = TextOverflow.Ellipsis,
            color = if (isActive) colors.onAccent else colors.subText,
            fontSize = 12.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SizeInputField(
    label: String,
    unit: CanvasUnit,
    dpi: Int,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val allowDecimal = unit != CanvasUnit.PX
    val colors = RevoTheme.colors
    Column(modifier = modifier) {
        CreationLabel(
            "$label · ${unit.symbol}", color = colors.subText, fontSize = 11.sp,
            modifier = Modifier.padding(start = 4.dp),
        )
        Spacer(Modifier.height(4.dp))
        val min = pxToUnit(MIN_CANVAS_SIZE.toDouble(), unit, dpi)
        val max = pxToUnit(MAX_CANVAS_SIZE.toDouble(), unit, dpi)
        PaintNumberField(
            NumberInputSpec(value, min..max, if (allowDecimal) 5 else 0, unit.symbol),
            Modifier.fillMaxWidth().heightIn(min = 52.dp),
            fontSize = 16.sp,
            filled = true,
        ) { onValueChange(it.toString().removeSuffix(".0")) }
    }
}

@Composable
fun CanvasCreateHeader(
    wide: Boolean, showActionLabels: Boolean, goBack: () -> Unit,
    sectionBar: @Composable (Modifier) -> Unit, actions: @Composable RowScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RevoIconButton(stringResource(Res.string.common_back), goBack, size = 36.dp, iconSize = 18.dp) {
                    tint, size -> Icon(painterResource(Res.drawable.ic_arrow_left), null, Modifier.size(size), tint)
            }
            Text(
                stringResource(Res.string.create_title),
                color = colors.text,
                fontSize = if (wide && !showActionLabels) 17.sp else 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (wide) sectionBar(Modifier.width(if (showActionLabels) 332.dp else 268.dp))
        Row(
            modifier = if (wide) Modifier.weight(1f) else Modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            actions()
        }
    }
    if (!wide) sectionBar(Modifier.fillMaxWidth())
}
