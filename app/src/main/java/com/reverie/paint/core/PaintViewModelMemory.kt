/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.os.Debug
import android.system.Os
import android.system.OsConstants
import com.reverie.paint.R
import com.reverie.paint.model.FrameCachePolicy
import com.reverie.paint.model.RuntimeMemoryPolicy
import com.reverie.paint.model.RuntimeMemorySnapshot
import java.io.File

/**
 * 移动端内存策略 (部分对应 Plan.md 优化思路 4)。
 *
 * 做法:
 *  1. 缓存按**内存预算**而非固定条目数管理, 淘汰时丢"最不可能马上用到"的那一份
 *     (它用在页面/PDF 缓存上, 这里用在动画回放的帧 RAM 缓存上);
 *  2. 响应系统的内存压力回调, 在**还没到 OOM 之前**主动释放可重建的缓存
 *     (它用 `releaseFocusCachesBelowThreshold`, 这里用 [ComponentCallbacks2])。
 *
 * 缓存释放只碰"随时可以重建"的东西: 回放帧缓存、图层缩略图。文档像素 (真身在
 * C++ 的 KisPaintDevice) 一律不动。
 */

internal fun PaintViewModel.maxHeapBytes(): Long {
    val cached = cachedMaxHeapBytes
    if (cached > 0L) return cached
    val bytes =
        runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.memoryClass.toLong() * 1024L * 1024L
        }.getOrDefault(0L)
    if (bytes > 0L) cachedMaxHeapBytes = bytes
    return bytes
}

/** 回放帧 RAM 缓存的字节预算 */
internal fun PaintViewModel.playbackCacheBudgetBytes(): Long =
    FrameCachePolicy.budgetBytes(maxHeapBytes())

/** Render thread only. Published frames can outlive eviction in an HWUI display list. */
internal fun PaintViewModel.trimPlaybackRamCache(keepFrame: Int) {
    val cache = anim.playbackRamCache
    val evict = FrameCachePolicy.framesToEvict(cache, playbackCacheBudgetBytes(), keepFrame) {
        it.allocationByteCount.toLong()
    }
    for (frame in evict) cache.remove(frame)
}

private fun PaintViewModel.trimDisplayCaches(aggressive: Boolean) {
    val inUse = (referenceWindowOpen && referenceActiveTab == 1) ||
        liquifyPresentation.isPending(liquifyPresentationGesture)
    val dropSnapshot = !inUse && displayTiles.hasSnapshots && displayTiles.published != null
    displayTiles.trimMemory(aggressive, if (inUse) displayBitmap else null)
    if (dropSnapshot) displayBitmap = null
}

/** Memory callbacks and allocation retries may arrive on different threads. */
internal fun PaintViewModel.releaseReclaimableCaches(aggressive: Boolean) {
    if (aggressive) clearLayerThumbs(evicted = true)
    BrushThumbCache.trim(aggressive)
    BrushStrokePreviewCache.trim(aggressive)
    BrushThumbCache.trimAllUiCaches(aggressive)
    anim.prefetchGen.incrementAndGet()
    val rh = renderHandler ?: return
    val onRenderThread = Looper.myLooper() == rh.looper
    // An allocation retry on this thread needs room immediately. Defer tile and
    // native cleanup until the current render has finished using its scratch buffers.
    if (onRenderThread) anim.playbackRamCache.clear()
    rh.post {
        if (!onRenderThread) anim.playbackRamCache.clear()
        trimDisplayCaches(aggressive)
        runCatching { ReverieCoreBridge.trimNativeMemory(aggressive) }
    }
}

private fun PaintViewModel.collectProcessAndSystemSnapshot(
    nativeStats: LongArray?,
    canClearHistory: Boolean,
    playbackCacheBytes: Long = 0L,
): RuntimeMemorySnapshot {
    var availMem = 0L
    var totalMem = 0L
    var lowMem = false
    if (isAppContextReady()) {
        runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                availMem = mi.availMem
                totalMem = mi.totalMem
                lowMem = mi.lowMemory
            }
        }
    }
    val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(4096L)
    var appRss = runCatching {
        RuntimeMemoryPolicy.parseStatmRssBytes(File("/proc/self/statm").readText(), pageSize)
    }.getOrDefault(0L)
    if (appRss <= 0L) {
        val rt = Runtime.getRuntime()
        val javaUsed = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val nativeUsed = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrDefault(0L)
        appRss = javaUsed + nativeUsed
    }
    return RuntimeMemorySnapshot(
        appRssBytes = appRss,
        sysAvailBytes = availMem,
        sysTotalBytes = totalMem,
        sysLowMemory = lowMem,
        kritaTotalBytes = nativeStats?.getOrNull(0) ?: 0L,
        kritaRealBytes = nativeStats?.getOrNull(1) ?: 0L,
        kritaHistoryBytes = nativeStats?.getOrNull(2) ?: 0L,
        kritaPoolBytes = nativeStats?.getOrNull(3) ?: 0L,
        kritaSwapBytes = nativeStats?.getOrNull(4) ?: 0L,
        kritaTilesInMemory = nativeStats?.getOrNull(5) ?: 0L,
        canClearHistory = canClearHistory,
        playbackCacheBytes = playbackCacheBytes,
    )
}

private fun PaintViewModel.collectRuntimeMemorySnapshot(): RuntimeMemorySnapshot {
    val stats = runCatching { ReverieCoreBridge.nativeMemoryStats() }.getOrNull()
    val history = runCatching { ReverieCoreBridge.canUndo() || ReverieCoreBridge.canRedo() }.getOrDefault(false)
    val playbackBytes = anim.playbackRamCache.values.sumOf { it.allocationByteCount.toLong() }
    return collectProcessAndSystemSnapshot(stats, history, playbackBytes)
}

