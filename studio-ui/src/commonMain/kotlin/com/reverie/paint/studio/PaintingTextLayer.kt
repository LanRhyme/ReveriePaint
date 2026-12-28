// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.MAX_LAYER_TEXT_ITEMS
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

@Composable
fun PaintingTextLayerBadge(count: Int) {
    if (count <= 0) return
    val accent = RevoTheme.colors.accent
    Text(
        if (count > 1) "T $count" else "T",
        Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.xs)).background(accent.copy(alpha = .16f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1,
    )
}

@Composable
fun PaintingTextLayerItems(
    items: List<TypographyConfig>,
    enabled: Boolean,
    edit: (String) -> Unit,
    remove: (String) -> Unit,
    add: () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.md)
    val iconShape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (item in items) key(item.id) {
            Row(
                Modifier.fillMaxWidth().clip(shape).background(colors.panelHi)
                    .clickable(interactionSource = null, indication = null, enabled = enabled) { edit(item.id) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(28.dp).clip(iconShape).background(colors.accent.copy(alpha = .16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(Res.drawable.ic_text), null, Modifier.size(16.dp), colors.accent)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.text.ifBlank { stringResource(Res.string.typography_edit_text) },
                        color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val direction = if (item.isVertical) Res.string.typography_vertical
                    else Res.string.typography_horizontal
                    Text(
                        "${item.fontSize.roundToInt()}sp · ${stringResource(direction)}",
                        color = colors.subText, fontSize = 11.sp,
                    )
                }
                if (items.size > 1) {
                    Box(
                        Modifier.size(28.dp).clip(iconShape)
                            .clickable(interactionSource = null, indication = null, enabled = enabled) {
                                remove(item.id)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(Res.drawable.ic_trash), stringResource(Res.string.common_delete),
                            Modifier.size(14.dp), colors.subText,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Icon(painterResource(Res.drawable.ic_chevron), null, Modifier.size(14.dp), colors.accent)
            }
        }
        val canAdd = enabled && items.size < MAX_LAYER_TEXT_ITEMS
        Row(
            Modifier.fillMaxWidth().clip(shape).alpha(if (canAdd) 1f else .45f)
                .background(colors.panelHi.copy(alpha = .6f))
                .clickable(interactionSource = null, indication = null, enabled = canAdd, onClick = add)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(Res.drawable.ic_text), null, Modifier.size(15.dp), colors.accent)
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(Res.string.typography_add_text),
                color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            )
        }
    }
}
