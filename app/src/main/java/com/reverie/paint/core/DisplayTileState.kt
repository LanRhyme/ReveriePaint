/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.reverie.paint.model.DisplayTileGrid
import com.reverie.paint.model.InfiniteTileWindow
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * 一份已发布的显示瓦片网格: 几何与瓦片数组成对发布, onDraw 读到的两者必然属于同一份网格。
 *
 * 瓦片数组用 [AtomicReferenceArray]: 渲染线程 set 元素、UI 线程 onDraw get 元素, 每次 set 自带
 * volatile 语义 —— 普通数组的元素写在 ARM 上没有 happens-before 保证, onDraw 可能读到旧引用。
 */
internal class PublishedTiles(
    val grid: DisplayTileGrid,
    val tiles: AtomicReferenceArray<Bitmap?>,
    val window: InfiniteTileWindow? = null,
) {
    // grid 保持初始文档的坐标系，bufferGrid 才是本帧实际分配的瓦片范围。
    val bufferGrid = window?.grid ?: grid
    val windowFrame = if (window != null) InfiniteTileFrame(bufferGrid.tileCount) else null

    /**
     * 每张瓦片当前位图自换入以来有没有交给过 HWUI: [TILE_UNDRAWN] / [TILE_DRAWN] /
     * [TILE_WRITING] (渲染线程正在就地写)。没交给过的位图不在任何 DisplayList 里,
     * 渲染线程可以就地增量写, 省掉后备位图与整块拷贝 (运笔按住前缓冲时主画布不重绘, 最常见)。
     */
    val drawnByView = AtomicIntegerArray(bufferGrid.tileCount)

    /** UI 线程: 这张瓦片要交给 HWUI 了 (onDraw 画它之前调用)。 */
    fun markDrawn(idx: Int) {
        if (idx in 0 until drawnByView.length()) drawnByView.set(idx, TILE_DRAWN)
    }

    companion object {
        const val TILE_UNDRAWN = 0
        const val TILE_DRAWN = 1
        const val TILE_WRITING = 2
    }
}

/**
 * 无限画布的 JNI 在合成前先恢复更新区域的底色。只写后备位图，全部成功后一次提交，
 * 避免 onDraw 读到清空中的瓦片或混合撤销前后的两组像素。锁内只交换引用。
 */
internal class InfiniteTileFrame(count: Int) {
    val pending = arrayOfNulls<Bitmap>(count)
    val drawing = arrayOfNulls<Bitmap>(count)
    var background = 0
        private set

    /** 渲染线程调用。 */
    fun commit(target: PublishedTiles, state: DisplayTileState, color: Int) {
        synchronized(this) {
            for (i in pending.indices) {
                val next = pending[i] ?: continue
                val old = target.tiles.getAndSet(i, next)
                target.drawnByView.set(i, PublishedTiles.TILE_UNDRAWN)
                if (old != null && state.staging !== target) state.retireToCooling(old)
                pending[i] = null
            }
            background = color
        }
    }

    /** UI 线程调用，返回与本帧一致的底色。绘制完毕后释放 drawing 中的引用。 */
    fun capture(target: PublishedTiles): Int = synchronized(this) {
        for (i in drawing.indices) drawing[i] = target.tiles.get(i)
        background
    }
}

/**
 * 只在渲染线程复用。分屏或切换显示器后，池中位图可能带有不同的 density。
 * 必须显式指定像素矩形，按坐标绘制的重载会自动缩放旧笔迹，甚至留下未覆盖的后备像素。
 */
internal class DisplayTileCopier {
    private val canvas = Canvas()
    private val paint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val src = Rect()
    private val dst = Rect()

    private inline fun drawInto(target: Bitmap, draw: () -> Unit) {
        canvas.setBitmap(target)
        try {
            draw()
        } finally {
            canvas.setBitmap(null)
        }
    }

    /** 局部更新之前，整块复制，包括跨瓦片采样所需的边界。 */
    fun copy(source: Bitmap, target: Bitmap) = drawInto(target) {
        dst.set(0, 0, source.width, source.height)
        canvas.drawBitmap(source, null, dst, paint)
    }

