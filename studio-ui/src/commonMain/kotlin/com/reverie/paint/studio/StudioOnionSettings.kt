// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.OnionDecayMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun FrameModePicker(display: FrameDisplay, onDisplay: (FrameDisplay) -> Unit) {
    val labels = listOf(Res.string.frame_all, Res.string.frame_current, Res.string.onion)
    RevoSegmentedBar(
        labels.map { stringResource(it) }, display.mode.ordinal,
        { onDisplay(display.copy(mode = FrameMode.entries[it], solo = null)) }, Modifier.width(288.dp),
    )
}

@Composable
fun OnionSettingsDialog(state: StudioState, dismiss: () -> Unit, apply: (OnionSettings) -> Unit) {
    val initial = if (state.animation.timeline != null) state.animation.onionSettings else state.flipbook.display.onion
    RevoDialogSurface(dismiss, maxWidth = 480.dp) {
        OnionSettingsContent(initial, dismiss, state, apply)
    }
}

@Composable
internal fun OnionSettingsContent(
    initial: OnionSettings,
    dismiss: () -> Unit,
    state: StudioState? = null,
    apply: (OnionSettings) -> Unit,
) {
    // Sliders edit a draft. Apply performs just one full-canvas refresh.
    val timeline = state?.animation?.timeline != null
    var draft by remember(initial, timeline) { mutableStateOf(initial) }
    val colors = RevoTheme.colors
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(Res.string.onion_settings), color = colors.text,
                fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
            )
            Text(stringResource(Res.string.onion_hint), color = colors.subText, fontSize = 13.sp)
            if (timeline) {
                val choices = listOf(Res.string.timeline_onion_time, Res.string.timeline_onion_keys)
                RevoSegmentedBar(
                    choices.map { stringResource(it) }, if (draft.keyframesOnly) 1 else 0,
                    { draft = draft.copy(keyframesOnly = it == 1) },
                )
                val caption = if (draft.keyframesOnly) Res.string.timeline_onion_keys_hint
                    else Res.string.timeline_onion_time_hint
                Text(stringResource(caption), color = colors.subText, fontSize = 12.sp)
            }
            val range = 0f..OnionSettings.MAX_NEIGHBORS.toFloat()
            StudioIntegerSlider(stringResource(Res.string.onion_previous), draft.previous.toFloat(), range) {
                draft = draft.copy(previous = it.toInt())
            }
            StudioIntegerSlider(stringResource(Res.string.onion_next), draft.next.toFloat(), range) {
                draft = draft.copy(next = it.toInt())
            }
            StudioIntegerSlider(stringResource(Res.string.opacity), draft.opacity * 100f / 255, 0f..100f, "%") {
                draft = draft.copy(opacity = (it.toInt() * 255 + 50) / 100)
            }
            StudioIntegerSlider(stringResource(Res.string.onion_tint), draft.tint.toFloat(), 0f..100f, "%") {
                draft = draft.copy(tint = it.toInt())
            }
            Text(stringResource(Res.string.onion_decay), color = colors.text, fontSize = 13.sp)
            val curves = listOf(Res.string.onion_linear, Res.string.onion_smooth, Res.string.onion_constant)
            RevoSegmentedBar(
                curves.map { stringResource(it) }, draft.decay.ordinal,
                { draft = draft.copy(decay = OnionDecayMode.entries[it]) },
            )
            if (timeline) {
                Text(stringResource(Res.string.timeline_onion_pins), color = colors.subText, fontSize = 12.sp)
            } else if (state != null) StudioCompositionGuides(state)
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RevoTextButton({ draft = OnionSettings() }) { Text(stringResource(Res.string.onion_reset)) }
            RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
            RevoButton({ apply(draft) }) { Text(stringResource(Res.string.onion_apply)) }
        }
    }
}
