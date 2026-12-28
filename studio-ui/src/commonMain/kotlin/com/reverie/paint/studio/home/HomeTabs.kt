// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

private fun RevoMotion.tabEnter(direction: Int) = slideInHorizontally(enterSpring()) { direction * (it / 16) }

private fun RevoMotion.tabExit(direction: Int) = slideOutHorizontally(exitTween(180)) { -direction * (it / 20) }

private fun AnimatedVisibilityScope.tabSlide(motion: RevoMotion, enter: Int, exit: Int) =
    if (motion == RevoMotion.Off) Modifier else Modifier.animateEnterExit(motion.tabEnter(enter), motion.tabExit(exit))

/** Android hosts its header separately. An embedded gallery shares one fade but slides its two parts independently. */
@Composable
fun HomeTabs(
    selectedTab: Int,
    gallery: (@Composable (grid: Modifier, header: Modifier) -> Unit)? = null,
    content: @Composable (Int) -> Unit,
) {
    val motion = RevoTheme.motion
    val tabs = updateTransition(selectedTab, label = "HomeTabTransition")
    tabs.AnimatedContent(
        transitionSpec = {
            if (motion == RevoMotion.Off) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val direction = if (targetState > initialState) 1 else -1
                val embedded = gallery != null
                val enter = if (embedded && targetState == 1) EnterTransition.None else motion.tabEnter(direction)
                val exit = if (embedded && initialState == 1) ExitTransition.None else motion.tabExit(direction)
                (enter + fadeIn(motion.exitTween(240))) togetherWith (exit + fadeOut(motion.exitTween(160)))
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { tab ->
        if (tab != 1 || gallery == null) {
            content(tab)
        } else {
            val direction = if (tabs.segment.targetState > tabs.segment.initialState) 1 else -1
            gallery(
                tabSlide(motion, direction, direction),
                tabSlide(motion, enter = -1, exit = 1),
            )
        }
    }
}
