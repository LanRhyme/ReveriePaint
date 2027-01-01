// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import com.reverie.paint.model.UiAnimationSpeed
import top.reverienook.revo.ui.RevoMotion

internal val UiAnimationSpeed.revoMotion: RevoMotion
    get() = when (this) {
        UiAnimationSpeed.NORMAL -> RevoMotion.Smooth
        UiAnimationSpeed.FAST -> RevoMotion.Fast
        UiAnimationSpeed.OFF -> RevoMotion.Off
    }

/** 页面及绘画操作沿用 RP 的速度设置，曲线、弹性和时长与 RevoTheme 共用同一实现。 */
object Motion {
    var currentSpeed: UiAnimationSpeed by mutableStateOf(UiAnimationSpeed.NORMAL)
    private val motion get() = currentSpeed.revoMotion
    val enabled get() = motion != RevoMotion.Off

    /** 位移、尺寸、形状用弹簧，打断时可从当前速度继续。 */
    fun <T> spatial(
        durationMillis: Int = 300,
        bounce: Float = 0f,
        visibilityThreshold: T? = null,
    ): FiniteAnimationSpec<T> = motion.spatial(durationMillis, bounce, visibilityThreshold)

    /** 透明度、颜色和光感使用有界渐变。 */
    fun <T> effects(durationMillis: Int = 140): FiniteAnimationSpec<T> = motion.effects(durationMillis)

    fun fadeEnter() = if (enabled) fadeIn(effects(135)) else EnterTransition.None
    fun fadeExit() = if (enabled) fadeOut(effects(110)) else ExitTransition.None

    val cardPressScale get() = motion.cardPressScale
    val snapBouncy get() = motion.snapBouncy
    val springSoft get() = motion.springSoft
    val springSnap get() = motion.springSnap
    val springJelly get() = motion.springJelly

    fun <T> springSpec(dampingRatio: Float = 0.85f, stiffness: Float = 450f) =
        motion.springSpec<T>(dampingRatio, stiffness)

    fun <T> enterSpring() = motion.enterSpring<T>()
    fun <T> exitTween(baseMillis: Int = 160) = motion.exitTween<T>(baseMillis)
    fun <T> colorSpec() = motion.colorSpec<T>()
    fun chevronSpec() = motion.chevronSpec()

    fun <T> popupSpring() = motion.popupSpring<T>()
    fun <T> popupExitSpec() = motion.popupExitSpec<T>()
    fun <T> popupCornerSpec() = motion.popupCornerSpec<T>()
    val popupCornerDelayMillis get() = motion.popupCornerDelayMillis
    fun popupEnterTransition(origin: TransformOrigin = TransformOrigin(0.5f, 0f)) = motion.popupEnterTransition(origin)
    fun popupExitTransition(origin: TransformOrigin = TransformOrigin(0.5f, 0f)) = motion.popupExitTransition(origin)
    fun expandEnter() = motion.expandEnter()
    fun collapseExit() = motion.collapseExit()
}
