// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.QuickSliderStyle
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

const val PAINTING_ONBOARDING_STEPS = 7

/** [target] is the unpadded panel rectangle in pixels relative to the overlay. */
@Composable
fun PaintingOnboardingSpotlight(
    step: Int,
    target: Rect?,
    leftHand: Boolean,
    layerCount: Int,
    layerRowHeightDp: Int,
    sliderHeight: Int,
    onSliderHeight: (Int) -> Unit,
    sliderStyle: QuickSliderStyle,
    onSliderStyle: (QuickSliderStyle) -> Unit,
    onStep: (Int) -> Unit,
    onDismiss: () -> Unit,
    onOpenLayout: () -> Unit,
    modifier: Modifier = Modifier,
    desktop: Boolean = true,
    screenDp: DpSize? = null,
    smallDevice: Boolean = false,
    accent: Color = RevoTheme.colors.accent,
) {
    val density = LocalDensity.current
    val currentStep = step.coerceIn(0, PAINTING_ONBOARDING_STEPS - 1)
    val onPrev: () -> Unit = { if (currentStep > 0) onStep(currentStep - 1) }
    val onNext: () -> Unit = {
        if (currentStep < PAINTING_ONBOARDING_STEPS - 1) onStep(currentStep + 1) else onDismiss()
    }
    BoxWithConstraints(
        modifier = modifier.fillMaxSize().zIndex(750f).pointerInput(Unit) {
            // Keep presses on the scrim out of the drawing surface.
            detectTapGestures {}
        },
    ) {
        val screen = screenDp ?: DpSize(maxWidth, maxHeight)
        val isCompact = screen.width < 600.dp
        val isSmallScreen = smallDevice || isCompact || screen.height < 520.dp
        val isLandscape = screen.width > screen.height
        val screenWidthPx = constraints.maxWidth.toFloat()
        val screenHeightPx = constraints.maxHeight.toFloat()
        val padPx = with(density) { (if (isCompact) 6.dp else 8.dp).toPx() }
        val targetRect = onboardingTargetRect(
            currentStep, target, leftHand, layerCount, layerRowHeightDp,
            screenWidthPx, screenHeightPx, padPx, density.density,
        )
        val animSpec = if (RevoTheme.motion == RevoMotion.Off) snap<Float>() else spring<Float>(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessLow,
        )
        val animLeft by animateFloatAsState(targetRect.left, animSpec, label = "spotlight_l")
        val animTop by animateFloatAsState(targetRect.top, animSpec, label = "spotlight_t")
        val animRight by animateFloatAsState(targetRect.right, animSpec, label = "spotlight_r")
        val animBottom by animateFloatAsState(targetRect.bottom, animSpec, label = "spotlight_b")

        val cornerRadiusPx = with(density) { (if (isCompact) 14.dp else 18.dp).toPx() }

        // 聚光灯遮罩：离屏渲染层 + Clear 挖孔 + 强调光圈
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawBehind {
                    // 1. 半透明暗色遮罩
                    drawRect(Color(0xB31A1817))

                    // 2. 聚光灯挖孔 (圆角矩形)
                    val w = (animRight - animLeft).coerceAtLeast(0f)
                    val h = (animBottom - animTop).coerceAtLeast(0f)
                    if (w > 0f && h > 0f) {
                        drawRoundRect(
                            color = Color.Black,
                            topLeft = Offset(animLeft, animTop),
                            size = Size(w, h),
                            cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                            blendMode = BlendMode.Clear,
                        )

                        // 3. 柔和聚焦光圈
                        drawRoundRect(
                            color = accent.copy(alpha = 0.85f),
                            topLeft = Offset(animLeft, animTop),
                            size = Size(w, h),
                            cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                            style = Stroke(width = if (isCompact) 2.dp.toPx() else 2.5.dp.toPx()),
                        )
                    }
                },
        )

        val margin = if (isSmallScreen) 10.dp else 16.dp
        val marginPx = with(density) { margin.toPx() }
        val cardWidth = when {
            !isSmallScreen -> 390.dp
            isLandscape -> minOf(380.dp, (maxWidth - margin * 2).coerceAtLeast(240.dp))
            else -> minOf(360.dp, (maxWidth - margin * 2).coerceAtLeast(200.dp))
        }
        val cardWidthPx = with(density) { cardWidth.toPx() }
        var measuredHeightPx by remember(isSmallScreen) { mutableFloatStateOf(0f) }
        val cardHeightPx = measuredHeightPx.takeIf { it > 0f }
            ?: with(density) { (if (isSmallScreen) 135.dp else 320.dp).toPx() }
        val (cardX, cardY) = if (isSmallScreen) {
            computeCompactCardPosition(
                currentStep, animTop, animBottom, animLeft, animRight, screenWidthPx, screenHeightPx,
                cardWidthPx, cardHeightPx, marginPx, isLandscape,
            )
        } else {
            computeCardPosition(
                currentStep, animTop, animBottom, animLeft, animRight, screenWidthPx, screenHeightPx,
                cardWidthPx, cardHeightPx, marginPx, isCompact = false,
            )
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(cardX.roundToInt(), cardY.roundToInt()) }
                .widthIn(max = cardWidth)
                .onSizeChanged { measuredHeightPx = it.height.toFloat() },
        ) {
            if (isSmallScreen) {
                CompactOnboardingCard(
                    step = currentStep, totalSteps = PAINTING_ONBOARDING_STEPS, desktop = desktop,
                    onPrev = onPrev, onNext = onNext, onSkip = onDismiss,
                )
            } else {
                OnboardingCard(
                    step = currentStep, totalSteps = PAINTING_ONBOARDING_STEPS, desktop = desktop,
                    sliderHeight = sliderHeight, onSliderHeight = onSliderHeight,
                    sliderStyle = sliderStyle, onSliderStyle = onSliderStyle,
                    isCompact = false, maxAvailableHeightPx = screenHeightPx - marginPx * 2,
                    onPrev = onPrev, onNext = onNext, onSkip = onDismiss,
                    onOpenThemeSettings = {
                        onDismiss()
                        onOpenLayout()
                    },
                )
            }
        }
    }
}

