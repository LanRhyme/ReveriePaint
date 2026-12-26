// SPDX-License-Identifier: GPL-3.0-or-later

package com.reverie.paint.ui.painting

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.ui.painting.panels.settingsPanelContainerColor
import com.reverie.paint.ui.theme.paintShape
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.liquidHighlight
import top.reverienook.revo.ui.pressScale

@Composable
internal fun ExportCategoryBar(animation: Boolean, onSelect: (Boolean) -> Unit) {
    val colors = RevoTheme.colors
    val corners = RevoTheme.corners
    val labelHeight = with(LocalDensity.current) { 16.sp.toDp() }
    RevoSegmentedBar(
        count = 2,
        selectedIndex = if (animation) 1 else 0,
        onSelect = { onSelect(it == 1) },
        modifier = Modifier.fillMaxWidth().height(labelHeight + 18.dp),
        trackColor = settingsPanelContainerColor(darkAlpha = 1f),
        pillColor = colors.accent.copy(alpha = 0.18f),
        trackCornerRadius = 10.dp * corners.scale,
        pillCornerRadius = corners.sm,
        trackPadding = 3.dp,
    ) { index, selected ->
        Text(
            stringResource(if (index == 0) R.string.export_static_image else R.string.export_animation_tab),
            color = if (selected) colors.accent else colors.text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

/** 静态与动画格式共用等宽行，最后一行按实际数量分配宽度。 */
@Composable
internal fun ExportFormatGrid(formats: List<ExportFormatItem>, selected: String, onSelect: (String) -> Unit) {
    val colors = RevoTheme.colors
    val shape = RevoTheme.corners.paintShape(10.dp)
    val surface = settingsPanelContainerColor()
    val rows = remember(formats) { formats.chunked(4) }
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { item ->
                    val active = selected == item.format
                    val source = remember { MutableInteractionSource() }
                    val fill = if (active) colors.accent.copy(alpha = 0.18f) else surface
                    Row(
                        modifier = Modifier.weight(1f)
                            .pressScale(source, pressedScale = 0.94f)
                            .clip(shape)
                            .background(fill)
                            .selectable(active, source, indication = null, role = Role.RadioButton) {
                                onSelect(item.format)
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                    ) {
                        Text(
                            item.format,
                            color = if (active) colors.accent else colors.text,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                        if (item.isLayered) {
                            val dot = if (active) colors.accent else colors.subText
                            Box(Modifier.size(4.dp).background(dot, CircleShape))
                        }
                    }
                }
            }
        }
    }
}

/** 协作限制仍允许点击查看原因，导出忙碌时才禁止点击。 */
@Composable
internal fun ExportFileButton(
    format: String,
    exporting: Boolean,
    restricted: Boolean,
    frameExporting: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val source = remember { MutableInteractionSource() }
    val fill = when {
        restricted -> settingsPanelContainerColor(darkAlpha = 0.55f)
        exporting -> colors.accent.copy(alpha = 0.6f)
        else -> colors.accent
    }
    val ink = if (restricted) colors.subText else colors.onAccent
    Row(
        modifier = Modifier.fillMaxWidth()
            .pressScale(source, pressedScale = 0.97f)
            .height(44.dp)
            .clip(RevoTheme.corners.paintShape(12.dp))
            .liquidHighlight(source, Color.White, radius = 80.dp)
            .background(fill)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = !exporting && !frameExporting,
                role = Role.Button,
                onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            painterResource(if (restricted) R.drawable.ic_lock else R.drawable.ic_export),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = ink,
        )
        Text(
            if (exporting) stringResource(R.string.export_exporting)
            else stringResource(R.string.export_to_file_format, format),
            color = ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun ExportSecondaryButton(
    @DrawableRes icon: Int,
    label: String,
    enabled: Boolean,
    restricted: Boolean,
    modifier: Modifier = Modifier,
    emphasize: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val source = remember { MutableInteractionSource() }
    val ink = if (restricted) colors.subText else colors.text
    Row(
        modifier = modifier
            .pressScale(source, pressedScale = 0.97f)
            .height(38.dp)
            .clip(RevoTheme.corners.paintShape(10.dp))
            .liquidHighlight(source, Color.White, radius = 60.dp)
            .background(settingsPanelContainerColor(darkAlpha = if (restricted) 0.45f else 1f))
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = if (emphasize && !restricted) colors.accent else ink,
        )
        Text(
            label,
            color = ink,
            fontSize = 12.sp,
            fontWeight = if (emphasize) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}