internal fun PaintViewModel.refreshRuntimeMemorySnapshot(onResult: (RuntimeMemorySnapshot) -> Unit) {
    val posted = renderHandler?.post {
        val snapshot = collectRuntimeMemorySnapshot()
        mainHandler.post { onResult(snapshot) }
    }
    if (posted != true) onResult(collectProcessAndSystemSnapshot(null, false))
}

/** Measure before dropping any cache, then sample again behind the queued render-thread trim. */
internal fun PaintViewModel.manualReleaseCaches(
    onDone: (before: RuntimeMemorySnapshot, after: RuntimeMemorySnapshot) -> Unit,
) {
    refreshRuntimeMemorySnapshot { before ->
        releaseReclaimableCaches(aggressive = true)
        realInkSink?.trimMemory()
        com.reverie.paint.core.plugin.ModelSessionCache.evictIdle()
        refreshRuntimeMemorySnapshot { after -> onDone(before, after) }
    }
}

/** 用户二次确认「清空历史记录」: 释放撤销/重做栈占据的大量历史瓦片，不改动当前画布像素。 */
internal fun PaintViewModel.manualClearUndoHistory(
    onDone: (after: RuntimeMemorySnapshot?) -> Unit,
) {
    if (isHistoryBlockedByTransform) {
        onDone(null)
        return
    }
    val afterHolder = arrayOfNulls<RuntimeMemorySnapshot>(1)
    val session = historySession
    session.hide()
    runCore(render = false, after = {
        val result = afterHolder[0]?.takeIf { historySession === session }
        if (result != null && !session.busy) resetHistorySession()
        onDone(result)
    }) {
        if (historySession !== session || isHistoryBlockedByTransform) return@runCore
        ReverieCoreBridge.clearUndoHistory()
        trimDisplayCaches(aggressive = true)
        runCatching { ReverieCoreBridge.trimNativeMemory(true) }
        afterHolder[0] = collectRuntimeMemorySnapshot()
    }
}

/** 把内存压力回调挂到 application context 上 (幂等) */
internal fun PaintViewModel.registerMemoryPressureCallbacks() {
    if (memoryCallbacks != null) return
    val ctx = if (isAppContextReady()) appContext else return
    val cb =
        object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                // RUNNING_LOW 以下就开始丢缓存: 等到 OOM 再丢, 用户损失的是
                // 正在播放的动画进度甚至进程本身
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    val critical = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                        level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
                    releaseReclaimableCaches(aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                    // 主线程安全: trim 锁内只摘空闲条目, 会话 close 走后台单线程;
                    // 会话创建也已移出缓存锁, 主线程不会再排队等一次秒级 createSession
                    com.reverie.paint.core.plugin.ModelSessionCache.trim(level)
                    realInkSink?.trimMemory()
                    if (critical) {
                        triggerLowMemoryWarningIfNeeded()
                    }
                }
            }

            override fun onLowMemory() {
                releaseReclaimableCaches(aggressive = true)
                // ONNX 会话: 锁内只摘条目, 真正的 close 交后台线程, 主线程不等
                com.reverie.paint.core.plugin.ModelSessionCache.evictIdle()
                realInkSink?.trimMemory()
                triggerLowMemoryWarningIfNeeded()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
    ctx.registerComponentCallbacks(cb)
    memoryCallbacks = cb
}

/** 解绑内存压力回调 (VM 销毁时调用, 避免 application 持有已销毁的 VM) */
internal fun PaintViewModel.unregisterMemoryPressureCallbacks() {
    val cb = memoryCallbacks ?: return
    memoryCallbacks = null
    if (isAppContextReady()) {
        runCatching { appContext.unregisterComponentCallbacks(cb) }
    }
}

/** 当前设备可用内存或 Native 堆是否偏紧（用于保存前主动腾挪缓存） */
internal fun PaintViewModel.isMemoryTight(): Boolean {
    if (!isAppContextReady()) return false
    return try {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val nativeHeap = try { Debug.getNativeHeapAllocatedSize() } catch (_: Throwable) { 0L }
        val tightAvail = mi.lowMemory || (mi.availMem in 1L until 512L * 1024 * 1024)
        val tightNative = (mi.totalMem > 0L && nativeHeap * 100L >= mi.totalMem * 22L) ||
            nativeHeap >= 1536L * 1024 * 1024
        tightAvail || tightNative
    } catch (_: Throwable) {
        false
    }
}

/** 严重低内存告警时提示用户（每个绘画会话限弹一次，避免打断作画） */
internal fun PaintViewModel.triggerLowMemoryWarningIfNeeded() {
    mainHandler.post {
        if (currentPage == Page.PAINTING && !lowMemoryWarnedInSession && !isBlockingLoading && !showLowMemoryDialog) {
            lowMemoryWarnedInSession = true
            lowMemoryMessage = getString(R.string.dialog_low_memory_desc)
            showLowMemoryDialog = true
            Breadcrumbs.record("Memory", "Low memory warning dialog triggered on PAINTING")
        }
    }
}

/** 用户在低内存弹窗点击「释放缓存并保存」 */
internal fun PaintViewModel.releaseCachesAndSave() {
    showLowMemoryDialog = false
    releaseReclaimableCaches(aggressive = true)
    realInkSink?.trimMemory()
    val name = docName.ifBlank {
        getString(R.string.project_default_name).ifBlank { "Untitled Artwork" }
    }
    saveProject(name)
}
