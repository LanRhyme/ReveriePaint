// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.StudioRowSwitch
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun CanvasTargetFolder(name: String, onDetach: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.background(colors.panel, RoundedCornerShape(RevoTheme.corners.md))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(Res.drawable.ic_folder), null, Modifier.size(16.dp), colors.accent)
        Text(
            stringResource(Res.string.create_target_folder_chip, name),
            modifier = Modifier.weight(1f, fill = false),
            color = colors.text,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        CreateIconAction(
            painterResource(Res.drawable.ic_x), stringResource(Res.string.create_target_folder_detach),
            onDetach,
        )
    }
}

@Composable
fun LargeCanvasDialog(
    width: Int, height: Int, singleLayerMb: Int,
    onDismiss: () -> Unit,
    actionColor: Color = if (RevoTheme.colors.warning.luminance() > .179f) Color.Black else Color.White,
    onConfirm: (Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    var dontRemindAgainChecked by remember { mutableStateOf(false) }
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 400.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.warning.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_alert_triangle),
                        contentDescription = null,
                        tint = colors.warning,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(Res.string.create_large_canvas_dialog_title),
                    color = colors.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(Res.string.create_large_canvas_dialog_desc, width, height, singleLayerMb),
                color = colors.subText,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .toggleable(dontRemindAgainChecked, role = Role.Checkbox) { dontRemindAgainChecked = it }
                    .padding(vertical = 4.dp),
            ) {
                RevoCheckbox(
                    checked = dontRemindAgainChecked,
                    onCheckedChange = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.create_large_canvas_dialog_dont_remind),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(20.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(
                    onClick = onDismiss,
                    contentColor = colors.subText,
                ) {
                    Text(stringResource(Res.string.create_large_canvas_dialog_adjust))
                }
                RevoTextButton(
                    onClick = {
                        onConfirm(dontRemindAgainChecked)
                    },
                    primary = true,
                    containerColor = colors.warning,
                    contentColor = actionColor,
                ) {
                    Text(
                        stringResource(Res.string.create_large_canvas_dialog_continue),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
fun CanvasPerformanceWarningBanner(
    singleLayerMb: Int,
    modifier: Modifier = Modifier
) {
    val warnColor = RevoTheme.colors.warning
    val bannerShape = RoundedCornerShape(RevoTheme.corners.md)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(bannerShape)
            .background(warnColor.copy(alpha = 0.08f))
            .border(1.dp, warnColor.copy(alpha = 0.25f), bannerShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_alert_triangle),
            contentDescription = null,
            tint = warnColor,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(16.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.create_large_canvas_warning_title),
                color = warnColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(Res.string.create_large_canvas_warning_desc, singleLayerMb),
                color = RevoTheme.colors.subText,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
fun CanvasOption(
    title: String,
    hint: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    compact: Boolean,
    modifier: Modifier,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(RevoTheme.corners.lg))
            .background(colors.panel)
            .toggleable(checked, role = Role.Switch, onValueChange = onChecked)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CreationLabel(
                title,
                color = colors.text,
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (!compact && hint.isNotBlank()) {
                CanvasOptionHint(hint, colors.subText)
            }
        }
        StudioRowSwitch(checked, onChecked)
    }
}

@Composable
private fun CanvasOptionHint(hint: String, color: Color) {
    val fontSize = 11.sp
    val line = 15.sp
    val lineHeight = if (LocalCreationLineHeight.current.isSp) {
        // Subtract only the extra leading Skia adds per line for the resolved fallback font.
        // Keep the fractional line height when scaling and leave room for the glyphs.
        val measurer = rememberTextMeasurer(cacheSize = 1)
        val style = LocalTextStyle.current.copy(fontSize = fontSize, lineHeight = line)
        val measured = measurer.measure(hint, style, maxLines = 1).size.height
        with(LocalDensity.current) {
            val extra = (measured - line.roundToPx()).coerceAtLeast(0)
            if (extra == 0) line else (line.toPx() - extra).coerceAtLeast(fontSize.toPx()).toSp()
        }
    } else line
    Text(hint, color = color, fontSize = fontSize, lineHeight = lineHeight)
}
