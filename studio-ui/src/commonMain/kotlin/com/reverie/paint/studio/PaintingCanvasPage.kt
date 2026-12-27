// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingCanvasSpecs(
    created: String,
    size: String,
    strokes: Int,
    layers: Int,
    duration: String,
    memoryLabel: String,
    memory: String,
    pressureColor: Color = RevoTheme.colors.text,
    openMemory: (() -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RevoSmoothCornerShape(RevoTheme.corners.card))
            .background(paintingGearColor())
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(Res.drawable.ic_canvas_tab),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(Res.string.canvas_group_specs),
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = created,
                color = colors.subText,
                fontSize = 11.sp,
            )
        }

        Spacer(Modifier.height(10.dp))

        // 2-Column Specs Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1.1f)) {
                Text(stringResource(Res.string.canvas_info_canvas_size), color = colors.subText, fontSize = 11.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    size,
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Column(
                modifier = Modifier
                    .weight(0.9f)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .then(if (openMemory == null) Modifier else Modifier.clickable(onClick = openMemory))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        memoryLabel,
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.width(2.dp))
                    if (openMemory != null) Icon(
                        painter = painterResource(Res.drawable.ic_chevron),
                        contentDescription = null,
                        tint = colors.subText,
                        modifier = Modifier.size(11.dp),
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = memory,
                    color = pressureColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1.1f)) {
                Text(stringResource(Res.string.canvas_info_total_drawn), color = colors.subText, fontSize = 11.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(Res.string.canvas_info_strokes_layers, strokes, layers),
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Column(modifier = Modifier.weight(0.9f)) {
                Text(stringResource(Res.string.canvas_info_drawing_time), color = colors.subText, fontSize = 11.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    duration,
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }

}

@Composable
fun PaintingCanvasGroup(
    title: String,
    notice: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title, color = RevoTheme.colors.subText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        notice()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), content = actions)
    }
}

@Composable
fun CanvasActionTile(
    icon: Painter,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 开关类动作的"已开启"态 (如视图翻转), 开启时整体高亮, 一眼能看出当前状态 */
    active: Boolean = false,
    dimmed: Boolean = false,
    enabled: Boolean = true,
    /** 长按回调: 给了就启用长按 (画布翻转用长按 = 完全翻转) */
    onLongClick: (() -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RevoSmoothCornerShape(RevoTheme.corners.md)
    val contentAlpha = if (dimmed || !enabled) 0.45f else 1f
    val iconTint = (if (active) colors.accent else colors.icon).copy(alpha = contentAlpha)
    val labelColor = (if (active) colors.accent else colors.text).copy(alpha = contentAlpha)

    Column(
        modifier = modifier
            .pressScale(interaction, pressedScale = 0.94f)
            .clip(shape)
            .liquidHighlight(interaction, Color.Unspecified, radius = 24.dp)
            .background(
                if (active) colors.accent.copy(alpha = 0.16f)
                else paintingGearColor(darkAlpha = 0.55f),
            )
            .then(
                if (!enabled) Modifier else if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
                },
            )
            .padding(vertical = 7.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = labelColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
