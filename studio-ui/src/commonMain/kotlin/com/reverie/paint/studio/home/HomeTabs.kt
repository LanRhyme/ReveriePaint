// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

internal fun homeTabTravel(from: Int, to: Int, direction: LayoutDirection, distancePx: Int): Int {
    if (from == to || distancePx <= 0) return 0
    return if ((to > from) == (direction == LayoutDirection.Ltr)) distancePx else -distancePx
}

internal fun RevoMotion.homeTabEnter(travel: Int): EnterTransition =
    if (this == RevoMotion.Off) EnterTransition.None
    else slideInHorizontally(spatial(285)) { travel } + fadeIn(effects(160))

internal fun RevoMotion.homeTabExit(travel: Int): ExitTransition =
    if (this == RevoMotion.Off) ExitTransition.None
    else slideOutHorizontally(spatial(235)) { -travel } + fadeOut(effects(130))

/** Android draws its glass header outside the grid. Both still follow the same tab transition. */
class HomeTabMotion internal constructor(
    internal val tabs: Transition<Int>,
    internal val enter: EnterTransition,
    internal val exit: ExitTransition,
) {
    @Composable
    fun GalleryHeaderVisibility(modifier: Modifier, content: @Composable AnimatedVisibilityScope.() -> Unit) {
        tabs.AnimatedVisibility(
            visible = { it == 1 }, modifier = modifier, enter = enter, exit = exit, content = content,
        )
    }
}

@Composable
fun rememberHomeTabMotion(selectedTab: Int): HomeTabMotion {
    val tabs = updateTransition(selectedTab, label = "HomeTabTransition")
    val motion = RevoTheme.motion
    val travel = homeTabTravel(
        tabs.segment.initialState, tabs.segment.targetState, LocalLayoutDirection.current,
        with(LocalDensity.current) { 26.dp.roundToPx() },
    )
    return remember(tabs, motion, travel) {
        HomeTabMotion(tabs, motion.homeTabEnter(travel), motion.homeTabExit(travel))
    }
}

@Composable
fun HomeTabs(
    selectedTab: Int,
    gallery: (@Composable (grid: Modifier, header: Modifier) -> Unit)? = null,
    content: @Composable (Int) -> Unit,
) = HomeTabs(rememberHomeTabMotion(selectedTab), gallery, content)

@Composable
fun HomeTabs(
    motion: HomeTabMotion,
    gallery: (@Composable (grid: Modifier, header: Modifier) -> Unit)? = null,
    content: @Composable (Int) -> Unit,
) {
    val instant = RevoTheme.motion == RevoMotion.Off
    val tabs = motion.tabs
    tabs.AnimatedContent(
        transitionSpec = {
            val enter = if (gallery != null && targetState == 1) EnterTransition.None else motion.enter
            val exit = if (gallery != null && initialState == 1) ExitTransition.None else motion.exit
            (enter togetherWith exit).using(null)
        },
        modifier = Modifier.fillMaxSize(),
    ) { tab ->
        if (instant && tab != tabs.targetState) return@AnimatedContent
        if (tab != 1 || gallery == null) {
            content(tab)
        } else {
            // Keep the haze source and its glass header on separate graphics layers.
            fun slide() = if (instant) Modifier else Modifier.animateEnterExit(motion.enter, motion.exit)
            gallery(slide(), slide())
        }
    }
}