/** Use measured bounds as soon as the panel opens. Match the Android estimate during its first layout. */
internal fun onboardingTargetRect(
    step: Int,
    target: Rect?,
    leftHand: Boolean,
    layerCount: Int,
    layerRowHeightDp: Int,
    screenWidth: Float,
    screenHeight: Float,
    padPx: Float,
    density: Float,
): Rect {
    fun padded(rect: Rect) = Rect(
        (rect.left - padPx).coerceAtLeast(0f),
        (rect.top - padPx).coerceAtLeast(0f),
        (rect.right + padPx).coerceAtMost(screenWidth),
        (rect.bottom + padPx).coerceAtMost(screenHeight),
    )
    if (target != null) {
        val measured = if (step == 2 || step == 4) {
            target.width > 20f && target.height > 20f
        } else {
            target.width > 10f && target.height > 0f
        }
        if (measured) return padded(target)
    }
    return when (step) {
        0, 1 -> {
            val top = if (step == 0) 48f * density else screenHeight * .45f
            val bottom = if (step == 0) screenHeight * .55f else screenHeight - 16f * density
            val width = 56f * density
            if (leftHand) Rect(screenWidth - width, top, screenWidth, bottom) else Rect(0f, top, width, bottom)
        }
        2 -> {
            val width = 236f * density
            val left = if (leftHand) screenWidth - 52f * density - width else 52f * density
            val top = 82f * density
            padded(Rect(left + 8f * density, top, left + width - 8f * density, top + 150f * density))
        }
        3, 6 -> {
            val height = 56f * density
            if (leftHand) Rect(0f, 0f, screenWidth * .45f, height)
            else Rect(screenWidth * .55f, 0f, screenWidth, height)
        }
        4 -> {
            val width = minOf(300f * density, screenWidth * .85f)
            val top = 44f * density
            val estimated = (96f + layerCount.coerceIn(1, 8) * layerRowHeightDp) * density
            val height = estimated.coerceIn(
                minOf(200f * density, screenHeight * .70f),
                maxOf(200f * density, screenHeight * .70f),
            )
            val left = if (leftHand) 8f * density else screenWidth - width - 8f * density
            padded(Rect(left, top, left + width, top + height))
        }
        5 -> {
            val cx = screenWidth / 2f
            val cy = screenHeight / 2f
            val radius = minOf(screenWidth, screenHeight) * .18f
            Rect(cx - radius, cy - radius, cx + radius, cy + radius)
        }
        else -> Rect.Zero
    }
}

