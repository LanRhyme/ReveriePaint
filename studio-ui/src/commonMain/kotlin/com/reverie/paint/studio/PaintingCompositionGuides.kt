// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.model.CompositionGuide
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private fun CompositionGuide.compositionLabel() = when (this) {
    CompositionGuide.NINE_GRID -> Res.string.anim_guide_nine_grid
    CompositionGuide.CENTER -> Res.string.anim_guide_center
    CompositionGuide.GOLDEN_RATIO -> Res.string.anim_guide_golden_ratio
    CompositionGuide.DIAGONALS -> Res.string.anim_guide_diagonals
    CompositionGuide.SAFE_FRAME -> Res.string.anim_guide_safe_frame
    CompositionGuide.HORIZON -> Res.string.anim_guide_horizon
}

@Composable
internal fun StudioCompositionGuides(state: StudioState) {
    var open by remember { mutableStateOf(false) }
    val settings = state.guides
    val active = settings.composition
    RevoSectionTitle(stringResource(Res.string.anim_guides_section), modifier = Modifier.padding(start = 12.dp))
    Row(
        Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(Res.string.anim_guides_title), color = RevoTheme.colors.text, fontSize = 13.sp)
        RevoChip(
            text = if (active.isEmpty()) stringResource(Res.string.anim_guides_configure)
                else stringResource(Res.string.anim_guides_count, active.size),
            onClick = { open = true }, selected = active.isNotEmpty(),
        )
    }
    if (open) PaintingCompositionGuidesDialog(
        active, settings.horizon,
        toggle = { guide ->
            val next = if (guide in active) active - guide else active + guide
            state.guides = state.guides.copy(composition = next)
        },
        move = { state.guides = state.guides.copy(horizon = it.coerceIn(0f, 1f)) },
        persist = {}, onDismiss = { open = false },
    )
}

@Composable
fun PaintingCompositionGuidesDialog(
    guides: Set<CompositionGuide>,
    horizon: Float,
    toggle: (CompositionGuide) -> Unit,
    move: (Float) -> Unit,
    persist: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(RevoTheme.corners.panel)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(shape)
                .background(RevoTheme.colors.panel)
                .glassBorder(shape)
                .verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            Text(
                text = stringResource(Res.string.anim_guides_title),
                color = RevoTheme.colors.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                CompositionGuide.entries.forEach { guide ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(RevoTheme.corners.sm))
                            .clickable { toggle(guide) }
                            .padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = guide in guides,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = Color(guide.colorArgb),
                                checkmarkColor = Color.White,
                                uncheckedColor = RevoTheme.colors.subText,
                            ),
                        )
                        Text(
                            text = stringResource(guide.compositionLabel()),
                            color = RevoTheme.colors.text,
                            fontSize = 14.sp,
                        )
                    }
                }
                if (CompositionGuide.HORIZON in guides) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(Res.string.anim_guide_horizon_position),
                            color = RevoTheme.colors.text,
                            fontSize = 13.sp,
                        )
                        GuideReadout(
                            "${(horizon * 100f).roundToInt()}%",
                            horizon, 0f..1f, "%", fontSize = 13.sp,
                        ) {
                            move(it)
                            persist()
                        }
                    }
                    RevoSlider(
                        value = horizon,
                        onValueChange = move,
                        onValueChangeFinished = persist,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(onClick = onDismiss, primary = true) {
                    Text(stringResource(Res.string.anim_guides_done))
                }
            }
        }
    }
}