    /** 拼接参考窗口和液化快照时只取逻辑区域，不包含相邻瓦片的边界。 */
    fun compose(grid: DisplayTileGrid, tiles: AtomicReferenceArray<Bitmap?>, target: Bitmap) = drawInto(target) {
        for (ty in 0 until grid.rows) {
            for (tx in 0 until grid.cols) {
                val tile = tiles.get(grid.tileIndex(tx, ty)) ?: continue
                if (tile.isRecycled) continue
                val x = grid.tileLeft(tx)
                val y = grid.tileTop(ty)
                dst.set(x, y, x + grid.tileWidth(tx), y + grid.tileHeight(ty))
                src.set(dst)
                src.offset(-grid.bufferLeft(tx), -grid.bufferTop(ty))
                canvas.drawBitmap(tile, src, dst, paint)
            }
        }
    }
}

/**
 * 512 显示瓦片网格的状态 (见 [PaintViewModel.doRenderTiles])。
 *
 * 线程分工:
 *  - 除 [requestDiscard] 外的一切写操作只在渲染线程 (reverie-render) 上发生;
 *  - UI 线程只读 [drawable] 返回的发布快照, 以及调用 [requestDiscard]。
 *
 * 双缓冲铁律在瓦片粒度上成立: 交给过 HWUI 的瓦片位图绝不会被就地重写。
 * 1. 写时复制 (COW): 一张瓦片要更新且已被 UI 线程标记为 TILE_DRAWN 时，渲染线程必须从后备池取新位图，
 *    写完后原子换进 tiles 数组;
 * 2. 3 级多帧冷却队列 (Stage 0 -> Stage 1 -> Stage 2 -> spareReady):
 *    Android HWUI 架构下 DisplayList 提交到 RenderThread 实际消费存在 2~3 帧时延。换下的旧位图
 *    必须在冷却阶段完整推移至少 2 帧，确认 HWUI 已释放纹理引用后，才允许进入 spareReady 复用；
 * 3. CAS 就地写例外: 仅当瓦片自换入以来从未被 onDraw 读取（保持 TILE_UNDRAWN，不存于任何 DisplayList）时，
 *    允许通过 CAS 原子抢占为 TILE_WRITING 并原地增量写入。
 */
internal class DisplayTileState {
    val windowTileBudget = InfiniteTileWindow.tileBudget(Runtime.getRuntime().maxMemory())
    @Volatile var requestedWindow: InfiniteTileWindow? = null
    var minimumSample = 1

    // 引擎可能在一次屏幕刷新间隔内提交多批次笔迹，不能把这些批次当作多个 HWUI 帧。
    @Volatile var windowDrawCount = 0
    private var lastCooledDraw = 0

    val copier by lazy(LazyThreadSafetyMode.NONE) { DisplayTileCopier() }

    /** 当前发布给 onDraw 的网格; null = 画布走整图路径 (或网格尚未建立)。 */
    @Volatile
    var published: PublishedTiles? = null
        private set

    /** 发布代际: 每次发布新网格 / 清空网格自增 (渲染线程写, 日志读; L-03 FbGeomLog)。 */
    @Volatile
    var generation = 0
        private set

    // 重建中的网格: 尺寸/文档变化时新网格先在这里填像素, 全部写完之后才在帧末发布 ——
    // 未填像素的新网格一旦被 onDraw 读到, 画面上就是"画布裂成几块"。只在渲染线程读写。
    var staging: PublishedTiles? = null
        private set

    // 换文档时 UI 线程要求"立刻别再画旧网格": UI 线程只自增 [discardRequested],
    // 真正的清理投递到渲染线程, 完成后由渲染线程把 [discardHandled] 追平。
    // 两者不等期间 onDraw 不画瓦片, 所以网格本身始终只被渲染线程修改。
    @Volatile
    private var discardRequested = 0

    @Volatile
    private var discardHandled = 0

