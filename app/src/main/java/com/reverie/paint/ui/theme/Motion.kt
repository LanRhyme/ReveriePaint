/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import com.reverie.paint.model.UiAnimationSpeed

/**
 * 统一动效 token。
 * 支持根据用户设置的 [currentSpeed]（标准 / 极速 <= 0.1s / 关闭）动态调整动效曲线与时长。
 */
object Motion {
    var currentSpeed: UiAnimationSpeed by mutableStateOf(UiAnimationSpeed.NORMAL)

    const val cardPressScale: Float = 0.96f

    val snapBouncy: AnimationSpec<Float>
        get() = when (currentSpeed) {
            UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.55f, stiffness = 400f)
            UiAnimationSpeed.FAST -> spring(dampingRatio = 0.70f, stiffness = 1200f)
            UiAnimationSpeed.OFF -> snap()
        }

    val springSoft: AnimationSpec<Float>
        get() = when (currentSpeed) {
            UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.85f, stiffness = 350f)
            UiAnimationSpeed.FAST -> spring(dampingRatio = 0.90f, stiffness = 1200f)
            UiAnimationSpeed.OFF -> snap()
        }

    val springSnap: AnimationSpec<Float>
        get() = when (currentSpeed) {
            UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.90f, stiffness = 500f)
            UiAnimationSpeed.FAST -> spring(dampingRatio = 0.95f, stiffness = 1500f)
            UiAnimationSpeed.OFF -> snap()
        }

    /** 果冻回弹：低阻尼晃 2-3 周期（软体容器松手回正） */
    val springJelly: AnimationSpec<Float>
        get() = when (currentSpeed) {
            UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.45f, stiffness = 260f)
            UiAnimationSpeed.FAST -> spring(dampingRatio = 0.65f, stiffness = 1000f)
            UiAnimationSpeed.OFF -> snap()
        }

    /** 通用自适应弹簧：响应三档动效开关 */
    fun <T> springSpec(
        dampingRatio: Float = 0.85f,
        stiffness: Float = 450f,
    ): FiniteAnimationSpec<T> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> spring(dampingRatio = dampingRatio, stiffness = stiffness)
        UiAnimationSpeed.FAST -> spring(
            dampingRatio = dampingRatio.coerceAtLeast(0.75f),
            stiffness = (stiffness * 2.6f).coerceAtLeast(1100f),
        )
        UiAnimationSpeed.OFF -> snap()
    }

    /** 面板出入场入场用泛型版本 */
    fun <T> enterSpring(): FiniteAnimationSpec<T> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.80f, stiffness = 460f)
        UiAnimationSpeed.FAST -> spring(dampingRatio = 0.88f, stiffness = 1300f)
        UiAnimationSpeed.OFF -> snap()
    }

    /** 面板出场退场用泛型版本（标准模式下 160ms 干脆减速，极速模式 70ms <= 0.1s，关闭模式直接 snap） */
    fun <T> exitTween(baseMillis: Int = 160): FiniteAnimationSpec<T> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> tween(baseMillis, easing = FastOutSlowInEasing)
        UiAnimationSpeed.FAST -> tween(70, easing = FastOutSlowInEasing)
        UiAnimationSpeed.OFF -> snap()
    }

    /** FlClash 锚点弹层膨胀弹簧（dampingRatio = 0.754, stiffness = 400） */
    fun <T> popupSpring(): FiniteAnimationSpec<T> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.754f, stiffness = 400f)
        UiAnimationSpeed.FAST -> spring(dampingRatio = 0.86f, stiffness = 1200f)
        UiAnimationSpeed.OFF -> snap()
    }

    /** 锚点弹层退场曲线（干脆减速收回，与 FlClash prism_ui 一致） */
    fun <T> popupExitSpec(): FiniteAnimationSpec<T> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> tween(durationMillis = 150, easing = FastOutSlowInEasing)
        UiAnimationSpeed.FAST -> tween(durationMillis = 65, easing = FastOutSlowInEasing)
        UiAnimationSpeed.OFF -> snap()
    }

    /** 状态色彩过渡规格（选项高亮、触发胶囊填充与描边渐变） */
    fun <T> colorSpec(): FiniteAnimationSpec<T> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> tween(durationMillis = 160, easing = FastOutSlowInEasing)
        UiAnimationSpeed.FAST -> tween(durationMillis = 70, easing = FastOutSlowInEasing)
        UiAnimationSpeed.OFF -> snap()
    }

    /** 弹层动态圆角变形规格（入场约 70ms 后由紧致小圆角平滑过渡至卡片圆角） */
    fun <T> popupCornerSpec(): FiniteAnimationSpec<T> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.78f, stiffness = 420f)
        UiAnimationSpeed.FAST -> tween(durationMillis = 70, easing = FastOutSlowInEasing)
        UiAnimationSpeed.OFF -> snap()
    }

    val popupCornerDelayMillis: Long
        get() = when (currentSpeed) {
            UiAnimationSpeed.NORMAL -> 70L
            UiAnimationSpeed.FAST -> 20L
            UiAnimationSpeed.OFF -> 0L
        }

    fun popupEnterTransition(origin: TransformOrigin = TransformOrigin(0.5f, 0f)): EnterTransition =
        when (currentSpeed) {
            UiAnimationSpeed.NORMAL ->
                fadeIn(tween(durationMillis = 120, easing = FastOutSlowInEasing)) +
                    scaleIn(animationSpec = popupSpring(), initialScale = 0.86f, transformOrigin = origin)
            UiAnimationSpeed.FAST ->
                fadeIn(tween(durationMillis = 60, easing = FastOutSlowInEasing)) +
                    scaleIn(animationSpec = popupSpring(), initialScale = 0.90f, transformOrigin = origin)
            UiAnimationSpeed.OFF -> EnterTransition.None
        }

    fun popupExitTransition(origin: TransformOrigin = TransformOrigin(0.5f, 0f)): ExitTransition =
        when (currentSpeed) {
            UiAnimationSpeed.NORMAL ->
                fadeOut(popupExitSpec()) +
                    scaleOut(
                        animationSpec = popupExitSpec(),
                        targetScale = 0.88f,
                        transformOrigin = origin,
                    )
            UiAnimationSpeed.FAST ->
                fadeOut(popupExitSpec()) +
                    scaleOut(
                        animationSpec = popupExitSpec(),
                        targetScale = 0.92f,
                        transformOrigin = origin,
                    )
            UiAnimationSpeed.OFF -> ExitTransition.None
        }

    /** 下拉箭头旋转动画规格 */
    fun chevronSpec(): FiniteAnimationSpec<Float> = when (currentSpeed) {
        UiAnimationSpeed.NORMAL -> spring(dampingRatio = 0.82f, stiffness = 520f)
        UiAnimationSpeed.FAST -> spring(dampingRatio = 0.90f, stiffness = 1400f)
        UiAnimationSpeed.OFF -> snap()
    }

    /** 条件区域展开过渡 */
    fun expandEnter(): EnterTransition = when (currentSpeed) {
        UiAnimationSpeed.NORMAL ->
            fadeIn(tween(durationMillis = 150, easing = FastOutSlowInEasing)) +
                expandVertically(animationSpec = enterSpring())
        UiAnimationSpeed.FAST ->
            fadeIn(tween(durationMillis = 65, easing = FastOutSlowInEasing)) +
                expandVertically(animationSpec = enterSpring())
        UiAnimationSpeed.OFF -> EnterTransition.None
    }

    /** 条件区域收起过渡 */
    fun collapseExit(): ExitTransition = when (currentSpeed) {
        UiAnimationSpeed.NORMAL ->
            fadeOut(tween(durationMillis = 120, easing = FastOutSlowInEasing)) +
                shrinkVertically(animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing))
        UiAnimationSpeed.FAST ->
            fadeOut(tween(durationMillis = 55, easing = FastOutSlowInEasing)) +
                shrinkVertically(animationSpec = tween(durationMillis = 65, easing = FastOutSlowInEasing))
        UiAnimationSpeed.OFF -> ExitTransition.None
    }
}

