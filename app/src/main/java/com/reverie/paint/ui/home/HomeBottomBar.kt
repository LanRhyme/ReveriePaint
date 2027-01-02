/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.graphics.BlurMaskFilter
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.goCreate
import com.reverie.paint.ui.components.surfaceRim
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintRevoTheme
import com.reverie.paint.ui.theme.glassRimBrush
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import top.reverienook.revo.ui.RevoNavigationBar
import top.reverienook.revo.ui.RevoNavigationBarItem
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.liquidLean
import top.reverienook.revo.ui.pressGrow

internal val HOME_DOCK_HEIGHT = 48.dp

/** 松手时导航滑块会立即核对选中项，不能等下一次重组才把新的布尔值交给各个槽位。 */
internal class HomeTabSelection(readTab: () -> Int) {
    val current by derivedStateOf(readTab)
    val home = derivedStateOf { current == 0 }
    val gallery = derivedStateOf { current == 1 }
    val settings = derivedStateOf { current == 2 }
}

/**
 * 外部投影（参考 dsh-Go `_GlassShadowPainter`）：
 * 使用 [ClipOp.Difference] 只在形状外部绘制柔和投影，避免半透明底栏内部被阴影弄脏发灰。
 * 预缓存 [BlurMaskFilter] 与 [Path]，绘制期零对象分配。
 */
@Composable
internal fun Modifier.externalShadow(
    shape: Shape,
    elevation: Dp,
    spotColor: Color,
    offsetY: Dp = 6.dp,
): Modifier = externalShadow(
    shape = shape,
    elevation = elevation,
    spotColorProvider = { spotColor },
    offsetY = offsetY,
)

/**
 * 支持延迟读取颜色的外部投影重载：动画期间仅在绘制阶段计算阴影透明度，零重组开销。
 */
@Composable
private fun Modifier.externalShadow(
    shape: Shape,
    elevation: Dp,
    spotColorProvider: () -> Color,
    offsetY: Dp = 6.dp,
): Modifier {
    val density = LocalDensity.current
    val blurPx = with(density) { elevation.toPx() }
    val offsetYPx = with(density) { offsetY.toPx() }
    val shadowPaint = remember(blurPx) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            if (blurPx > 0.5f) {
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
        }
    }
    if (blurPx <= 0.5f) return this
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val shapePath = Path().apply { addOutline(outline) }
        onDrawBehind {
            val spotColor = spotColorProvider()
            if (spotColor.alpha <= 0.001f) return@onDrawBehind
            shadowPaint.color = spotColor.toArgb()
            clipPath(shapePath, clipOp = ClipOp.Difference) {
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    native.save()
                    native.translate(0f, offsetYPx)
                    native.drawPath(shapePath.asAndroidPath(), shadowPaint)
                    native.restore()
                }
            }
        }
    }
}

/**
 * 主页底栏磨砂表面（移除炫光/反光带，仅保留干净柔和的磨砂底与 0.5dp 极细微边 + 外部投影）：
 */
@Composable
internal fun Modifier.homeLiquidGlassSurface(
    colors: AppColors,
    shape: Shape = CircleShape,
    hazeState: HazeState? = null,
): Modifier {
    val isDark = colors.panel.luminance() < 0.5f
    val fallbackAlpha = 0.94f

    val shadowColor = if (isDark) Color.Black.copy(alpha = 0.36f) else Color.Black.copy(alpha = 0.11f)
    val rimBrush = remember(isDark) { glassRimBrush(isDark) }

    return this
        .externalShadow(
            shape = shape,
            elevation = 16.dp,
            spotColor = shadowColor,
            offsetY = 6.dp,
        )
        .clip(shape)
        .then(
            if (hazeState != null) {
                Modifier.hazeEffect(
                    state = hazeState,
                    style = Glass.dockStyle(),
                )
            } else {
                Modifier.background(colors.panel.copy(alpha = fallbackAlpha))
            },
        )
        .surfaceRim(shape, rimBrush)
}

