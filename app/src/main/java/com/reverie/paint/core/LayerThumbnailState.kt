/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.Job

/** 主线程持有。原生节点 ID 在移动、改名后不变，但可能在下一份文档中复用。 */
internal class LayerThumbnailState<T : Any> {
    private val images = mutableStateMapOf<Long, T>()
    private var pendingIds: MutableSet<Long>? = null
    private var refreshAll = false
    var evicted = false
        private set
    var generation = 0L
        private set
    var deferred: Job? = null
    var lastRefreshNs = 0L
    var refreshing = false
    var pending = false

    operator fun get(id: Long): T? = images[id]

    fun publish(request: Long, id: Long, image: T) {
        if (generation == request) images[id] = image
    }

    fun retain(request: Long, activeIds: Set<Long>) {
        if (generation == request) images.keys.retainAll(activeIds)
    }

    fun enqueue(ids: Set<Long>?) {
        deferred?.cancel()
        deferred = null
        if (evicted || ids == null) {
            refreshAll = true
            pendingIds = null
        } else if (!refreshAll) {
            val targets = pendingIds ?: mutableSetOf<Long>().also { pendingIds = it }
            targets.addAll(ids)
        }
    }

    /** null 代表全量刷新。只有真正开始渲染时才取走合并后的请求。 */
    fun consume(): Set<Long>? {
        evicted = false
        val ids = pendingIds
        pendingIds = null
        refreshAll = false
        return ids
    }

    fun clear(evicted: Boolean = false) {
        this.evicted = evicted
        generation++
        deferred?.cancel()
        deferred = null
        images.clear()
        pendingIds = null
        refreshAll = false
        refreshing = false
        pending = false
        lastRefreshNs = 0L
    }
}