/**
 * 计算小屏模式下精炼卡片的智能吸附与防遮挡坐标
 *
 * 策略：
 * 1. 竖屏：水平居中，根据高亮目标重心智能置底或置顶，留出充足余量；
 * 2. 横屏：纵向居中，高亮在左侧则置于右侧，高亮在右侧则置于左侧，中间/顶栏高亮则置底；
 * 3. 严格受限于屏幕 [marginPx, screenWidth - cardWidth - marginPx] 与 [marginPx, screenHeight - cardHeight - marginPx] 安全区间。
 */
fun computeCompactCardPosition(
    step: Int,
    targetTop: Float,
    targetBottom: Float,
    targetLeft: Float,
    targetRight: Float,
    screenWidth: Float,
    screenHeight: Float,
    cardWidthPx: Float,
    cardHeightPx: Float,
    marginPx: Float,
    isLandscape: Boolean,
): Pair<Float, Float> {
    var x: Float
    var y: Float

    val maxBoundX = (screenWidth - cardWidthPx - marginPx).coerceAtLeast(marginPx)
    val maxBoundY = (screenHeight - cardHeightPx - marginPx).coerceAtLeast(marginPx)

    if (isLandscape) {
        if (targetRight <= screenWidth * 0.45f) {
            // 高亮在左侧 (侧边工具栏、滑块、扩展工具) -> 卡片置于右侧垂直居中
            x = maxBoundX
            y = ((screenHeight - cardHeightPx) / 2f).coerceIn(marginPx, maxBoundY)
        } else if (targetLeft >= screenWidth * 0.55f) {
            // 高亮在右侧 (图层面板) -> 卡片置于左侧垂直居中
            x = marginPx
            y = ((screenHeight - cardHeightPx) / 2f).coerceIn(marginPx, maxBoundY)
        } else {
            // 高亮在中间或顶部 -> 水平居中，空间充足则置底，否则置顶
            x = ((screenWidth - cardWidthPx) / 2f).coerceIn(marginPx, maxBoundX)
            val spaceBottom = screenHeight - targetBottom - marginPx
            val spaceTop = targetTop - marginPx
            y = if (spaceBottom >= cardHeightPx || spaceBottom >= spaceTop) {
                maxBoundY
            } else {
                marginPx
            }
        }
    } else {
        // 竖屏：水平居中
        x = ((screenWidth - cardWidthPx) / 2f).coerceIn(marginPx, maxBoundX)

        val spaceBottom = screenHeight - targetBottom - marginPx
        val spaceTop = targetTop - marginPx

        // 若高亮区域主要在屏幕下半部 (如步骤 1 调节滑块)，置于顶部；否则默认置底
        y = if (targetTop >= screenHeight * 0.40f && spaceTop >= cardHeightPx) {
            marginPx + 6f
        } else if (spaceBottom >= cardHeightPx) {
            maxBoundY
        } else if (spaceTop >= cardHeightPx) {
            marginPx + 6f
        } else {
            if (spaceBottom >= spaceTop) maxBoundY else marginPx + 6f
        }
    }

    x = x.coerceIn(marginPx, maxBoundX)
    y = y.coerceIn(marginPx, maxBoundY)

    return Pair(x, y)
}

/**
 * 计算气泡卡片自适应呈现坐标
 *
 * 智能防遮挡策略：
 * 1. 宽屏平板：当目标左/右侧有充足空间时，卡片横向并排贴合；
 * 2. 窄屏手机：水平并排必然遮挡高亮处，因此一律沿垂直方向（下方或上方）避让，绝不盖住高亮区域。
 */
