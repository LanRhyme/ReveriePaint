// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/** Replace immediately when there is no selection. Otherwise offer the four mask combinations. */
@Composable
fun PaintingLayerSelectionAction(
    hasSelection: Boolean,
    enabled: Boolean = true,
    group: Boolean = false,
    label: String? = null,
    onSelect: (Int) -> Unit,
) {
    val title = stringResource(
        if (group) Res.string.layer_op_select_from_group else Res.string.layer_op_select_from_layer,
    )
    var open by remember(hasSelection, group, enabled) { mutableStateOf(false) }
    PaintingLayerAction(painterResource(Res.drawable.ic_select), label ?: title, enabled) {
        if (hasSelection) open = true else onSelect(0)
    }
    if (open) {
        val colors = RevoTheme.colors
        RevoDialogSurface(onDismissRequest = { open = false }, maxWidth = 360.dp) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(Res.string.selection_combine_mode_desc), color = colors.subText, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                val modes = listOf(
                    Triple(0, Res.drawable.ic_sel_mode_new, Res.string.selection_mode_replace),
                    Triple(1, Res.drawable.ic_sel_mode_add, Res.string.selection_op_add),
                    Triple(2, Res.drawable.ic_sel_mode_sub, Res.string.selection_op_subtract),
                    Triple(3, Res.drawable.ic_sel_mode_intersect, Res.string.selection_op_intersect),
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    modes.forEach { (mode, icon, text) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                                .background(colors.panel)
                                .clickable {
                                    open = false
                                    onSelect(mode)
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = colors.text)
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(text), color = colors.text, fontSize = 14.sp,
                                fontWeight = FontWeight.Medium)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    RevoTextButton(onClick = { open = false }, contentColor = colors.subText) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                }
            }
        }
    }
}
