// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import top.reverienook.revo.ui.RevoHoldToConfirmButton
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** 保留绘画页 320dp 的紧凑对话框，长文案和大字号时按钮可换行 */
@Composable
fun PaintingNotice(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    discardSubtitle: String? = null,
    discardIcon: Painter? = null,
    actionSpacing: Dp = 8.dp,
    actions: @Composable FlowRowScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.lg)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(320.dp)
                .clip(shape)
                .background(colors.panel)
                .glassBorder(shape)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            if (discardSubtitle == null || discardIcon == null) {
                Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(colors.error.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(discardIcon, null, Modifier.size(20.dp), tint = colors.error)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Text(discardSubtitle, color = colors.subText, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Text(message, color = colors.subText, fontSize = 13.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(20.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(actionSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = actions,
            )
        }
    }
}

@Composable
fun PaintingSaveActions(
    cancelLabel: String,
    discardLabel: String,
    saveLabel: String,
    onDismiss: () -> Unit,
    onDiscard: () -> Unit,
    onSaveAndExit: () -> Unit,
) {
    RevoTextButton(onDismiss, contentColor = RevoTheme.colors.subText) {
        Text(cancelLabel, fontSize = 13.sp)
    }
    RevoTextButton(onDiscard, contentColor = RevoTheme.colors.error) {
        Text(discardLabel, fontSize = 13.sp)
    }
    RevoTextButton(onSaveAndExit) {
        Text(saveLabel, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
fun PaintingDiscardActions(
    holdLabel: String,
    continueLabel: String,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    RevoHoldToConfirmButton(text = holdLabel, onConfirm = onDiscard, holdMillis = 600)
    RevoTextButton(onDismiss) {
        Text(continueLabel, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}
