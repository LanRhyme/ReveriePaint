// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

@Composable
fun HomeTabs(selectedTab: Int, content: @Composable (Int) -> Unit) {
    val motion = RevoTheme.motion
    AnimatedContent(
        targetState = selectedTab,
        transitionSpec = {
            val direction = if (targetState > initialState) 1 else -1
            if (motion == RevoMotion.Off) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                (slideInHorizontally(motion.enterSpring()) { direction * (it / 16) } + fadeIn(motion.exitTween(240)))
                    .togetherWith(
                        slideOutHorizontally(motion.exitTween(180)) { -direction * (it / 20) } +
                            fadeOut(motion.exitTween(160)),
                    )
            }
        },
        modifier = Modifier.fillMaxSize(),
        label = "HomeTabTransition",
    ) { content(it) }
}