fun computeCardPosition(
    step: Int,
    targetTop: Float,
    targetBottom: Float,
    targetLeft: Float,
    targetRight: Float,
    screenWidth: Float,
    screenHeight: Float,
    cardWidthPx: Float,
    cardHeightPx: Float,
    marginPx: Float,
    isCompact: Boolean,
): Pair<Float, Float> {
    var x: Float
    var y: Float

    val spaceLeft = targetLeft - marginPx
    val spaceRight = screenWidth - targetRight - marginPx
    val spaceTop = targetTop - marginPx
    val spaceBottom = screenHeight - targetBottom - marginPx

    // 检查是否有足够的横向空间并列卡片（仅平板宽屏且单侧空间宽裕时允许）
    val fitsHorizontally = !isCompact && (spaceRight >= cardWidthPx + marginPx || spaceLeft >= cardWidthPx + marginPx)

    if (fitsHorizontally) {
        val maxAllowedX = (screenWidth - cardWidthPx - marginPx).coerceAtLeast(marginPx)
        when (step) {
            0, 1 -> {
                // 侧边栏
                if (targetRight < screenWidth * 0.5f) {
                    x = (targetRight + marginPx).coerceAtMost(maxAllowedX)
                } else {
                    x = (targetLeft - cardWidthPx - marginPx).coerceAtLeast(marginPx)
                }
                y = (targetTop + targetBottom - cardHeightPx) / 2f
            }
            2 -> {
                // 快捷面板与视图工具
                if (targetRight < screenWidth * 0.5f) {
                    x = (targetRight + marginPx).coerceAtMost(maxAllowedX)
                } else {
                    x = (targetLeft - cardWidthPx - marginPx).coerceAtLeast(marginPx)
                }
                y = targetTop.coerceAtLeast(marginPx)
            }
            4 -> {
                // 图层面板
                if (targetRight < screenWidth * 0.5f) {
                    x = (targetRight + marginPx).coerceAtMost(maxAllowedX)
                } else {
                    x = (targetLeft - cardWidthPx - marginPx).coerceAtLeast(marginPx)
                }
                y = targetTop + 16f
            }
            else -> {
                x = (screenWidth - cardWidthPx) / 2f
                val maxAllowedY = (screenHeight - cardHeightPx - marginPx).coerceAtLeast(marginPx)
                y = if (step == 3 || step == 6) targetBottom + marginPx
                else (targetBottom + marginPx).coerceAtMost(maxAllowedY)
            }
        }
    } else {
        // 手机/窄屏模式：水平居中卡片，垂直方向根据上下剩余空间智能避让
        val maxAllowedX = (screenWidth - cardWidthPx - marginPx).coerceAtLeast(marginPx)
        x = ((screenWidth - cardWidthPx) / 2f).coerceIn(marginPx, maxAllowedX)

        when (step) {
            3, 6 -> {
                // 顶栏位于顶部，卡片放置在顶栏下方
                y = targetBottom + marginPx
            }
            5 -> {
                // 画布手势 (屏幕中央)
                if (spaceBottom >= cardHeightPx + marginPx) {
                    y = targetBottom + marginPx
                } else {
                    y = targetTop - cardHeightPx - marginPx
                }
            }
            else -> {
                // 步骤 0 (工具栏)、1 (滑块)、2 (扩展面板/视图工具)、4 (图层面板)
                // 智能上下避让：优先置于高亮目标下方，若下方不够且上方充足则置于上方
                if (spaceBottom >= cardHeightPx + marginPx) {
                    y = targetBottom + marginPx
                } else if (spaceTop >= cardHeightPx + marginPx) {
                    y = targetTop - cardHeightPx - marginPx
                } else {
                    // 若上下空间均紧张，放置在空间更大的一侧
                    y = if (spaceBottom >= spaceTop) targetBottom + marginPx else targetTop - cardHeightPx - marginPx
                }
            }
        }
    }

    // 屏幕安全边界约束
    val maxBoundX = (screenWidth - cardWidthPx - marginPx).coerceAtLeast(marginPx)
    val maxBoundY = (screenHeight - cardHeightPx - marginPx).coerceAtLeast(marginPx)
    x = x.coerceIn(marginPx, maxBoundX)
    y = y.coerceIn(marginPx, maxBoundY)

    return Pair(x, y)
}
