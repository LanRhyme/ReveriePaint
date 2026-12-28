// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.brushTipDisplayName
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

internal fun StudioPresets.tipItem(filename: String): BrushPatternItem =
    customMaskTips[filename]?.let { BrushPatternItem(filename, it, isCustom = true) }
        ?: BrushPatternItem(filename, brushTipDisplayName(filename))

/** Blank names denote the generated tip in the UI. Engine adapters own any wire-format sentinel. */
@Composable
fun PaintingBrushTipPicker(
    items: List<BrushPatternItem>,
    selected: String,
    onSelect: (String) -> Unit,
    dismiss: () -> Unit,
    automatic: Boolean,
    onImport: (() -> Unit)? = null,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    feedback: @Composable BoxScope.() -> Unit = {},
    thumbnail: @Composable (BrushPatternItem) -> Unit,
) {
    val label = stringResource(Res.string.brush_studio_prop_auto_vector)
    val tips = remember(items, automatic, label) {
        if (automatic) listOf(BrushPatternItem("", label)) + items else items
    }
    PaintingPatternPicker(
        tips, selected, onSelect, dismiss, onImport, textMain, textSub,
        title = stringResource(Res.string.brush_studio_tip_library_title),
        importLabel = stringResource(Res.string.brush_studio_tip_import_btn),
        feedback = feedback,
    ) {
        if (it.filename.isEmpty()) GeneratedMaskTip(0) else thumbnail(it)
    }
}

@Composable
private fun GeneratedMaskTip(shape: Int) {
    val outline = if (shape == 1) RectangleShape else CircleShape
    Box(Modifier.size(24.dp).background(RevoTheme.colors.text, outline))
}

/** Prefer imported brushes if the same asset name is also bundled. */
fun brushTipItems(builtins: List<String>, custom: Map<String, String>): List<BrushPatternItem> = buildList {
    val seen = mutableSetOf<String>()
    fun supported(name: String, svg: Boolean = false): Boolean {
        if (name.isBlank() || name.any { it.isISOControl() || it == '/' || it == '\\' }) return false
        return when (name.substringAfterLast('.').lowercase()) {
            "png", "jpg", "jpeg", "gbr", "gih" -> true
            "svg" -> svg
            else -> false
        }
    }
    custom.forEach { (file, label) ->
        if (supported(file) && seen.add(file)) add(BrushPatternItem(file, label, isCustom = true))
    }
    for (file in builtins.sorted()) {
        if (supported(file, svg = true) && seen.add(file)) add(BrushPatternItem(file, brushTipDisplayName(file)))
    }
}

@Composable
internal fun StudioBrushTipPicker(
    library: StudioPresets,
    selected: String,
    onSelect: (String) -> Unit,
    dismiss: () -> Unit,
    automatic: Boolean = false,
) {
    val items = remember(library.maskTips, library.customMaskTips) {
        brushTipItems(library.maskTips, library.customMaskTips)
    }
    val label = stringResource(Res.string.brush_studio_tip_import_btn)
    val importer = remember(library) { StudioPickerImport(library, pattern = false) }
    PaintingBrushTipPicker(
        items, selected, onSelect, dismiss, automatic = automatic, onImport = importer.action(label, onSelect),
        feedback = { importer.Notice(Modifier.align(Alignment.TopCenter)) },
    ) {
        PaintingPatternThumbnail(it.filename, it.displayName(), library.maskTipThumbnail)
    }
}

@Composable
fun PaintingMaskTip(
    filename: String,
    name: String?,
    shape: BrushValue<Int>,
    mode: BrushValue<String>,
    choose: () -> Unit,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    thumbnail: @Composable () -> Unit,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_masking_tip_section)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val preview = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier.size(48.dp)
                    .pressScale(preview)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                    .background(RevoTheme.colors.panelHi)
                    .clickable(interactionSource = preview, indication = null, onClick = choose)
                    .padding(2.dp),
                contentAlignment = Alignment.Center,
            ) {
                BrushAssetCheckerboard(
                    Modifier.fillMaxSize().clip(RevoSmoothCornerShape(RevoTheme.corners.sm)),
                )
                if (filename.isBlank()) GeneratedMaskTip(shape.value) else thumbnail()
            }
            Column(modifier = Modifier.weight(1f)) {
                val autoName = if (shape.value == 1) Res.string.brush_studio_tip_square
                else Res.string.brush_studio_masking_tip_default
                Text(
                    text = if (filename.isBlank()) stringResource(autoName) else name ?: brushTipDisplayName(filename),
                    color = textMain,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (filename.isNotBlank()) filename
                    else stringResource(Res.string.brush_studio_tip_preset_default),
                    color = textSub,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier.pressScale(interaction)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(RevoTheme.colors.panelHi)
                    .clickable(interactionSource = interaction, indication = null, onClick = choose)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(stringResource(Res.string.brush_studio_masking_tip_choose), color = textMain, fontSize = 11.5.sp)
            }
        }
        if (filename.isBlank()) {
            StudioInnerDivider()
            StudioSegmentedRow(
                label = stringResource(Res.string.brush_studio_tip_section_title),
                options = listOf(
                    0 to stringResource(Res.string.brush_studio_tip_round),
                    1 to stringResource(Res.string.brush_studio_tip_square),
                ),
                selected = shape.value,
                textMain = textMain,
                textSub = textSub,
                onSelect = shape.change,
            )
        }
        StudioInnerDivider()
        PaintingMaskBlend(mode)
    }
}

@Composable
fun PaintingMaskParameters(
    automatic: Boolean,
    ratio: BrushValue<Double>,
    spacing: BrushValue<Double>,
    angle: BrushValue<Double>,
    scatter: BrushValue<Double>,
    fade: BrushValue<Double>,
    bothAxes: BrushValue<Boolean>,
    flipX: BrushValue<Boolean>,
    flipY: BrushValue<Boolean>,
    slider: BrushValueSlider,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
) {
    PaintingMaskGeometry(
        ratio, spacing, angle, scatter, slider,
        softness = {
            PaintingBrushGate(if (automatic) null else stringResource(Res.string.brush_gate_auto_tip_only), textSub) {
                val label = if (automatic) Res.string.brush_studio_masking_fade
                else Res.string.brush_studio_masking_softness
                slider(stringResource(label), fade, 0.0, 1.0, "%")
            }
        },
        extras = {
            StudioSegmentedRow(
                label = stringResource(Res.string.brush_studio_scatter_axes),
                options = listOf(
                    1 to stringResource(Res.string.brush_studio_scatter_both),
                    0 to stringResource(Res.string.brush_studio_scatter_normal),
                ),
                selected = if (bothAxes.value) 1 else 0,
                textMain = textMain,
                textSub = textSub,
                onSelect = { bothAxes.change(it == 1) },
            )
            StudioInnerDivider()
            StudioSwitchItem(
                stringResource(Res.string.brush_studio_tip_flip_x), flipX.value, textMain,
                onCheckedChange = flipX.change,
            )
            StudioSwitchItem(
                stringResource(Res.string.brush_studio_tip_flip_y), flipY.value, textMain,
                onCheckedChange = flipY.change,
            )
        },
    )
}
