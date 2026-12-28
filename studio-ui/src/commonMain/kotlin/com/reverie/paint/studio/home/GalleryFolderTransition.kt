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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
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
    !to.isNullOrEmpty() && from?.startsWith("$to/") != true

/** The root and the folder retain separate grids while opening or closing from the clicked tile. */
@Composable
fun <T> GalleryFolderTransition(
    page: T,
    origin: TransformOrigin,
    path: (T) -> String?,
    content: @Composable (T) -> Unit,
) {
    val motion = RevoTheme.motion
    AnimatedContent(
        targetState = page,
        contentKey = path,
        transitionSpec = {
            if (motion == RevoMotion.Off) {
                EnterTransition.None togetherWith ExitTransition.None
            } else if (openingFolder(path(initialState), path(targetState))) {
                (
                    fadeIn(motion.exitTween(240)) +
                        scaleIn(motion.springSpec(dampingRatio = .78f, stiffness = 360f), .56f, origin)
                ).togetherWith(
                    fadeOut(motion.exitTween(160)) + scaleOut(motion.exitTween(200), 1.10f),
                )
            } else {
                (fadeIn(motion.exitTween(240)) + scaleIn(motion.exitTween(220), 1.08f)).togetherWith(
                    fadeOut(motion.exitTween(160)) +
                        scaleOut(motion.springSpec(dampingRatio = .84f, stiffness = 420f), .56f, origin),
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
        label = "FolderTransition",
    ) { frame ->
        // The shrinking page can extend past its replacement. It must not accept clicks or drag gestures.
        val active = path(frame) == path(page)
        val input = if (active) Modifier else Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
        Box(Modifier.fillMaxSize().then(input)) { content(frame) }
    }
}