    val spareReady = ArrayDeque<Bitmap>()
    // 3 级多帧冷却队列：彻底覆盖 HWUI DisplayList 提交到 RenderThread 实际消费的 2~3 帧时延窗口。
    // 新换下的位图先进入 stage0, 随后逐帧推移 stage0 -> stage1 -> stage2 -> spareReady。
    // 确保任何从 COW 换下的位图在冷却区至少经历 2 次完整帧迭代才允许被重写复用。
    val spareCoolingStage0 = ArrayList<Bitmap>(SPARE_CAP)
    val spareCoolingStage1 = ArrayList<Bitmap>(SPARE_CAP)
    val spareCoolingStage2 = ArrayList<Bitmap>(SPARE_CAP)

    /** 退休一张位图进入冷却期 (从 stage0 开始)。 */
    fun retireToCooling(b: Bitmap) {
        // 全视口重绘时仅保留有限数量的候选位图。其余交给 GC，不提前回收 HWUI 的引用。
        if (published?.window != null && spareCoolingStage0.size >= 8) return
        if (!b.isRecycled) {
            spareCoolingStage0.add(b)
        }
    }

    // 瓦片渲染重试连续失败计数 (用于熔断防护，避免 OOM 期间全速空转烧 CPU)
    var consecutiveRetryFailures = 0

    // 网格每帧复用的一次性缓冲 (热路径零分配)。
    var needsFullWrite = BooleanArray(0)
        private set
    var touched = BooleanArray(0)
        private set
    var hitList = IntArray(0)
        private set
    var hitScratch = IntArray(0)
        private set
    val dirtyRects = IntArray(DIRTY_CAP * 4)
    val windowDirtyRects = IntArray(DIRTY_CAP * 4 + 1)
    val written = IntArray(4)

    // 参考窗口/液化需要"一张整图": 瓦片路径下按需拼进快照。
    // 使用 3 级环形缓冲池 (Triple Buffering), 彻底隔离 Android HWUI RenderThread 2~3 帧时延,
    // 渲染线程永远不写 UI/HWUI 当前可能正在读取或采样的位图。
    private val snapshots = arrayOfNulls<Bitmap>(3)
    private var snapshotIndex = 0
    var lastSnapshotMs = 0L
    var lastSnapshotTileRevision = -1L

    /** UI 线程读: 可以画的网格快照; 换文档的清理尚未完成时返回 null。 */
    fun drawable(): PublishedTiles? {
        if (discardHandled != discardRequested) return null
        val p = published ?: return null
        return if (p.grid.isEmpty) null else p
    }

    /** 渲染线程: 是否持有任何网格 (已发布或暂存)。 */
    val hasAnyGrid: Boolean get() = published != null || staging != null

    /** UI 线程: 要求作废当前网格, 返回本次请求的代际号 (交给渲染线程的清理任务回填)。 */
    fun requestDiscard(): Int {
        val gen = discardRequested + 1
        discardRequested = gen
        return gen
    }

    /** 渲染线程: 清理完成后回填代际号。 */
    fun markDiscardHandled(gen: Int) {
        if (gen - discardHandled > 0) discardHandled = gen
    }

    /** 渲染线程: 开一份新的暂存网格。 */
    fun beginStaging(
        grid: DisplayTileGrid,
        tiles: AtomicReferenceArray<Bitmap?>,
        window: InfiniteTileWindow? = null,
    ) {
        val count = tiles.length()
        staging = PublishedTiles(grid, tiles, window)
        needsFullWrite = BooleanArray(count) { true }
        touched = BooleanArray(count)
        hitList = IntArray(count)
        hitScratch = IntArray(2 * count)
        spareReady.clear()
        spareCoolingStage0.clear()
        spareCoolingStage1.clear()
        spareCoolingStage2.clear()
    }

    /** 渲染线程: 暂存网格的像素全部写好, 发布给 onDraw。 */
    fun publishStaging() {
        val s = staging ?: return
        published = s
        staging = null
        generation++
    }

    /** 渲染线程: 已有完整网格时丢掉多余的暂存。 */
    fun dropStaging() {
        staging = null
    }

