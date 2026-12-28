// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

data class StudioGuides(
    val config: DrawingGuideConfig = DrawingGuideConfig(assistedDrawing = true),
    val composition: Set<CompositionGuide> = emptySet(),
    val horizon: Float = .5f,
) {
    fun resolve(width: Int, height: Int): DrawingGuideConfig {
        if (config.mode != GuideMode.PERSPECTIVE) return config
        val point = Point2D(config.gridOffsetX * width, config.gridOffsetY * height)
        return config.copy(perspectiveVanishingPoints = listOf(point))
    }
}

@Composable
fun StudioGuidesDialog(state: StudioState, dismiss: () -> Unit) {
    // Live preview. Cancel, Escape or a click outside restores the original values.
    val original = remember { state.guides }
    val cancel = {
        state.guides = original
        dismiss()
    }
    var shapeTab by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(state.quickShapeOptions) }
    RevoDialogSurface(cancel, maxWidth = 570.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RevoSegmentedBar(
                listOf(stringResource(Res.string.guides_title), stringResource(Res.string.quick_shape_setting)),
                if (shapeTab) 1 else 0, { shapeTab = it == 1 },
            )
            // Keep the actions accessible even in a short window and give each page its own scroll position.
            val guidesScroll = rememberScrollState()
            val shapeScroll = rememberScrollState()
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(if (shapeTab) shapeScroll else guidesScroll),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (shapeTab) {
                    PaintingQuickShapeSettings(draft, useShift = true) { draft = it }
                } else {
                    GuideOptions(state)
                }
            }
            Row(Modifier.fillMaxWidth()) {
                RevoTextButton({
                    if (shapeTab) draft = QuickShapeOptions() else state.guides = StudioGuides()
                }) { Text(stringResource(Res.string.guides_reset)) }
                Spacer(Modifier.weight(1f))
                RevoTextButton(cancel) { Text(stringResource(Res.string.cancel)) }
                RevoButton({
                    state.quickShapeOptions = draft
                    dismiss()
                }) { Text(stringResource(Res.string.confirm)) }
            }
        }
    }
}

@Composable
private fun GuideOptions(state: StudioState) {
    val guides = state.guides
    val config = guides.config
    val colors = RevoTheme.colors
    fun apply(next: DrawingGuideConfig) {
        state.guides = state.guides.copy(config = next)
    }
    val labels = listOf(
        Res.string.guides_none, Res.string.guides_grid, Res.string.guides_iso,
        Res.string.guides_perspective, Res.string.guides_symmetry,
    )
    RevoSegmentedBar(
        labels.map { stringResource(it) }, config.mode.ordinal,
        { apply(config.copy(mode = GuideMode.entries[it])) },
    )
    if (config.mode != GuideMode.OFF) DrawingOptions(config, ::apply)
    Text(stringResource(Res.string.guides_composition), fontWeight = FontWeight.Medium, color = colors.text)
    val composition = listOf(
        Res.string.guides_thirds, Res.string.guides_center, Res.string.guides_golden,
        Res.string.guides_diagonal, Res.string.guides_safe, Res.string.guides_horizon,
    )
    for (row in CompositionGuide.entries.chunked(3)) {
        Row(Modifier.fillMaxWidth()) {
            for (item in row) {
                val enabled = item in guides.composition
                GuideToggle(
                    stringResource(composition[item.ordinal]), enabled, Modifier.weight(1f),
                ) {
                    val next = if (it) guides.composition + item else guides.composition - item
                    state.guides = guides.copy(composition = next)
                }
            }
        }
    }
    if (CompositionGuide.HORIZON in guides.composition) {
        StudioIntegerSlider(stringResource(Res.string.guides_horizon), guides.horizon * 100, 0f..100f, "%") {
            state.guides = guides.copy(horizon = it / 100)
        }
    }
    if (config.mode != GuideMode.OFF || guides.composition.isNotEmpty()) {
        StudioIntegerSlider(stringResource(Res.string.guides_intensity), config.opacity * 100, 5f..100f, "%") {
            apply(config.copy(opacity = it / 100))
        }
    }
}

@Composable
private fun DrawingOptions(config: DrawingGuideConfig, apply: (DrawingGuideConfig) -> Unit) {
    val mirror = config.mode == GuideMode.SYMMETRY
    val perspective = config.mode == GuideMode.PERSPECTIVE
    if (mirror) {
        val types = listOf(
            Res.string.guides_vertical, Res.string.guides_horizontal,
            Res.string.guides_rotation, Res.string.guides_kaleidoscope,
        )
        RevoSegmentedBar(
            types.map { stringResource(it) }, config.symmetryType.ordinal,
            { apply(config.copy(symmetryType = SymmetryType.entries[it])) },
        )
        if (config.symmetryType == SymmetryType.ROTATIONAL || config.symmetryType == SymmetryType.KALEIDOSCOPE) {
            StudioIntegerSlider(stringResource(Res.string.guides_rays), config.symmetryRayCount.toFloat(), 2f..36f) {
                apply(config.copy(symmetryRayCount = it.roundToInt()))
            }
        }
    } else if (perspective) {
        StudioIntegerSlider(stringResource(Res.string.guides_rays), config.perspectiveRayCount.toFloat(), 6f..36f) {
            apply(config.copy(perspectiveRayCount = it.roundToInt()))
        }
    } else {
        StudioIntegerSlider(stringResource(Res.string.guides_spacing), config.gridSize, 8f..512f, " px") {
            apply(config.copy(gridSize = it))
        }
    }
    if (!perspective) {
        val angle = if (mirror) config.symmetryRotationDeg else config.gridRotationDeg
        StudioIntegerSlider(stringResource(Res.string.guides_angle), angle, 0f..(if (mirror) 360f else 180f), "°") {
            apply(if (mirror) config.copy(symmetryRotationDeg = it) else config.copy(gridRotationDeg = it))
        }
    }
    val x = if (mirror) config.symmetryCenterX else config.gridOffsetX
    val y = if (mirror) config.symmetryCenterY else config.gridOffsetY
    StudioIntegerSlider(stringResource(Res.string.guides_origin_x), x * 100, 1f..99f, "%") {
        apply(if (mirror) config.copy(symmetryCenterX = it / 100) else config.copy(gridOffsetX = it / 100))
    }
    StudioIntegerSlider(stringResource(Res.string.guides_origin_y), y * 100, 1f..99f, "%") {
        apply(if (mirror) config.copy(symmetryCenterY = it / 100) else config.copy(gridOffsetY = it / 100))
    }
    val label = if (mirror) Res.string.guides_sym_draw else Res.string.guides_assist
    GuideToggle(stringResource(label), config.assistedDrawing) { apply(config.copy(assistedDrawing = it)) }
    Text(
        stringResource(if (mirror) Res.string.guides_sym_hint else Res.string.guides_snap_hint),
        fontSize = 12.sp, color = RevoTheme.colors.subText,
    )
}

@Composable
private fun GuideToggle(text: String, enabled: Boolean, modifier: Modifier = Modifier, update: (Boolean) -> Unit) {
    Row(modifier.clickable { update(!enabled) }, verticalAlignment = Alignment.CenterVertically) {
        RevoCheckbox(enabled, update)
        Spacer(Modifier.width(6.dp))
        Text(text, color = RevoTheme.colors.text, fontSize = 13.sp)
    }
}
