/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.R
import com.reverie.paint.ui.painting.layers.layerDisplayName
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationConfirmDeleteTrack
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

@Composable
internal fun TimelineDeleteDialog(vm: PaintViewModel) {
    val request = vm.anim.deleteTrackRequest ?: return
    val shape = Theme.cornerShape(16.dp)
    Dialog(onDismissRequest = { vm.anim.deleteTrackRequest = null }) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(shape)
                .background(Morandi.panel)
                .glassBorder(shape)
                .padding(20.dp),
        ) {
            Text(
                text = stringResource(R.string.anim_delete_track_title),
                color = Morandi.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.anim_delete_track_message, layerDisplayName(request.name)),
                color = Morandi.subText,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(onClick = { vm.anim.deleteTrackRequest = null }, contentColor = Morandi.subText) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = { vm.animationConfirmDeleteTrack(request) },
                    containerColor = Morandi.error,
                    contentColor = Color.White,
                ) {
                    Text(stringResource(R.string.anim_delete_track_confirm))
                }
            }
        }
    }
}
