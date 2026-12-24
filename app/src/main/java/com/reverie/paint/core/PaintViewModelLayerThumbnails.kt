/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap
import android.os.Looper
import androidx.core.graphics.createBitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun PaintViewModel.thumbFor(layer: PaintViewModel.LayerUiState): Bitmap? =
    layerThumbnails[layer.id]?.takeUnless { it.isRecycled }

/** 图层缩略图现在是否真的看得见: 完整图层面板, 或常驻的快捷图层小窗。
 *  刷新门控用它而不是只用 layerPanelOpen —— 小窗开着时同样需要缩略图。 */
internal val PaintViewModel.layerThumbsVisible: Boolean
    get() = layerPanelOpen || quickLayerWindowOpen || layerSelectPopupVisible

internal fun PaintViewModel.clearLayerThumbs(evicted: Boolean = false) {
    if (Looper.myLooper() == mainHandler.looper) layerThumbnails.clear(evicted)
    else mainHandler.post { layerThumbnails.clear(evicted) }
}

private const val THUMB_REFRESH_DEBOUNCE_MS = 1_000L

/** 引擎忙时的延后轮询间隔与轮询次数上限 (最多等 3 秒) */
private const val THUMB_DEFER_POLL_MS = 200L

private const val THUMB_DEFER_MAX_TICKS = 15

/** (Re)generate layer thumbnails on the render thread. Debounced; triggers
 *  inside the window keep postponing the refresh until the user pauses. */
internal fun PaintViewModel.refreshLayerThumbs(
    force: Boolean = false,
    onlyLayerIds: Set<Long>? = null,
) {
    if (Looper.myLooper() != mainHandler.looper) {
        mainHandler.post { refreshLayerThumbs(force, onlyLayerIds) }
        return
    }
    // 门控必须用 layerThumbsVisible (面板 dock 或快捷图层小窗任一可见),
    // 否则打开工程后只有小窗开着时缩略图不刷新 -> 小窗空白 (见 7705b483)。
    if (!force && !layerThumbsVisible) {
        return
    }
    val state = layerThumbnails
    state.enqueue(onlyLayerIds)
    if (state.refreshing) {
        state.pending = true
        return
    }
    if (!force && engineBusy()) {
        state.deferred = viewModelScope.launch {
            for (tick in 1..THUMB_DEFER_MAX_TICKS) {
                delay(THUMB_DEFER_POLL_MS)
                if (!layerThumbsVisible) return@launch
                if (!engineBusy()) break
            }
            doRefreshLayerThumbs()
        }
    } else if (!force && System.nanoTime() - state.lastRefreshNs < THUMB_REFRESH_DEBOUNCE_MS * 1_000_000L) {
        state.deferred = viewModelScope.launch {
            delay(THUMB_REFRESH_DEBOUNCE_MS)
            if (layerThumbsVisible) doRefreshLayerThumbs()
        }
    } else {
        doRefreshLayerThumbs()
    }
}

private fun PaintViewModel.doRefreshLayerThumbs() {
    val state = layerThumbnails
    state.refreshing = true
    state.lastRefreshNs = System.nanoTime()
    val request = state.generation
    val onlyLayerIds = state.consume()
    runCore(render = false, after = {
        if (request == state.generation) {
            state.refreshing = false
            if (state.pending) {
                state.pending = false
                if (layerThumbsVisible) doRefreshLayerThumbs()
            }
        }
    }) {
        try {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val n = ReverieCoreBridge.layerCount()
            val activeIds = if (onlyLayerIds == null) HashSet<Long>() else null
            var rendered = 0
            for (i in 0 until n) {
                val id = ReverieCoreBridge.layerId(i)
                if (onlyLayerIds != null && id !in onlyLayerIds) continue
                // 每次渲染都用新位图，避免写入 UI 正在使用的缓冲区。
                val bmp = createBitmap(56, 56)
                if (ReverieCoreBridge.renderLayerThumb(i, bmp)) {
                    rendered++
                    activeIds?.add(id)
                    mainHandler.post { state.publish(request, id, bmp) }
                } else {
                    bmp.recycle()
                }
            }
            if (activeIds != null) mainHandler.post { state.retain(request, activeIds) }
            PerfTrace.event(
                "layerThumbs",
                "layers" to n.toLong(),
                "rendered" to rendered.toLong(),
                "ms" to (android.os.SystemClock.elapsedRealtime() - t0),
            )
        } catch (t: Throwable) {
            android.util.Log.e("PaintViewModel", "doRefreshLayerThumbs error", t)
        }
    }
}
