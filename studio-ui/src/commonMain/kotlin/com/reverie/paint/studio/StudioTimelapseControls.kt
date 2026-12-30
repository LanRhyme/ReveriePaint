// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
internal fun TimelapseControls(player: TimelapsePlayback, blocked: Boolean) {
    val last = player.count - 1
    val colors = RevoTheme.colors
    val canPlay = !blocked && last > 0
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionIcon(
            Icons.Rounded.SkipPrevious, stringResource(Res.string.flipbook_back), !blocked && player.position > 0,
        ) {
            player.seek(player.position - 1)
        }
        ActionIcon(
            if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (player.playing) Res.string.flipbook_pause else Res.string.flipbook_play),
            canPlay && !player.failed,
        ) { player.toggle() }
        ActionIcon(
            Icons.Rounded.SkipNext, stringResource(Res.string.flipbook_next), !blocked && player.position < last,
        ) {
            player.seek(player.position + 1)
        }
        ActionIcon(Icons.Rounded.Repeat, stringResource(Res.string.flipbook_loop), canPlay, player.looping) {
            player.looping = !player.looping
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(Res.string.lapse_position, player.position + 1, player.count),
            color = colors.text, fontSize = 13.sp,
        )
    }
    if (last <= 0) return
    val seek = stringResource(Res.string.lapse_seek)
    RevoSlider(
        player.position.toFloat(), { player.seek(it.roundToInt()) },
        Modifier.fillMaxWidth().semantics { contentDescription = seek }, 0f..last.toFloat(), enabled = !blocked,
    )
    val speed = stringResource(Res.string.lapse_speed)
    val value = player.speed.toString().removeSuffix(".0")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(speed, fontSize = 12.sp, color = colors.subText)
        ActionIcon(Icons.Rounded.Remove, stringResource(Res.string.lapse_slower), !blocked && player.speed > .25f) {
            player.setMultiplier(player.speed / 2)
        }
        // A logarithmic track keeps fractional speeds usable alongside the 128× preset.
        RevoSlider(
            log2(player.speed), { player.setMultiplier(2f.pow(it)) },
            Modifier.weight(1f).semantics { contentDescription = speed }, -2f..7f, enabled = !blocked,
        )
        ActionIcon(Icons.Rounded.Add, stringResource(Res.string.lapse_faster), !blocked && player.speed < 128f) {
            player.setMultiplier(player.speed * 2)
        }
        RevoTooltip(stringResource(Res.string.lapse_normal)) {
            RevoTextButton({ player.setMultiplier(1f) }, enabled = !blocked) {
                Text(stringResource(Res.string.lapse_multiplier, value), fontSize = 13.sp)
            }
        }
    }
}
