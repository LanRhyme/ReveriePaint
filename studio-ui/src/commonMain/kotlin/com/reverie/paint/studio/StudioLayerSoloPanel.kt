// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Display changes never edit layer properties. Keep the exit button reachable even on a narrow canvas. */
@Composable
internal fun StudioLayerSoloPanel(state: StudioState, onDisplay: (FrameDisplay) -> Unit) {
    val display = state.flipbook.display
    val solo = display.solo ?: return
    val doc = state.document
    val layer = doc.layers[doc.soloIndex(solo) ?: return]
    var offset by remember { mutableStateOf(Offset.Zero) }
    fun update(next: LayerSolo?) {
        if (state.busy || state.flipbook.display != display || next == solo) return
        onDisplay(display.copy(mode = if (next == null) FrameMode.ALL else FrameMode.CURRENT, solo = next))
    }
    StudioToolPanel(state, { offset }, { offset = it }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!solo.mask && layer.supportsRawSolo) {
                Row(
                    Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PaintingToolFloatChip(stringResource(Res.string.category_general), selected = !solo.raw) {
                        update(solo.copy(raw = false))
                    }
                    PaintingToolFloatChip(stringResource(Res.string.action_cancel_all_effects), selected = solo.raw) {
                        update(solo.copy(raw = true))
                    }
                }
            } else {
                val label = if (solo.mask) Res.string.layer_solo_mask else Res.string.layer_solo
                Text(
                    stringResource(label), Modifier.weight(1f, fill = false), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = RevoTheme.colors.text,
                )
            }
            PaintingLayerButton(
                painterResource(Res.drawable.ic_x), stringResource(Res.string.layer_solo_exit), enabled = !state.busy,
            ) { update(null) }
        }
    }
}
