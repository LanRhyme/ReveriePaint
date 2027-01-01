// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

// A shrinking page or an outgoing action bar can still extend past its replacement.
fun Modifier.pageInput(active: Boolean) = if (active) this else clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

/** Retain the active composition when motion changes, but never paint a stale page in instant mode. */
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
    val motion = RevoTheme.motion
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        contentKey = contentKey,
        transitionSpec = { panelContentTransition(motion, resize, depth) },
        label = label,
    ) { page ->
        if (motion != RevoMotion.Off || page == targetState) content(page)
    }
}

/** Use a directional transition only when the two pages have different navigation depths. */
private fun <T> AnimatedContentTransitionScope<T>.panelContentTransition(
    motion: RevoMotion,
    resize: Boolean,
    depth: (T) -> Int,
): ContentTransform {
    if (motion == RevoMotion.Off) return (EnterTransition.None togetherWith ExitTransition.None).using(null)
    val change = depth(targetState).compareTo(depth(initialState))
    val direction = if (change > 0) SlideDirection.Start else SlideDirection.End
    val enter = fadeIn(motion.effects(125))
    val exit = fadeOut(motion.effects(95))
    val transform = if (change == 0) {
        enter togetherWith exit
    } else {
        val arrive = slideIntoContainer(direction, motion.spatial(235)) { it / 14 }
        val depart = slideOutOfContainer(direction, motion.spatial(205)) { it / 14 }
        (enter + arrive) togetherWith (exit + depart)
    }
    return transform.using(if (resize) SizeTransform(clip = false) { _, _ -> motion.spatial(265) } else null)
}
