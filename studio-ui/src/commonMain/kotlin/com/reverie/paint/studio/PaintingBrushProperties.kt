// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingBrushProperties(
    name: String,
    translatedName: String?,
    group: String,
    builtIn: Boolean,
    modified: Boolean,
    thumbnail: ImageBitmap?,
    onBack: () -> Unit,
    onReset: () -> Unit,
    onOpenStudio: () -> Unit,
    scroll: ScrollState = rememberScrollState(),
    canReset: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.md)
    Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaintingRailIcon(
                painterResource(Res.drawable.ic_chevron), stringResource(Res.string.common_back), onBack,
                modifier = Modifier.clip(shape).background(colors.panelHi), iconSize = 16.dp,
            )
            Text(
                stringResource(Res.string.brush_settings_title), modifier = Modifier.weight(1f),
                color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
            PaintingRailIcon(
                painterResource(Res.drawable.ic_refresh), stringResource(Res.string.brush_reset_values), onReset,
                modifier = Modifier.clip(shape).background(colors.panelHi), iconSize = 15.dp,
                tint = colors.subText, enabled = canReset,
            )
            PaintingRailIcon(
                painterResource(Res.drawable.ic_sliders), stringResource(Res.string.brush_studio_title), onOpenStudio,
                modifier = Modifier.clip(shape).background(colors.accent.copy(.15f)), iconSize = 15.dp,
                tint = colors.accent,
            )
        }
        Box(Modifier.fillMaxWidth().height(.8.dp).background(colors.text.copy(alpha = .06f)))
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Preset Hero Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
                    .background(colors.panelHi)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(shape)
                        .background(colors.panel),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumbnail != null) {
                        Image(
                            bitmap = thumbnail,
                            contentDescription = name,
                            modifier = Modifier.fillMaxSize().clip(shape),
                        )
                    }
                    if (modified) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(3.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.accent),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = name,
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (translatedName != null) {
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = translatedName,
                            color = colors.subText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                                .background(colors.panel)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(group, color = colors.subText, fontSize = 10.sp)
                        }
                        if (builtIn) {
                            Text("Krita", color = colors.subText.copy(alpha = 0.7f), fontSize = 10.sp)
                        }
                    }
                }

                // Studio pill button
                Row(
                    modifier = Modifier
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                        .background(colors.accent.copy(alpha = 0.16f))
                        .clickable(onClick = onOpenStudio)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_sliders),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        stringResource(Res.string.brush_card_open_studio),
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            content()
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun BrushSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
            .background(colors.panelHi)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 3.dp, height = 12.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                )
                Text(
                    text = title,
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (trailing != null) {
                trailing()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.8.dp)
                .background(colors.text.copy(alpha = 0.06f)),
        )

        content()
    }
}
