/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import com.reverie.paint.studio.home.HomeNavigation
import com.reverie.paint.studio.home.DockMotion
import android.graphics.BlurMaskFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.*
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.components.surfaceRim
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.glassRimBrush
import com.reverie.paint.ui.theme.Motion
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

internal val HOME_DOCK_HEIGHT = com.reverie.paint.studio.home.HOME_DOCK_HEIGHT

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
    selectedTab: Int,
    showHomeTab: Boolean = true,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
    april: AprilChase? = null,
) {
    HomeNavigation(
        colors = colors.homePalette(),
        selectedTab = selectedTab,
        onSelectTab = { vm.homeSelectedTab = it },
        onCreate = vm::goCreate,
        modifier = modifier.then(
            if (april?.active == true) Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {} else Modifier,
        ),
        showHomeTab = showHomeTab,
        compact = LocalConfiguration.current.screenWidthDp < 440,
        motion = when (Motion.currentSpeed) {
            UiAnimationSpeed.FAST -> DockMotion.FAST
            UiAnimationSpeed.OFF -> DockMotion.OFF
            else -> DockMotion.NORMAL
        },
        surface = Modifier.homeLiquidGlassSurface(colors, hazeState = hazeState.takeIf { vm.blurBackground }),
        shadow = { target, shape, elevation, color, offset -> target.externalShadow(shape, elevation, color, offset) },
        createButton = if (april == null) null else {
            { AprilCreateButton(april, colors, onCreate = vm::goCreate) }
        },
    )
}

@Composable
internal fun CreateButtonFace(colors: AppColors, modifier: Modifier, action: Modifier = Modifier) {
    com.reverie.paint.studio.home.CreateButtonFace(colors.homePalette(), modifier, action)
}
