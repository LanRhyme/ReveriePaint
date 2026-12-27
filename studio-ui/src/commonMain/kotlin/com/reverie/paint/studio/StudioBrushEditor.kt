// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoButton
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

private enum class EditorTab(val title: StringResource, val icon: DrawableResource) {
    General(Res.string.brush_studio_tab_general, Res.drawable.ic_sliders),
    Tip(Res.string.brush_studio_tab_tip, Res.drawable.ic_pencil),
    Stroke(Res.string.brush_studio_tab_stroke, Res.drawable.ic_brush_quick),
}

@Composable
fun StudioBrushPanel(state: StudioState) {
    val hasLibrary = state.presets.names.isNotEmpty()
    var editing by remember(hasLibrary) { mutableStateOf(!hasLibrary) }
    if (!hasLibrary) {
        StudioBrushEditor(state)
        return
    }
    Column(Modifier.fillMaxSize().background(RevoTheme.colors.bg)) {
        if (editing) {
            PaintingLayerHeading(
                state.activePreset?.name ?: stringResource(Res.string.preset_edit),
                stringResource(Res.string.preset_library),
            ) { editing = false }
            StudioBrushEditor(state)
        } else {
            StudioPresetBrowser(state) { editing = true }
        }
    }
}

@Composable
private fun StudioBrushEditor(state: StudioState) {
    val preset = state.activePreset
    var current by remember { mutableStateOf(EditorTab.General) }
    BoxWithConstraints(Modifier.fillMaxSize().background(RevoTheme.colors.bg)) {
        val wide = maxWidth >= 600.dp
        @Composable
        fun Tabs() {
            PaintingBrushTabs(
                EditorTab.entries, current, { current = it }, wide,
                title = { stringResource(it.title) }, icon = { painterResource(it.icon) },
            )
        }
        Row(Modifier.fillMaxSize()) {
            if (wide) Tabs()
            Column(Modifier.weight(1f)) {
                if (!wide) Tabs()
                key(current) {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when (current) {
                            EditorTab.General -> {
                                PaintingBrushBasics(
                                    state.diameter.toDouble(), state.opacity.toDouble(), preset?.flow?.toDouble(),
                                    1.0, 512.0,
                                    { state.diameter = it.toFloat() },
                                    { state.opacity = it.toFloat() },
                                    { state.presets.active = preset?.copy(flow = it.toFloat()) },
                                ) { label, value, min, max, percent, change ->
                                    BrushParameter(
                                        state, label, value.toFloat(), min.toFloat()..max.toFloat(),
                                        if (percent) "%" else " px",
                                    ) { change(it.toDouble()) }
                                }
                                BrushChoices(state)
                            }
                            EditorTab.Tip -> {
                                if (preset != null && preset.spacing > 0f) {
                                    TipGeometry(
                                        state, 1f, 0, preset.angle, preset.spacing,
                                        { state.presets.active = preset.copy(angle = it) },
                                        { state.presets.active = preset.copy(spacing = it) },
                                    )
                                } else if (state.stamps.current != null) {
                                    StampGeometry(state)
                                } else if (state.kritaAvailable && preset == null) {
                                    KritaGeometry(state)
                                }
                                BrushChoices(state, showKrita = state.stamps.current != null || preset != null)
                            }
                            EditorTab.Stroke -> StudioGroupCard(stringResource(Res.string.brush_studio_tab_stroke)) {
                                StudioSmoothing(state)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrushParameter(
    state: StudioState, title: String, value: Float, range: ClosedFloatingPointRange<Float>,
    suffix: String, change: (Float) -> Unit,
) {
    var input by remember { mutableStateOf(false) }
    val scale = if (suffix == "%") 100f else 1f
    val number = (value * scale).roundToInt().toString()
    PaintingBrushParameter(
        title, value.toDouble(), range.start.toDouble(), range.endInclusive.toDouble(), number + suffix,
        { input = true }, { change(it.toFloat()) },
    )
    if (input) {
        val low = (range.start * scale).roundToInt()
        val high = (range.endInclusive * scale).roundToInt()
        NameDialog(
            state, "$title ($low–$high$suffix)", number, { input = false },
            { text -> text.toFloatOrNull()?.let { it / scale in range } == true },
        ) {
            change(it.toFloat() / scale)
            input = false
        }
    }
}

@Composable
private fun KritaGeometry(state: StudioState) {
    val tip = state.autoTip
    if (state.tip != BrushTip.Krita) {
        RevoButton(
            { state.chooseQuickBrush(BrushTip.Krita) }, modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(Res.string.tip_krita)) }
        return
    }
    StudioGroupCard(stringResource(Res.string.tip_krita)) {
        RevoSegmentedBar(
            KritaShape.entries.map { stringResource(it.title) }, tip.shape.ordinal,
            { state.autoTip = tip.copy(shape = KritaShape.entries[it]) }, Modifier.fillMaxWidth(),
        )
        BrushParameter(state, stringResource(Res.string.tip_hardness), tip.hardness, .01f..1f, "%") {
            state.autoTip = tip.copy(hardness = it)
        }
        BrushParameter(state, stringResource(Res.string.tip_ratio), tip.ratio, .08f..1f, "%") {
            state.autoTip = tip.copy(ratio = it)
        }
    }
    TipGeometry(
        state, tip.ratio, tip.shape.code, tip.angle, tip.spacing,
        { state.autoTip = tip.copy(angle = it) }, { state.autoTip = tip.copy(spacing = it) },
    )
}

@Composable
private fun StampGeometry(state: StudioState) {
    val stamp = state.stamps.current ?: return
    val ratio = stamp.height.toFloat() / stamp.width
    TipGeometry(state, ratio, 1, stamp.angle, stamp.spacing,
        { state.stamps.setAngle(it) }, { state.stamps.setSpacing(it) })
}

@Composable
private fun TipGeometry(
    state: StudioState, ratio: Float, shape: Int, angle: Float, spacing: Float,
    changeAngle: (Float) -> Unit, changeSpacing: (Float) -> Unit,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_geo_title)) {
        StudioAngleDial(
            angle, ratio, { changeAngle(if (it > 180f) it - 360f else it) },
            Modifier.align(Alignment.CenterHorizontally).size(104.dp), shape,
        )
        BrushParameter(state, stringResource(Res.string.tip_angle_editor), angle, StudioStamps.ANGLE, "°", changeAngle)
        BrushParameter(
            state, stringResource(Res.string.tip_spacing_editor), spacing, StudioStamps.SPACING, "%", changeSpacing,
        )
    }
}
