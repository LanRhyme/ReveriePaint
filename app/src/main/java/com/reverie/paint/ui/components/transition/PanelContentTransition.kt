// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components.transition

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.reverie.paint.ui.theme.Motion

/** 关动效时保留当前页面的组合位置，但不绘制 AnimatedContent 短暂保留的旧内容。 */
@Composable
internal fun <T> PanelContent(
    targetState: T,
    label: String,
    modifier: Modifier = Modifier,
    depth: (T) -> Int = { 0 },
    resize: Boolean = true,
    contentKey: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        contentKey = contentKey,
        transitionSpec = { panelContentTransition(resize, depth) },
        label = label,
    ) { page ->
        if (Motion.enabled || page == targetState) content(page)
    }
}

/** 标签与面板内容沿导航方向交接，等深的页面仅淡化。 */
private fun <T> AnimatedContentTransitionScope<T>.panelContentTransition(
    resize: Boolean,
    depth: (T) -> Int,
): ContentTransform {
    if (!Motion.enabled) return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    val change = depth(targetState).compareTo(depth(initialState))
    val direction = if (change > 0) SlideDirection.Start else SlideDirection.End
    val enter = fadeIn(Motion.effects(125))
    val exit = fadeOut(Motion.effects(95))
    val transform = if (change == 0) {
        enter togetherWith exit
    } else {
        val arrive = slideIntoContainer(direction, Motion.spatial(235)) { it / 14 }
        val depart = slideOutOfContainer(direction, Motion.spatial(205)) { it / 14 }
        (enter + arrive) togetherWith (exit + depart)
    }
    return transform.using(if (resize) SizeTransform(clip = false) { _, _ -> Motion.spatial(265) } else null)
}
