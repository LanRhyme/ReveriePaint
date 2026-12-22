/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginManagerCard.kt - 插件管理页卡片: 44dp 类型着色图标 + 名称/副标题/1行简介 + 隔离开关 + 箭头
 *
 * 采用 ReveriePaint 原生无边框纯色阶层 (bg → panel → panelHi);
 * 全线圆角严格使用 Theme.corners.* 用户设置令牌;
 * 开关与详情点击区完全分离, 避免触碰开关误触详情弹窗。
 */
package com.reverie.paint.ui.painting.plugin

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.currentAppVersionForPlugins
import com.reverie.paint.core.findMarketEntry
import com.reverie.paint.core.openPluginDetail
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.pluginIcons
import com.reverie.paint.core.pluginMarketCatalog
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.requestInstallMarketPlugin
import com.reverie.paint.core.setPluginEnabled
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

/**
 * 无边框纯色阶层插件卡片: 点击左侧主区域或右侧箭头打开详情弹窗, 开关独立交互不串扰
 */
@Composable
internal fun PluginCard(
    vm: PaintViewModel,
    plugin: InstalledPlugin,
    containerColor: Color = RevoTheme.colors.panel,
) {
    val colors = RevoTheme.colors
    val localized = vm.pluginTexts[plugin.id]
    val manifest = plugin.manifest
    val shape = RoundedCornerShape(RevoTheme.corners.card)
    val interaction = remember { MutableInteractionSource() }
    val marketEntry = remember(vm.pluginMarketCatalog, plugin.id) {
        vm.findMarketEntry(plugin.id)
    }
    val hasMarketUpdate = remember(marketEntry, plugin.storedVersion) {
        marketEntry != null && marketEntry.hasUpdateFor(plugin.storedVersion)
    }
    val updateCompatible = remember(marketEntry) {
        marketEntry?.isCompatibleWith(vm.currentAppVersionForPlugins()) == true
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(shape)
            .background(containerColor),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 主体点击区: 与右侧 RevoSwitch 物理隔离
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                ) { vm.openPluginDetail(plugin.id) }
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PluginIconTile(
                vm = vm,
                plugin = plugin,
                size = 38.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = localized?.name ?: plugin.displayName,
                        color = if (plugin.isBroken) colors.error else colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    when {
                        plugin.isBroken -> {
                            PluginStatusPill(
                                text = stringResource(R.string.plugin_broken),
                                tint = colors.error,
                            )
                        }
                        plugin.needsPermissionConfirm -> {
                            PluginStatusPill(
                                text = stringResource(R.string.plugin_detail_status_pending),
                                tint = colors.warning,
                            )
                        }
                        manifest != null -> {
                            PluginStatusPill(
                                text = pluginTypeLabel(manifest.type),
                                tint = pluginTypeTint(manifest.type),
                            )
                        }
                    }
                    if (hasMarketUpdate && marketEntry != null) {
                        PluginStatusPill(
                            text = stringResource(R.string.plugin_market_update_badge, marketEntry.version),
                            tint = if (updateCompatible) colors.warning else colors.subText,
                            modifier = if (updateCompatible) {
                                Modifier.clickable { vm.requestInstallMarketPlugin(marketEntry) }
                            } else {
                                Modifier
                            },
                        )
                    }
                }

                Spacer(Modifier.height(1.5.dp))
                val subtitle = if (plugin.isBroken || manifest == null) {
                    stringResource(R.string.plugin_broken_hint)
                } else {
                    val versionText = plugin.storedVersion.ifBlank { manifest.version }
                    val ver = stringResource(R.string.plugin_version, versionText)
                    if (manifest.author.isNotBlank()) {
                        ver + " · " + stringResource(R.string.plugin_author, manifest.author)
                    } else {
                        ver
                    }
                }
                Text(
                    text = subtitle,
                    color = colors.subText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                val description = localized?.description ?: manifest?.description.orEmpty()
                if (!plugin.isBroken && description.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = description,
                        color = colors.subText.copy(alpha = 0.78f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 右侧独立控制区: RevoSwitch 不在 clickable 祖先下
        Row(
            modifier = Modifier.padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoSwitch(
                checked = plugin.enabled,
                onCheckedChange = { vm.setPluginEnabled(plugin.id, it) },
                enabled = !plugin.isBroken,
            )
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .clickable { vm.openPluginDetail(plugin.id) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = stringResource(R.string.plugin_details),
                    tint = colors.subText.copy(alpha = 0.45f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** 轻量状态/类型角标 (统一 RevoTheme.corners.xs 用户圆角) */
@Composable
internal fun PluginStatusPill(
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(Theme.corners.xs))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = tint,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 插件类型对应的语义着色 */
@Composable
internal fun pluginTypeTint(type: PluginType): Color {
    val colors = Theme.current
    return when (type) {
        PluginType.FILTER_SHADER -> colors.accent
        PluginType.SCRIPT_JS -> colors.accentHi
        PluginType.PIXEL_WASM -> colors.warning
        PluginType.RESOURCE_PACK -> colors.subText
    }
}

/**
 * 检测位图是否为单色模板图标 (非透明采样像素均满足 R≈G≈B):
 * 单色模板图标会按主题色自动着色, 彩色 Logo 则保持原色显示
 */
internal fun isMonochromeTemplateBitmap(bitmap: Bitmap): Boolean {
    if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return false
    val w = bitmap.width
    val h = bitmap.height
    val stepX = (w / 16).coerceAtLeast(1)
    val stepY = (h / 16).coerceAtLeast(1)
    var opaqueSamples = 0
    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            val px = bitmap.getPixel(x, y)
            val a = (px ushr 24) and 0xFF
            if (a >= 32) {
                opaqueSamples++
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val maxCh = maxOf(r, g, b)
                val minCh = minOf(r, g, b)
                if (maxCh - minCh > 18) return false
            }
            x += stepX
        }
        y += stepY
    }
    return opaqueSamples > 0
}

/** 渲染插件位图图标: 单色模板图标跟随 [tint], 彩色图标保持原色 */
@Composable
internal fun PluginBitmapIcon(
    bitmap: Bitmap,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
) {
    val isMono = remember(bitmap) { isMonochromeTemplateBitmap(bitmap) }
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        colorFilter = if (isMono) ColorFilter.tint(tint) else null,
        modifier = modifier.alpha(alpha),
    )
}

/**
 * 插件图标块: 自带图标优先, 否则按类型着色的圆角方块默认图标; 停用态降透明并叠加遮罩
 */
@Composable
internal fun PluginIconTile(
    vm: PaintViewModel,
    plugin: InstalledPlugin,
    size: Dp = 44.dp,
    showDisabledBadge: Boolean = true,
) {
    val colors = Theme.current
    val icon = vm.pluginIcons[plugin.id]
    val tileShape = RoundedCornerShape(Theme.corners.md)
    val isDisabled = !plugin.enabled && !plugin.isBroken
    val dimAlpha = if (isDisabled) 0.52f else 1f
    val defaultTint = when {
        plugin.isBroken -> colors.error
        plugin.manifest != null -> pluginTypeTint(plugin.manifest.type)
        else -> colors.accent
    }

    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        if (icon != null && !icon.isRecycled) {
            val isMono = remember(icon) { isMonochromeTemplateBitmap(icon) }
            if (isMono) {
                Box(
                    modifier = Modifier
                        .size(size)
                        .clip(tileShape)
                        .background(defaultTint.copy(alpha = 0.14f))
                        .alpha(dimAlpha),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = icon.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        colorFilter = ColorFilter.tint(defaultTint),
                        modifier = Modifier.size(size * 0.54f),
                    )
                }
            } else {
                Image(
                    bitmap = icon.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .size(size)
                        .clip(tileShape)
                        .alpha(dimAlpha),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(tileShape)
                    .background(defaultTint.copy(alpha = 0.14f))
                    .alpha(dimAlpha),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_plugin),
                    contentDescription = null,
                    tint = defaultTint,
                    modifier = Modifier.size(size * 0.48f),
                )
            }
        }

        if (showDisabledBadge) {
            AnimatedVisibility(
                visible = isDisabled,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(colors.panel.copy(alpha = 0.88f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PowerOff,
                        contentDescription = stringResource(R.string.plugin_disabled),
                        tint = colors.subText,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

/** 权限明细行: 风险点 + 名称 + 高危标记 + 已授权/未授权 */
@Composable
internal fun PermissionRow(perm: PluginPermission, granted: Boolean) {
    val colors = Theme.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (perm.isHighRisk) colors.warning else colors.accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = pluginPermissionLabel(perm),
            color = colors.text,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        if (perm.isHighRisk) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(Theme.corners.xs))
                    .background(colors.warning.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(
                    text = stringResource(R.string.plugin_permission_high_risk),
                    color = colors.warning,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = stringResource(
                if (granted) R.string.plugin_permission_granted else R.string.plugin_permission_not_granted
            ),
            color = if (granted) colors.accent else colors.subText,
            fontSize = 11.sp,
        )
    }
}
