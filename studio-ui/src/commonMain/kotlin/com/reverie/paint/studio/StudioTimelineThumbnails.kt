// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource

/** A blank key has no non-transparent pixels. Missing previews are never treated as proof of an empty drawing. */
data class TimelineThumbnail(val image: ImageBitmap?, val blank: Boolean)

typealias TimelineThumbnailRequest =
    (layerId: Long, time: Int, deliver: (TimelineThumbnail?) -> Unit) -> Unit

internal data class ThumbnailKey(val layerId: Long, val time: Int)

/**
 * One engine read at a time, limited to cells with active observers. Each revision owns its own cache.
 * A slow reply can populate the LRU after scrolling, but never a different cell or project.
 */
internal class TimelineThumbnailCache(
    private val load: TimelineThumbnailRequest, private val capacity: Int = 128,
) {
    init { require(capacity > 0) }

    private val ready = linkedMapOf<ThumbnailKey, TimelineThumbnail>()
    private val waiting = linkedMapOf<ThumbnailKey, MutableSet<(TimelineThumbnail?) -> Unit>>()
    private var active: Any? = null
    private var pumping = false
    private var closed = false

    fun peek(key: ThumbnailKey) = ready[key]

    fun watch(key: ThumbnailKey, deliver: (TimelineThumbnail?) -> Unit): () -> Unit {
        if (closed) return {}
        val cached = ready.remove(key)
        if (cached != null) {
            ready[key] = cached
            deliver(cached)
            return {}
        }
        val listeners = waiting.getOrPut(key) { mutableSetOf() }
        listeners.add(deliver)
        pump()
        return {
            listeners.remove(deliver)
            if (listeners.isEmpty() && waiting[key] === listeners) waiting.remove(key)
        }
    }

    private fun pump() {
        if (pumping) return
        pumping = true
        try {
            // A synchronous cache hit from the host must not recurse through all visible keys.
            while (!closed && active == null && waiting.isNotEmpty()) {
                val key = waiting.keys.first()
                val ticket = Any()
                active = ticket
                load(key.layerId, key.time) { value ->
                    if (active === ticket) {
                        active = null
                        if (value != null) {
                            if (ready.size >= capacity) ready.remove(ready.keys.first())
                            ready[key] = value
                        }
                        waiting.remove(key)?.toList()?.forEach { it(value) }
                        pump()
                    }
                }
            }
        } finally {
            pumping = false
        }
    }

    fun close() {
        active = null
        closed = true
        waiting.clear()
        ready.clear()
    }
}

@Composable
internal fun rememberTimelineThumbnails(animation: StudioAnimationState): TimelineThumbnailCache? {
    val load = animation.onThumbnail
    if (load == null || !animation.showThumbnails) return null
    val cache = remember(load, animation.thumbnailRevision) { TimelineThumbnailCache(load) }
    DisposableEffect(cache) { onDispose(cache::close) }
    return cache
}

@Composable
internal fun frameThumbnail(
    cache: TimelineThumbnailCache?, layerId: Long, time: Int, paused: Boolean,
): TimelineThumbnail? {
    if (cache == null) return null
    val key = remember(layerId, time) { ThumbnailKey(layerId, time) }
    var thumbnail by remember(cache, key) { mutableStateOf(cache.peek(key)) }
    if (!paused) DisposableEffect(cache, key) {
        val detach = cache.watch(key) { thumbnail = it }
        onDispose(detach)
    }
    return thumbnail
}

/** A hollow key marks a known blank, a solid key stays visible when offline or thumbnails are disabled. */
@Composable
internal fun TimelineDrawing(thumbnail: TimelineThumbnail?, tint: Color, modifier: Modifier) {
    when {
        thumbnail?.blank == true -> {
            val label = stringResource(Res.string.timeline_blank_key)
            Box(Modifier.size(11.dp).border(2.dp, tint, CircleShape).semantics { stateDescription = label })
        }
        thumbnail?.image != null -> Image(
            thumbnail.image, null, modifier.background(rememberChecker()), contentScale = ContentScale.Fit,
        )
        else -> Box(Modifier.size(11.dp).background(tint, CircleShape))
    }
}