    /** 渲染线程: 是否持有任何快照位图。 */
    val hasSnapshots: Boolean get() = snapshots.any { it != null }

    /** 渲染线程: 丢弃参考窗口/液化共用的三缓冲整图快照 (不主动 recycle, 由 GC 回收)。 */
    fun releaseSnapshots(): Boolean {
        var cleared = false
        for (i in snapshots.indices) {
            if (snapshots[i] != null) {
                snapshots[i] = null
                cleared = true
            }
        }
        lastSnapshotTileRevision = -1L
        return cleared
    }

    /** Drop references only. Cooling tiles must never be recycled or reused early. */
    fun trimMemory(aggressive: Boolean, keepSnapshot: Bitmap?) {
        spareReady.clear()
        if (aggressive) {
            spareCoolingStage0.clear()
            spareCoolingStage1.clear()
            spareCoolingStage2.clear()
        }
        if (keepSnapshot == null) {
            releaseSnapshots()
        } else if (aggressive) {
            for (i in snapshots.indices) {
                if (snapshots[i] !== keepSnapshot) snapshots[i] = null
            }
        }
    }

    /** 渲染线程: 丢掉全部网格与池 (切回整图路径 / 换文档)。 */
    fun clear() {
        minimumSample = 1
        if (published != null || staging != null) generation++
        published = null
        staging = null
        needsFullWrite = BooleanArray(0)
        touched = BooleanArray(0)
        hitList = IntArray(0)
        hitScratch = IntArray(0)
        spareReady.clear()
        spareCoolingStage0.clear()
        spareCoolingStage1.clear()
        spareCoolingStage2.clear()
        snapshots.fill(null)
        lastSnapshotTileRevision = -1L
        consecutiveRetryFailures = 0
    }

    /** 渲染线程: 每帧开头推移多帧冷却阶段，最老的 stage2 晋升进入 spareReady。 */
    fun promoteCooledSpares() {
        if (published?.window != null) {
            val draw = windowDrawCount
            if (draw == lastCooledDraw) return
            lastCooledDraw = draw
        }
        if (!spareCoolingStage2.isEmpty()) {
            for (b in spareCoolingStage2) {
                if (spareReady.size < SPARE_CAP && !b.isRecycled) {
                    spareReady.addLast(b)
                }
            }
            spareCoolingStage2.clear()
        }
        if (!spareCoolingStage1.isEmpty()) {
            spareCoolingStage2.addAll(spareCoolingStage1)
            spareCoolingStage1.clear()
        }
        if (!spareCoolingStage0.isEmpty()) {
            spareCoolingStage1.addAll(spareCoolingStage0)
            spareCoolingStage0.clear()
        }
    }

    /**
     * 渲染线程: 从后备池取一张尺寸匹配的位图; 池里没有就新分配 (OOM 返回 null)。
     */
    fun obtainSpare(w: Int, h: Int): Bitmap? {
        var pick = -1
        for (i in 0 until spareReady.size) {
            val b = spareReady[i]
            if (!b.isRecycled && b.width == w && b.height == h) {
                pick = i
                break
            }
        }
        if (pick >= 0) {
            return spareReady.removeAt(pick)
        }
        return try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /** 渲染线程: 取下一张可写的快照位图 (不是 UI/HWUI 当前可能在画的那两张)。 */
    fun nextSnapshotTarget(w: Int, h: Int): Bitmap? {
        snapshotIndex = (snapshotIndex + 1) % 3
        var snap = snapshots[snapshotIndex]
        if (snap == null || snap.isRecycled || snap.width != w || snap.height != h) {
            snap =
                try {
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                } catch (_: OutOfMemoryError) {
                    null
                }
            snapshots[snapshotIndex] = snap
        }
        return snap
    }

    companion object {
        /** 一帧最多带回的离散脏区块数 (与引擎侧 DirtyRectList 容量一致)。 */
        const val DIRTY_CAP = 8

        /** 后备池容量。 */
        const val SPARE_CAP = 24

        /** 参考窗口快照在连续出帧时的最小间隔。 */
        const val SNAPSHOT_MIN_MS = 80L
    }
}
