/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginStrokeParamApply.kt - 插件落笔回调 (A1) 的参数补丁应用通道
 *
 * 补丁由 [PluginStrokeSession] 在**它自己的派发线程**上写进一个 @Volatile 不可变快照, 宿主落笔线程
 * 永远不等 JS。这里只负责把快照搬到引擎, 硬约束有三条:
 *
 *  1. **读补丁与写参数都在渲染线程** (`runCore` 的 op 里, 与 `drainPendingStrokeBatchOnRenderThread`
 *     同一条 FIFO)。`BrushApply.applyLive` 是裸 JNI 直改 paintop settings
 *     (`reverie_jni_brush.cpp` → `ReverieCoreBrush.cpp`), 主线程调它会与渲染线程在途笔触数据竞争;
 *     **绝不能走 mainSync / engineSync 这类主线程同步桥**。
 *  2. **走设置页同一条生效路径的落笔期变体**: 大小 / 不透明度 / 流量一律 `commit = false`
 *     (不写 per-tool 记忆 —— `Tool.PLUGIN` 的 `memoryToolId()` 会回落到用户真实的 `lastDrawingToolId`,
 *     不 commit 才不会污染用户笔刷记忆); 次要色走**仅内存**变体 [updateBrushSecondaryColorLive]
 *     (既有 `updateBrushSecondaryColor` 每次都 `prefs.apply()`, 30Hz 落盘不可接受)。
 *  3. **不产生撤销步**: 用到的 JNI (setBrushSize / setBrushOpacity / setBrushFlow / setBrushSecondaryColor)
 *     只改引擎镜像变量与 paintop settings, 不进历史。
 *
 * 拒绝调制 (不应用补丁, 但这一笔照常画完): 侧键 / 物理橡皮的临时工具覆盖在途 (抬笔 `endOverride()`
 * 会整体还原, 插件调制会被冲掉且镜像与引擎不一致)、笔刷预设加载在途、协同房间在途。
 * 这三个门是 Compose 快照状态 / 主线程状态, 统一在**主线程**快照成布尔再带进 op, 渲染线程不读快照。
 *
 * 单次失败由 [PluginStrokeSession] 内部处理 (保留上一份补丁), 这里不重复实现降级。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.pluginStrokeLatestPatch
import com.reverie.paint.core.runCore
import com.reverie.paint.core.updateBrushFlow
import com.reverie.paint.core.updateBrushOpacity
import com.reverie.paint.core.updateBrushSecondaryColorLive
import com.reverie.paint.core.updateBrushSize

internal object PluginStrokeParamApply {

    /** 已投递但渲染线程还没跑的 op (主线程置位, 渲染线程清除): 同一时刻只允许一个 op 在排队 */
    @Volatile
    private var applyOpPending = false

    /** 已应用的补丁序号 (只在本渲染线程 op 里读写; 会话侧 seq 全局单调, 换工具也不回退) */
    private var lastAppliedSeq = 0L

    /** 已写入引擎的次要色 (只在本渲染线程 op 里读写; 避免 30Hz 重复写同一个值) */
    private var lastSecondaryHex: String? = null

    /**
     * 主线程: 投递一个"取最新补丁并应用"的渲染线程 op (**不阻塞**, 不等 JS)。
     *
     * 调用点是手势层的每一次**被会话受理**的提交 (START / MOVE / END), 因此天然按声明的
     * `intervalMs` (≤32ms) 节流; 同一时刻只排一个 op, 补丁按 seq 去重, 不会重复写引擎。
     */
    fun requestApply(vm: PaintViewModel) {
        if (applyOpPending) return
        if (vm.renderHandler == null) return
        // 门控快照必须在主线程取 (activeStrokeToolOverride / collab.isActive 是 Compose 快照状态)
        val modulate = modulationAllowed(vm)
        applyOpPending = true
        vm.runCore(render = false) {
            applyOpPending = false
            if (!modulate) return@runCore
            applyOnRenderThread(vm)
        }
    }

    /** 主线程: 这一笔是否允许应用补丁 (拒绝时只影响调制, 笔画照常画完) */
    private fun modulationAllowed(vm: PaintViewModel): Boolean =
        vm.activeStrokeToolOverride == null && !vm.isPresetLoading && !vm.collab.isActive

    /** 渲染线程: 读最新补丁并按设置页同一条路径 (commit = false / 仅内存) 落到引擎 */
    private fun applyOnRenderThread(vm: PaintViewModel) {
        val patch = pluginStrokeLatestPatch() ?: return
        if (patch.isEmpty) return
        if (patch.seq <= lastAppliedSeq) return
        lastAppliedSeq = patch.seq
        patch.size?.let { vm.updateBrushSize(it.toDouble(), commit = false) }
        patch.opacity?.let { vm.updateBrushOpacity(it.toDouble(), commit = false) }
        patch.flow?.let { vm.updateBrushFlow(it.toDouble(), commit = false) }
        val hex = patch.secondaryColor
        if (hex != null && hex != lastSecondaryHex) {
            lastSecondaryHex = hex
            vm.updateBrushSecondaryColorLive(hex)
        }
    }
}
