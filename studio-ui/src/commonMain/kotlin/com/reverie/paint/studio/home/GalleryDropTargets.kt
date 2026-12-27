// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.delay

internal const val GALLERY_MERGE_MILLIS = 400

fun galleryCardAt(point: Offset, bounds: Map<String, Rect>, exclude: String? = null): String? =
    bounds.entries.firstOrNull { it.key != exclude && point in it.value }?.key

/** All hit rectangles and the pointer use root coordinates, independent of card lift/scale. */
@Stable
class GalleryDropTargets internal constructor() {
    var leaving by mutableStateOf(false)
        private set
    var folder by mutableStateOf<String?>(null)
        private set
    var artwork by mutableStateOf<String?>(null)
        private set
    var ready by mutableStateOf(false)
        private set

    fun hover(
        point: Offset, source: String, exit: Boolean, folders: Map<String, Rect>, artworks: Map<String, Rect>,
    ) {
        leaving = exit
        folder = if (exit) null else galleryCardAt(point, folders)
        val candidate = if (exit || folder != null) null else galleryCardAt(point, artworks, source)
        if (candidate != artwork) {
            artwork = candidate
            ready = false
        }
    }

    internal fun arm(key: String): Boolean {
        if (key != artwork) return false
        ready = true
        return true
    }

    fun clear() {
        leaving = false
        folder = null
        artwork = null
        ready = false
    }
}

@Composable
fun rememberGalleryDropTargets(): GalleryDropTargets {
    val targets = remember { GalleryDropTargets() }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(targets.folder, targets.leaving) {
        if (targets.folder != null || targets.leaving) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val candidate = targets.artwork
    // A stationary pointer should complete the same dwell as a moving one.
    LaunchedEffect(candidate) {
        if (candidate != null) {
            delay(GALLERY_MERGE_MILLIS.toLong())
            if (targets.arm(candidate)) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    return targets
}
