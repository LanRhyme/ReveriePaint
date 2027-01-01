// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import com.reverie.paint.studio.pageInput
import top.reverienook.revo.ui.*

fun galleryFolderOrigin(
    bounds: Rect?,
    width: Float,
    height: Float,
    offset: Offset = Offset.Zero,
): TransformOrigin {
    val center = (bounds?.center ?: return TransformOrigin.Center) - offset
    return TransformOrigin(
        (center.x / width.coerceAtLeast(1f)).coerceIn(.08f, .92f),
        (center.y / height.coerceAtLeast(1f)).coerceIn(.08f, .92f),
    )
}

internal fun openingFolder(from: String?, to: String?): Boolean =
    !to.isNullOrEmpty() && from != to && from?.startsWith("$to/") != true

/** The root and the folder retain separate grids while opening or closing from the clicked tile. */
@Composable
fun <T> GalleryFolderTransition(
    page: T,
    origin: TransformOrigin,
    path: (T) -> String?,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) = GalleryPages(page, origin, path, modifier) { frame, _ -> content(frame) }

/** Suspend input while the requested directory and the published listing disagree. */
@Composable
fun <T> GalleryPages(
    page: T,
    origin: TransformOrigin,
    path: (T) -> String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RevoFlightScope.(T, changing: Boolean) -> Unit,
) {
    val motion = RevoTheme.motion
    RevoFlightHost(modifier.fillMaxSize()) {
        val flights = this
        AnimatedContent(
            targetState = page,
            contentKey = path,
            transitionSpec = {
                if (motion == RevoMotion.Off) {
                    (EnterTransition.None togetherWith ExitTransition.None).using(null)
                } else {
                    val opening = openingFolder(path(initialState), path(targetState))
                    val enter = fadeIn(motion.effects(170)) + if (opening) {
                        scaleIn(motion.spatial(315), initialScale = .82f, transformOrigin = origin)
                    } else {
                        scaleIn(motion.spatial(270), initialScale = 1.04f)
                    }
                    val exit = fadeOut(motion.effects(140)) + if (opening) {
                        scaleOut(motion.spatial(225), targetScale = 1.04f)
                    } else {
                        scaleOut(motion.spatial(265), targetScale = .82f, transformOrigin = origin)
                    }
                    (enter togetherWith exit).using(null)
                }
            },
            modifier = Modifier.fillMaxSize(),
            label = "FolderTransition",
        ) { frame ->
            val current = path(frame) == path(page)
            if (current || motion != RevoMotion.Off) {
                val changing = transition.currentState != transition.targetState
                Box(Modifier.fillMaxSize().pageInput(enabled && current)) {
                    flights.content(frame, changing)
                }
            }
        }
    }
}

fun galleryBarEnter(motion: RevoMotion): EnterTransition =
    if (motion == RevoMotion.Off) EnterTransition.None else
        slideInVertically(motion.springSpec(dampingRatio = .80f, stiffness = 420f)) { it / 2 } +
            scaleIn(motion.springSpec(dampingRatio = .82f, stiffness = 420f), initialScale = .94f) +
            fadeIn(motion.exitTween(200))

fun galleryBarExit(motion: RevoMotion): ExitTransition =
    if (motion == RevoMotion.Off) ExitTransition.None else
        slideOutVertically(motion.exitTween(160)) { it / 2 } +
            scaleOut(motion.exitTween(150), targetScale = .94f) + fadeOut(motion.exitTween(140))

/** Desktop hosts the navigation and selection bars on opposite sides of the glass backdrop. */
@Composable
fun GalleryBarVisibility(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val motion = RevoTheme.motion
    AnimatedVisibility(visible, modifier, enter = galleryBarEnter(motion), exit = galleryBarExit(motion)) {
        Box(Modifier.pageInput(visible)) { content() }
    }
}
