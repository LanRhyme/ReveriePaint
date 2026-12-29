// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

internal class GalleryNotice(val label: StringResource, vararg val args: Any) {
    suspend fun text() = getString(label, *args)
}

@Stable
internal class GalleryDrag(val parent: String, val targets: GalleryDropTargets) {
    val folders = mutableMapOf<String, Rect>()
    val cards = mutableMapOf<String, Rect>()
    // Only exposed while the matching card dispatches a pointer release to its click handlers.
    var release: Pair<String, Offset>? = null
    var origin = Offset.Zero
    var header: Rect? = null
    var source by mutableStateOf<HomeArtwork?>(null)
        private set
    var position by mutableStateOf(Offset.Zero)
        private set

    fun move(item: HomeArtwork, point: Offset, exit: Boolean) {
        source = item
        position = point
        targets.hover(point, item.key, parent.isNotEmpty() && exit, folders, cards)
    }

    fun cancel() {
        targets.clear()
        source = null
    }

    fun finish(index: GalleryFolders, keys: Set<String>, suggested: String): GalleryNotice? {
        val item = source?.key ?: return null
        val folder = targets.folder
        val other = targets.artwork
        val failure = GalleryNotice(Res.string.gallery_move_failed)
        try {
            if (parent != index.current || item !in keys) return null
            return when {
                targets.leaving -> {
                    if (index.move(setOf(item), parent.substringBeforeLast('/', ""))) {
                        GalleryNotice(Res.string.gallery_toast_moved_out, 1)
                    } else failure
                }
                folder != null && folder in folders -> {
                    if (index.move(setOf(item), folder)) {
                        GalleryNotice(Res.string.gallery_toast_moved_to_stack, 1, folder.substringAfterLast('/'))
                    } else failure
                }
                targets.ready && other != null && other in keys -> {
                    if (index.create(suggested, setOf(item, other)) == null) {
                        GalleryNotice(Res.string.gallery_toast_stack_merged, suggested)
                    } else failure
                }
                else -> null
            }
        } finally {
            cancel()
        }
    }
}

/** Reserve the press before child click handlers see it. A modified drag never moves an artwork. */
private suspend fun AwaitPointerEventScope.modifiedClick(down: PointerInputChange): Boolean {
    down.consume()
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.singleOrNull() ?: return false
        if (change.id != down.id || change.isConsumed ||
            (change.position - down.position).getDistance() > viewConfiguration.touchSlop
        ) return false
        change.consume()
        if (!change.pressed) return event.type == PointerEventType.Release
    }
}

@Stable
internal class GalleryCardPress {
    val interaction = MutableInteractionSource()
    var thumbnail: LayoutCoordinates? = null
    var lifted by mutableStateOf(false)
}

// Sibling tiles see only their own pointers. Cancel at the grid before either can mistake a
// two-finger gesture across different artworks for an independent tap, hold or drop.
internal fun Modifier.gallerySingleTouch(selecting: Boolean): Modifier = if (selecting) this else pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
            if (changes.size > 1) {
                changes.forEach { if (it.type == PointerType.Touch || it.type == PointerType.Stylus) it.consume() }
            }
        }
    }
}

/** Reserve thumbnail taps from combinedClickable, but leave movement to the grid until the hold. */
private suspend fun AwaitPointerEventScope.awaitThumbnailLift(
    down: PointerInputChange,
    onTap: (Offset) -> Unit,
): Offset? {
    down.consume()
    var position = down.position
    val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.singleOrNull() ?: break
            if (change.id != down.id || change.isConsumed || event.type == PointerEventType.Scroll ||
                event.buttons.isSecondaryPressed ||
                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            ) break
            position = change.position
            if (!change.pressed) {
                if (event.type == PointerEventType.Release) {
                    change.consume()
                    onTap(position)
                }
                break
            }
            awaitPointerEvent(PointerEventPass.Final)
            if (change.isConsumed) break
        }
        true
    }
    return if (ended == null) position else null
}

