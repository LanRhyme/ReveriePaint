// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

interface PaintingExportFormat {
    val format: String
    val isLayered: Boolean
}

@Composable
fun PaintingExportPage(
    animation: Boolean,
    allowAnimation: Boolean,
    select: (Boolean) -> Unit,
    notice: @Composable () -> Unit = {},
    content: @Composable (Boolean) -> Unit,
) {
    val motion = RevoTheme.motion
    PaintingPanelScroll(export = true) {
        notice()
        if (allowAnimation) ExportCategoryBar(animation, select)
        AnimatedContent(
            targetState = animation && allowAnimation,
            transitionSpec = {
                if (motion == RevoMotion.Off) {
                    (EnterTransition.None togetherWith ExitTransition.None).using(null)
                } else {
                    fadeIn(motion.exitTween(180)) togetherWith fadeOut(motion.exitTween(120))
                }
            },
            label = "ExportCategoryTransition",
        ) { content(it) }
    }
}

@Composable
private fun ExportCategoryBar(animation: Boolean, onSelect: (Boolean) -> Unit) {
    val colors = RevoTheme.colors
    val corners = RevoTheme.corners
    val labelHeight = with(LocalDensity.current) { 16.sp.toDp() }
    RevoSegmentedBar(
        count = 2,
        selectedIndex = if (animation) 1 else 0,
        onSelect = { onSelect(it == 1) },
        modifier = Modifier.fillMaxWidth().height(labelHeight + 18.dp),
        trackColor = paintingGearColor(darkAlpha = 1f),
        pillColor = colors.accent.copy(alpha = 0.18f),
        trackCornerRadius = corners.md,
        pillCornerRadius = corners.sm,
        trackPadding = 3.dp,
    ) { index, selected ->
        Text(
            stringResource(if (index == 0) Res.string.export_static_image else Res.string.export_animation_tab),
            color = if (selected) colors.accent else colors.text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

/** 静态与动画格式共用等宽行，最后一行按实际数量分配宽度。 */
@Composable
fun ExportFormatGrid(formats: List<PaintingExportFormat>, selected: String, onSelect: (String) -> Unit) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.md)
    val surface = paintingGearColor()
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
fun ExportFileButton(
    format: String,
    exporting: Boolean,
    restricted: Boolean,
    frameExporting: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val source = remember { MutableInteractionSource() }
    val fill = when {
        restricted -> paintingGearColor(darkAlpha = 0.55f)
        exporting -> colors.accent.copy(alpha = 0.6f)
        else -> colors.accent
    }
    val ink = if (restricted) colors.subText else colors.onAccent
    Row(
        modifier = Modifier.fillMaxWidth()
            .pressScale(source, pressedScale = 0.97f)
            .height(44.dp)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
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
            painterResource(if (restricted) Res.drawable.ic_lock else Res.drawable.ic_export),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = ink,
        )
        Text(
            if (exporting) stringResource(Res.string.export_exporting)
            else stringResource(Res.string.export_to_file_format, format),
            color = ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun ExportSecondaryButton(
    icon: Painter,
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
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .liquidHighlight(source, Color.White, radius = 60.dp)
            .background(paintingGearColor(darkAlpha = if (restricted) 0.45f else 1f))
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            icon,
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

@Composable
fun PaintingExportCard(
    tag: String,
    name: String,
    description: String,
    layered: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RevoSmoothCornerShape(RevoTheme.corners.card))
            .background(paintingGearColor())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Row 1: Format Details
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                    .background(colors.accent.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    tag,
                    color = colors.accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = description,
                    color = colors.subText,
                    fontSize = 11.sp,
                )
            }
            if (layered) {
                Icon(
                    painter = painterResource(Res.drawable.ic_layerstack),
                    contentDescription = stringResource(Res.string.export_has_layers),
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        Spacer(Modifier.height(2.dp))

        content()
    }
}

@Composable
fun PaintingTemplateCard(saveRestricted: Boolean, onClick: () -> Unit) {
    val colors = RevoTheme.colors
    val templateInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(templateInteraction, pressedScale = 0.98f)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .background(paintingGearColor(darkAlpha = if (saveRestricted) 0.35f else 0.6f))
            .clickable(interactionSource = templateInteraction, indication = null) {
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .background(colors.accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_layers),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.template_save_as_template),
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(Res.string.template_save_as_template_desc),
                color = colors.subText,
                fontSize = 11.sp,
            )
        }
        Icon(
            painter = painterResource(Res.drawable.ic_chevron),
            contentDescription = null,
            tint = colors.subText,
            modifier = Modifier.size(16.dp),
        )
    }

}
