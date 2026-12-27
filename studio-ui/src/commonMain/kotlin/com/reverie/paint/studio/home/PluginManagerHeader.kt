// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PowerOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PluginActionHeaderCard(
    totalCount: Int,
    enabledCount: Int,
    attentionCount: Int,
    showStats: Boolean,
    cardColor: Color,
    innerChipColor: Color,
    importBusy: Boolean,
    updateCount: Int,
    hasVisiblePlugins: Boolean,
    sandboxInfoExpanded: Boolean,
    onMarketClick: (() -> Unit)? = null,
    onImportClick: () -> Unit,
    onLogClick: (() -> Unit)? = null,
    onConsoleClick: (() -> Unit)? = null,
    onEnableAll: () -> Unit,
    onDisableAll: () -> Unit,
    onToggleSandboxInfo: () -> Unit,
    canImport: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val cardShape = RevoSmoothCornerShape(RevoTheme.corners.card)
    var moreMenuOpen by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(cardColor),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.accent.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(w * 0.90f, h * 0.20f),
                    radius = w * 0.55f,
                ),
                center = Offset(w * 0.90f, h * 0.20f),
                radius = w * 0.55f,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showStats) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CompactStatItem(
                        value = totalCount.toString(),
                        label = stringResource(Res.string.plugin_stat_installed),
                        valueColor = colors.text,
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(14.dp)
                            .background(colors.hairline),
                    )
                    CompactStatItem(
                        value = enabledCount.toString(),
                        label = stringResource(Res.string.plugin_stat_enabled),
                        valueColor = colors.accent,
                    )
                    if (attentionCount > 0) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(14.dp)
                                .background(colors.hairline),
                        )
                        CompactStatItem(
                            value = attentionCount.toString(),
                            label = stringResource(Res.string.plugin_stat_attention),
                            valueColor = colors.warning,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onMarketClick != null) RevoTextButton(
                        onClick = onMarketClick,
                        primary = true,
                    ) {
                        Text(
                            if (updateCount > 0) {
                                stringResource(Res.string.plugin_market_open_with_updates, updateCount)
                            } else {
                                stringResource(Res.string.plugin_market_open)
                            },
                            fontSize = 13.sp,
                        )
                    }
                    RevoTextButton(
                        onClick = onImportClick,
                        contentColor = colors.text,
                        containerColor = innerChipColor,
                        enabled = !importBusy && canImport,
                    ) {
                        Icon(painterResource(Res.drawable.ic_import), null, Modifier.size(16.dp))
                        Text(
                            if (importBusy) {
                                stringResource(Res.string.plugin_import_busy)
                            } else {
                                stringResource(Res.string.plugin_import)
                            },
                            fontSize = 13.sp,
                        )
                    }
                    if (onLogClick != null) RevoTextButton(
                        onClick = onLogClick,
                        contentColor = colors.text,
                        containerColor = innerChipColor,
                    ) {
                        Text(stringResource(Res.string.plugin_log), fontSize = 13.sp)
                    }
                    if (onConsoleClick != null) RevoTextButton(
                        onClick = onConsoleClick,
                        contentColor = colors.text,
                        containerColor = innerChipColor,
                    ) {
                        Text(stringResource(Res.string.plugin_console), fontSize = 13.sp)
                    }
                }

                Box {
                    RevoIconButton(
                        description = stringResource(Res.string.plugin_more_actions),
                        onClick = { moreMenuOpen = true },
                        size = 38.dp,
                        iconSize = 18.dp,
                        tint = if (moreMenuOpen) colors.accent else colors.icon,
                    ) { tint, size ->
                        Icon(Icons.Rounded.MoreVert, null, Modifier.size(size), tint)
                    }
                    RevoDropdownMenu(
                        expanded = moreMenuOpen,
                        onDismissRequest = { moreMenuOpen = false },
                    ) {
                        if (hasVisiblePlugins) {
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.plugin_manager_enable_all),
                                leadingIcon = { Icon(painterResource(Res.drawable.ic_circle_check), null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onEnableAll()
                                },
                            )
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.plugin_manager_disable_all),
                                leadingIcon = { Icon(Icons.Rounded.PowerOff, null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onDisableAll()
                                },
                            )
                            HorizontalDivider(
                                color = colors.hairline,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        RevoDropdownMenuItem(
                            text = stringResource(Res.string.plugin_sandbox_info_toggle),
                            leadingIcon = { Icon(painterResource(Res.drawable.ic_info_circle), null) },
                            selected = sandboxInfoExpanded,
                            onClick = {
                                moreMenuOpen = false
                                onToggleSandboxInfo()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactStatItem(
    value: String,
    label: String,
    valueColor: Color,
) {
    val colors = RevoTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = value,
            color = valueColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = label,
            color = colors.subText,
            fontSize = 12.sp,
        )
    }
}

@Composable
fun PluginGroupTitle(title: String) {
    val colors = RevoTheme.colors
    Text(
        text = title,
        color = colors.accent,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 1.dp),
    )
}

@Composable
fun PluginEmptyState(
    cardColor: Color,
    modifier: Modifier,
    hint: String = stringResource(Res.string.plugin_empty_hint),
) {
    val colors = RevoTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RevoSmoothCornerShape(RevoTheme.corners.card))
            .background(cardColor)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(Res.string.plugin_empty),
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = hint,
                color = colors.subText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}
