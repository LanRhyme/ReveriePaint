/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

// RevoUI 0.1.0 尚无受控工具提示，保留原工具栏气泡，交给 Compose 处理贴边定位。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolRailHint(
    visible: Boolean,
    text: String,
    horizontal: Boolean,
    leftHand: Boolean,
    opacity: Float,
    onClick: (() -> Unit)?,
) {
    if (!visible || text.isBlank()) return
    val position = when {
        horizontal -> TooltipAnchorPosition.Above
        leftHand -> TooltipAnchorPosition.Start
        else -> TooltipAnchorPosition.End
    }
    Popup(
        popupPositionProvider = TooltipDefaults.rememberTooltipPositionProvider(position, 0.dp),
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        val shape = PaintCornerShape(RevoTheme.corners.sm)
        Text(
            text,
            Modifier.padding(8.dp).widthIn(max = 260.dp)
                .shadow(4.dp, shape).clip(shape)
                .background(RevoTheme.colors.panel.copy(alpha = opacity)).glassBorder(shape)
                .then(if (onClick == null) Modifier else Modifier.noRippleClickable(onClick))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            color = RevoTheme.colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}
