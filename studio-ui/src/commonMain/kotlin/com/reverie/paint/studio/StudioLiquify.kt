// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.LiquifyPath
import com.reverie.paint.model.LiquifyProfessional
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class WarpMode(val id: Int, val title: StringResource) {
    Push(LiquifyPath.MODE_PUSH, Res.string.liquify_push),
    Expand(LiquifyPath.MODE_INFLATE, Res.string.liquify_inflate),
    Pinch(LiquifyPath.MODE_SHRINK, Res.string.liquify_shrink),
    Clockwise(LiquifyPath.MODE_TWIRL_CW, Res.string.liquify_cw),
    Counterclockwise(LiquifyPath.MODE_TWIRL_CCW, Res.string.liquify_ccw),
    Left(LiquifyProfessional.PUSH_LEFT, Res.string.liquify_left),
    Right(LiquifyProfessional.PUSH_RIGHT, Res.string.liquify_right),
}

data class LiquifyOptions(
    val mode: WarpMode = WarpMode.Push,
    val size: Float = 128f,
    val strength: Float = .9f,
    val hardness: Float = .5f,
) {
    val sizeText: String get() = "${size.roundToInt()} px"
    val position: Float get() = (ln(size / MIN) / ln(MAX / MIN)).coerceIn(0f, 1f)

    fun adjusted(fraction: Float) = copy(size = (MIN * (MAX / MIN).pow(fraction)).coerceIn(MIN, MAX))
    fun modeForView(mirrored: Boolean): Int = LiquifyPath.mirroredMode(mode.id, mirrored)

    companion object {
        const val MIN = LiquifyPath.MIN_BRUSH_SIZE
        const val MAX = 1024f
    }
}

@Composable
internal fun LiquifySettingsButton(state: StudioState) {
    var open by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.liquify_settings)
    ActionIcon(Icons.Rounded.Tune, title) { open = true }
    if (open) {
        var draft by remember { mutableStateOf(state.liquify) }
        RevoDialogSurface({ open = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, fontSize = 18.sp, color = RevoTheme.colors.text)
                Box {
                    var choosing by remember { mutableStateOf(false) }
                    RevoTextButton({ choosing = true }, Modifier.fillMaxWidth()) {
                        Text(stringResource(draft.mode.title))
                        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp))
                    }
                    RevoDropdownMenu(choosing, { choosing = false }) {
                        for (mode in WarpMode.entries) {
                            RevoDropdownMenuItem(
                                stringResource(mode.title), selected = draft.mode == mode,
                                onClick = {
                                    draft = draft.copy(mode = mode)
                                    choosing = false
                                },
                            )
                        }
                    }
                }
                Text(stringResource(Res.string.brush_size) + "   " + draft.sizeText, fontSize = 13.sp)
                RevoSlider(draft.position, { draft = draft.adjusted(it) })
                Text(
                    stringResource(Res.string.liquify_strength) + "   ${(draft.strength * 100).roundToInt()}%",
                    fontSize = 13.sp,
                )
                RevoSlider(draft.strength, { draft = draft.copy(strength = it) }, valueRange = .05f..1f)
                Text(
                    stringResource(Res.string.liquify_hardness) + "   ${(draft.hardness * 100).roundToInt()}%",
                    fontSize = 13.sp,
                )
                RevoSlider(draft.hardness, { draft = draft.copy(hardness = it) })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    RevoTextButton({ open = false }) { Text(stringResource(Res.string.cancel)) }
                    RevoButton({
                        state.liquify = draft
                        open = false
                    }) { Text(stringResource(Res.string.confirm)) }
                }
            }
        }
    }
}
