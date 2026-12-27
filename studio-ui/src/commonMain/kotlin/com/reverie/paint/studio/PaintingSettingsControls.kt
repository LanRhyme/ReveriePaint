// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
fun PaintingSettingNavRow(
    title: String,
    icon: Painter,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    PaintingPanelSettingRow(
        title = title,
        icon = icon,
        modifier = Modifier
            .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .revoHover()
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .pressScale(source, pressedScale = 0.985f),
    ) {
        Icon(
            painterResource(Res.drawable.ic_chevron),
            contentDescription = null,
            tint = RevoTheme.colors.subText.copy(alpha = 0.6f),
            modifier = Modifier.size(16.dp),
        )
    }
}

// 浮层宽度只有 350 dp，入口和开关共用同一列图标及文字，长标题向下换行
@Composable
fun PaintingPanelSettingRow(
    title: String,
    icon: Painter,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = colors.icon)
        Text(title, Modifier.weight(1f), color = colors.text, fontSize = 13.sp, lineHeight = 17.sp)
        trailing()
    }
}

@Composable
fun SettingsGroupCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = colors.subText,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        SettingsCard(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), content = content)
    }
}

@Composable
fun SettingsCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    // 让下层的面板玻璃透出来，避免叠一层设置页的不透明底色
    Column(
        modifier = modifier.fillMaxWidth()
            .clip(RevoSmoothCornerShape(RevoTheme.corners.card))
            .background(paintingGearColor())
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun SettingsInnerDivider() {
    Spacer(Modifier.height(2.dp))
}

@Composable
fun PaintingSpeedPressure(
    enabled: Boolean,
    toggle: (Boolean) -> Unit,
    influence: Float,
    update: (Float) -> Unit,
    readout: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    PaintingPanelSettingRow(
        title = stringResource(Res.string.setting_speed_simulated_pressure_title),
        icon = painterResource(Res.drawable.ic_brush_quick),
    ) {
        RevoSwitch(
            checked = enabled,
            onCheckedChange = toggle,
        )
    }

    if (enabled) {
        SettingsInnerDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(Res.string.setting_speed_pressure_influence_title),
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
                readout()
            }
            Spacer(Modifier.height(4.dp))
            RevoSlider(
                modifier = Modifier.height(20.dp),
                value = ((influence - 0.05f) / (1.0f - 0.05f)).coerceIn(0f, 1f),
                onValueChange = { frac ->
                    update(0.05f + frac * (1.0f - 0.05f))
                },
            )
        }
    }

}
