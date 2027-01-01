// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import com.reverie.paint.model.UiAnimationSpeed
import top.reverienook.revo.ui.RevoMotion

/** Theme controls and host transitions share the same speed, including immediate completion. */
val UiAnimationSpeed.revoMotion: RevoMotion
    get() = when (this) {
        UiAnimationSpeed.NORMAL -> RevoMotion.Smooth
        UiAnimationSpeed.FAST -> RevoMotion.Fast
        UiAnimationSpeed.OFF -> RevoMotion.Off
    }

/** Canvas coordinates must stay fixed while the first stroke and preview buffers are prepared. */
fun RevoMotion.canvasPageTransition(entering: Boolean): ContentTransform {
    if (this == RevoMotion.Off) {
        return ContentTransform(EnterTransition.None, ExitTransition.None, sizeTransform = null)
    }
    val enter = fadeIn(effects(165))
    val exit = fadeOut(effects(135))
    return if (entering) {
        ContentTransform(enter, exit + scaleOut(spatial(235), 1.025f), sizeTransform = null)
    } else {
        ContentTransform(enter + scaleIn(spatial(285), 1.025f), exit, sizeTransform = null)
    }
}
