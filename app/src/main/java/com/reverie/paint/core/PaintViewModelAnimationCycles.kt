/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel

/**
 * 曝光循环段 (cycle): 把时间轴上一段画面标记为重复曝光 N 次, 播放与导出按展开后的
 * 序列走帧。与播放模式 (循环/往返/单次) 正交, 语义对齐 TVPaint / Harmony 的 cycle。
 *
 * 持久化走 REVP 文档资源 [AnimationCycleModel.ASSET_NAME] (与前景/背景标记同机制),
 * 内存镜像在 [AnimationState.cycles], 打开工程后首次同步回读。
 */

/** 新建/覆盖一个循环段; 与既有段重叠时由 normalize 推挤消解。编辑时先停播避免序列错位。 */
internal fun PaintViewModel.animationSetCycle(startFrame: Int, endFrame: Int, plays: Int) {
    if (startFrame < 0 || endFrame < startFrame || plays < 2) return
    if (anim.isPlaying) animationPause()
    runCore(after = { syncAnimationFromNativeAfter() }) {
        val merged = AnimationCycleModel.normalize(
            anim.cycles + AnimationCycle(startFrame, endFrame, plays),
            anim.length,
        )
        anim.cycles = merged
        ReverieCoreBridge.storeRevAsset(
            AnimationCycleModel.ASSET_NAME,
            AnimationCycleModel.encode(merged).toByteArray(),
        )
    }
}

/** 删除下标 [index] 处的循环段 */
internal fun PaintViewModel.animationRemoveCycle(index: Int) {
    if (index !in anim.cycles.indices) return
    if (anim.isPlaying) animationPause()
    runCore(after = { syncAnimationFromNativeAfter() }) {
        val remaining = anim.cycles.toMutableList().apply { removeAt(index) }
        anim.cycles = remaining
        ReverieCoreBridge.storeRevAsset(
            AnimationCycleModel.ASSET_NAME,
            AnimationCycleModel.encode(remaining).toByteArray(),
        )
    }
}

/**
 * 引擎同步后回读/规整循环段 (reverie-render 线程)。
 * 首次 (cyclesProbeDone=false) 从文档资源回读; 之后每次按当前文档长度规整,
 * 帧被删到长度收缩时越界段自动失效 (资源里的旧值下次打开再规整)。
 */
internal fun PaintViewModel.syncAnimationCycles() {
    if (!anim.cyclesProbeDone) {
        val saved = runCatching {
            ReverieCoreBridge.revAssetBytes(AnimationCycleModel.ASSET_NAME)?.decodeToString()
        }.getOrNull()
        anim.cycles = AnimationCycleModel.decode(saved)
        anim.cyclesProbeDone = true
    }
    if (anim.cycles.isNotEmpty()) {
        anim.cycles = AnimationCycleModel.normalize(anim.cycles, anim.length)
    }
}

/** 播放序列: 无循环段返回空数组 (走原逐帧步进), 有则展开基础区间。 */
internal fun PaintViewModel.buildPlaybackSequence(start: Int, end: Int): IntArray =
    if (anim.cycles.isEmpty()) IntArray(0) else AnimationCycleModel.expand(start, end, anim.cycles)