/** Mouse drags immediately. Touch and pen lift an artwork first, except during swipe selection. */
@Composable
internal fun Modifier.galleryDragItem(
    drag: GalleryDrag, entry: GalleryEntry, enabled: Boolean,
    selecting: Boolean, selected: Boolean,
    press: GalleryCardPress, onTap: (Offset) -> Unit, onHold: (() -> Unit)?,
    onModifiedClick: ((range: Boolean, additive: Boolean) -> Unit)?,
    onSwipe: (String, Boolean) -> Unit, onDrop: () -> Unit,
): Modifier {
    val folder = entry.folder
    val key = entry.artwork.key
    val selectedNow by rememberUpdatedState(selected)
    val tapAt by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val haptic = LocalHapticFeedback.current
    val select by rememberUpdatedState(onModifiedClick)
    val swipe by rememberUpdatedState(onSwipe)
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val drop by rememberUpdatedState(onDrop)
    val item by rememberUpdatedState(entry.artwork)
    DisposableEffect(drag, key) {
        onDispose {
            drag.cards.remove(key)
            if (folder != null) drag.folders.remove(folder)
            if (drag.source?.key == key) drag.cancel()
        }
    }
    val card = onGloballyPositioned {
        coords = it
        val bounds = it.boundsInRoot()
        drag.cards[key] = bounds
        if (folder != null) drag.folders[folder] = bounds
    }
    if (!enabled) return card
    return card.pointerInput(drag, key, selecting) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
            if (down.type == PointerType.Mouse) {
                if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val modifiers = currentEvent.keyboardModifiers
                val additive = modifiers.isCtrlPressed || modifiers.isMetaPressed
                val range = modifiers.isShiftPressed
                if (select != null && (additive || range)) {
                    if (modifiedClick(down)) select?.invoke(range, additive)
                    return@awaitEachGesture
                }
            } else if (down.type != PointerType.Touch && down.type != PointerType.Stylus) {
                return@awaitEachGesture
            }
            if (folder != null && !selecting) return@awaitEachGesture
            val touch = down.type != PointerType.Mouse && !selecting
            val thumbnail = if (touch) {
                val point = coords?.takeIf { it.isAttached }?.localToRoot(down.position) ?: return@awaitEachGesture
                press.thumbnail?.takeIf { it.isAttached }?.boundsInRoot()?.contains(point) == true
            } else false
            val interaction = if (thumbnail) PressInteraction.Press(down.position) else null
            val add = !selectedNow
            var tap = !selecting
            var active = false
            var released = false
            try {
                val start = if (interaction != null) {
                    press.interaction.tryEmit(interaction)
                    val liftedAt = awaitThumbnailLift(down) { position ->
                        val point = coords?.takeIf { it.isAttached }?.localToRoot(position)
                        if (point != null && drag.cards[key]?.contains(point) == true) {
                            released = true
                            tapAt(point)
                        }
                    } ?: return@awaitEachGesture
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    press.lifted = true
                    liftedAt
                } else down.position
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                    if (change.isConsumed || (active && !selecting && drag.source == null)) break
                    if (thumbnail) {
                        if (event.type == PointerEventType.Scroll || event.buttons.isSecondaryPressed) break
                        change.consume()
                        if (!change.pressed) {
                            if (event.type != PointerEventType.Release) break
                            released = true
                            if (!active) {
                                hold?.invoke()
                                break
                            }
                        }
                    }
                    if (!active) {
                        val moved = (change.position - start).getDistance() >= viewConfiguration.touchSlop
                        if (event.type == PointerEventType.Scroll || event.buttons.isSecondaryPressed) tap = false
                        if (!change.pressed) {
                            if (tap && !moved && event.type == PointerEventType.Release &&
                                change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                            ) {
                                val point = coords?.takeIf { it.isAttached }?.localToRoot(change.position) ?: break
                                if (drag.cards[key]?.contains(point) != true) break
                                // combinedClickable decides whether to open in Main. Clear even on cancellation,
                                // so a subsequent key, menu or accessibility click cannot inherit the pointer.
                                drag.release = key to point
                                awaitPointerEvent(PointerEventPass.Final)
                            }
                            break
                        }
                        if (!moved) continue
                        if (touch && !thumbnail) break
                        active = true
                        if (selecting) swipe(key, add)
                    }
                    val point = coords?.takeIf { it.isAttached }?.localToRoot(change.position) ?: break
                    if (selecting) {
                        change.consume()
                        galleryCardAt(point, drag.cards)?.let { swipe(it, add) }
                        if (!change.pressed) break
                        continue
                    }
                    val exit = drag.header?.inflate(24.dp.toPx())?.contains(point) == true ||
                        point.y - drag.origin.y in 0f..88.dp.toPx()
                    drag.move(item, point, exit)
                    change.consume()
                    if (!change.pressed) {
                        if (event.type == PointerEventType.Release) drop()
                        break
                    }
                }
            } finally {
                if (interaction != null) {
                    press.lifted = false
                    press.interaction.tryEmit(
                        if (released) PressInteraction.Release(interaction) else PressInteraction.Cancel(interaction),
                    )
                }
                if (drag.release?.first == key) drag.release = null
                if (active && !selecting) drag.cancel()
            }
        }
    }
}