@Composable
internal fun HomeBottomBar(
    colors: AppColors,
    vm: PaintViewModel,
    selection: HomeTabSelection,
    showHomeTab: Boolean = true,
    blurDock: Boolean = true,
    modifier: Modifier = Modifier,
    april: AprilChase? = null,
) {
    val isCompactPhone = LocalConfiguration.current.screenWidthDp < 440

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (april?.active == true) Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics { }
                else Modifier,
            )
            .padding(horizontal = if (isCompactPhone) 12.dp else 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactPhone) 8.dp else 10.dp),
        ) {
            HomeNavigation(
                selection = selection,
                showHomeTab = showHomeTab,
                compact = isCompactPhone,
                blurDock = blurDock,
                modifier = Modifier.weight(1f, fill = false),
                onSelectTab = { vm.homeSelectedTab = it },
            )

            if (april != null) {
                AprilCreateButton(april, colors, onCreate = vm::goCreate)
            } else {
                DetachedCreateButton(colors, onClick = vm::goCreate)
            }
        }
    }
}

/** 保留主页等宽槽和独立的新建按钮，拖动、形变、裁切及松手交给同一个 RevoUI 导航滑块。 */
@Composable
private fun HomeNavigation(
    selection: HomeTabSelection,
    showHomeTab: Boolean,
    compact: Boolean,
    blurDock: Boolean,
    modifier: Modifier,
    onSelectTab: (Int) -> Unit,
) {
    val home = stringResource(R.string.home_tab_title)
    val gallery = stringResource(R.string.gallery_title)
    val settings = stringResource(R.string.settings_title)
    val iconSize = if (compact) 16.dp else 18.dp
    val minSlot = if (compact) 64.dp else 86.dp
    val count = if (showHomeTab) 3 else 2
    val measurer = rememberTextMeasurer()
    val labelStyle = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    val maxLabel = remember(measurer, labelStyle, home, gallery, settings, showHomeTab) {
        val labels = if (showHomeTab) listOf(home, gallery, settings) else listOf(gallery, settings)
        labels.maxOf { measurer.measure(it, labelStyle, maxLines = 1).size.width }
    }
    // 图文间距 5 dp，两侧内边距各 6 dp。外层 Row 在窄屏先给新建按钮留位。
    val slot = maxOf(minSlot, with(LocalDensity.current) { maxLabel.toDp() } + iconSize + 17.dp)
    val style = RevoTheme.current
    PaintRevoTheme(if (blurDock) style else style.copy(blurEnabled = false)) {
        RevoNavigationBar(modifier.width(slot * count + 6.dp)) {
            if (showHomeTab) {
                RevoNavigationBarItem(selection.home, { onSelectTab(0) }, home) {
                    Icon(painterResource(R.drawable.ic_home), null, Modifier.size(iconSize))
                }
            }
            RevoNavigationBarItem(selection.gallery, { onSelectTab(1) }, gallery) {
                Icon(painterResource(R.drawable.ic_brush), null, Modifier.size(iconSize))
            }
            RevoNavigationBarItem(selection.settings, { onSelectTab(2) }, settings) {
                Icon(painterResource(R.drawable.ic_settings), null, Modifier.size(iconSize))
            }
        }
    }
}

@Composable
private fun DetachedCreateButton(
    colors: AppColors,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val isDark = colors.panel.luminance() < 0.5f
    val pressed by interactionSource.collectIsPressedAsState()
    val light by animateFloatAsState(
        targetValue = if (pressed && Motion.enabled) 1f else 0f,
        animationSpec = Motion.effects(115),
        label = "createButtonShadow",
    )
    CreateButtonFace(
        colors,
        modifier = Modifier
            .size(HOME_DOCK_HEIGHT)
            .pressGrow(interactionSource, growFraction = 0.12f)
            .liquidLean(interactionSource, maxOffset = 4.dp)
            .externalShadow(
                shape = CircleShape,
                elevation = 15.dp,
                spotColorProvider = {
                    if (isDark) Color.Black.copy(alpha = 0.36f + 0.16f * light)
                    else colors.accent.copy(alpha = 0.30f + 0.15f * light)
                },
                offsetY = 5.dp,
            ),
        action = Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClickLabel = stringResource(R.string.home_new_canvas),
        ) {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        },
    )
}

@Composable
internal fun CreateButtonFace(colors: AppColors, modifier: Modifier, action: Modifier = Modifier) {
    Box(
        modifier = modifier.clip(CircleShape).background(colors.accent).then(action),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_plus),
            contentDescription = stringResource(R.string.home_new_canvas),
            tint = colors.onAccent,
            modifier = Modifier.size(22.dp),
        )
    }
}
