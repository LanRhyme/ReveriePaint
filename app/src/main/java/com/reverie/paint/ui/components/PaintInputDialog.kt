// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.revoDialogSurface

/** 横屏下让 Compose 按键盘上方的可用高度重新测量，避免系统只平移到输入框。 */
@Composable
internal fun PaintInputDialog(
    onDismissRequest: () -> Unit,
    maxWidth: Dp = 440.dp,
    containerColor: Color = if (RevoTheme.current.dark) RevoTheme.colors.panelHi else RevoTheme.colors.panel,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().noRippleClickable { onDismissRequest() })
            CompositionLocalProvider(LocalContentColor provides RevoTheme.colors.text) {
                Column(
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                        .widthIn(max = maxWidth).fillMaxWidth()
                        .revoDialogSurface(containerColor = containerColor)
                        // 卡片空白处命中窗口内容，不穿透到背板，也不抢占输入框的手势
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                        .padding(22.dp),
                    content = content,
                )
            }
        }
    }
}
