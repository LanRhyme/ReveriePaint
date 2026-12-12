/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginStrokeParamApply.kt - 插件落笔回调 (A1) 的参数补丁应用通道
 *
 * 补丁由 [PluginStrokeSession] 在**它自己的派发线程**上写进一个 @Volatile 不可变快照, 宿主落笔线程
 * 永远不等 JS。这里只负责把快照搬到引擎, 硬约束有四条:
 *
 *  1. **渲染线程 op 里只调裸 JNI** (`BrushApply.applyLive` + `ReverieCoreBridge.setBrushSecondaryColor`,
 *     与 `drainPendingStrokeBatchOnRenderThread` 同一条 FIFO)。**绝不在渲染线程读/写 Compose 快照状态**:
 *     夹取上下界 (`brushMinSizeLimit` / `effectiveBrushMaxSize`) 与 `brushParams` 镜像一律在**主线程**取/写
 *     —— 渲染线程读快照会与主线程并发写撞上 Compose 全局快照的非线程安全 modified 列表, 而 `runCore`
 *     会 catch Throwable 吞掉, 只表现为"补丁随机不生效"; 主线程同步桥 (mainSync/engineSync) 更是会把
 *     落笔线程拖进引擎等待, 同样禁止。
 *  2. **走设置页同一条生效路径的落笔期变体**: 大小 / 不透明度 / 流量只改引擎 + Compose 镜像,
 *     **绝不 commit** (不写 per-tool 记忆 —— `Tool.PLUGIN` 的 `memoryToolId()` 会回落到用户真实的
 *     `lastDrawingToolId`, 不 commit 才不会污染用户笔刷记忆); 次要色走**仅内存**变体 (既有
 *     `updateBrushSecondaryColor` 每次都 `prefs.apply()`, 30Hz 落盘不可接受)。
 *  3. **不产生撤销步**: 用到的 JNI (setBrushSize / setBrushOpacity / setBrushFlow / setBrushSecondaryColor)
 *     只改引擎镜像变量与 paintop settings, 不进历史。
 *  4. **只写不回滚 = 污染用户笔刷**: 落笔前 [beginStroke] 快照原值, 抬笔 / 取消 / 会话断开 / 退出工具 /
 *     文档切换一律 [endStroke] 在**主线程**还原 (镜像立刻还原, 引擎值排在 touchEnd 之后的渲染 FIFO 里)。
 *  5. **抬笔后的 onEnd 补丁**: 抬笔那一刻 `touchEnd` 已入队, 迟到的 onEnd 补丁对这一笔**不再有任何可见效果**,
 *     写进去只会把插件值留在用户笔刷上 —— 故 [endStroke] 之后一律 [applyBlocked], 迟到的应用与镜像写全部丢弃
 *     (END **事件**本身仍保证恰好送达 JS 一次, 见 PluginStrokeSession 的队列策略)。
 *     抬笔前已入队的那一个 op 仍会按 FIFO 先于 touchEnd / 还原执行, 因此窗口内到达的 onEnd 补丁照常生效。
 *
 * 拒绝调制 (不应用补丁, 但这一笔照常画完): 侧键 / 物理橡皮的临时工具覆盖在途 (抬笔 `endOverride()`
 * 会整体还原, 插件调制会被冲掉且镜像与引擎不一致)、笔刷预设加载在途、协同房间在途。
 * 这三个门是 Compose 快照状态 / 主线程状态, 统一在**主线程**快照成布尔再带进 op, 渲染线程不读快照。
 *
 * 单次失败由 [PluginStrokeSession] 内部处理 (保留上一份补丁), 这里不重复实现降级。
 */
package com.reverie.paint.core.plugin

import android.os.SystemClock
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.brushMinSizeLimit
import com.reverie.paint.core.brushstore.BrushApply
import com.reverie.paint.core.brushstore.ControlId
import com.reverie.paint.core.effectiveBrushMaxSize
import com.reverie.paint.core.pluginStrokeLatestPatch
import com.reverie.paint.core.runCore

internal object PluginStrokeParamApply {

    /** END 补丁的兜底重试间隔 / 截止时间: onEnd 的结果最晚 [PluginStrokeSession.CALLBACK_TIMEOUT_MS] 才写进快照 */
    private const val FINAL_RETRY_MS = 40L
    private const val FINAL_DEADLINE_MS = PluginStrokeSession.CALLBACK_TIMEOUT_MS + 160L

    /** 已投递但渲染线程还没跑的 op (主线程置位, 渲染线程清除): 同一时刻只允许一个 op 在排队 */
    @Volatile
    private var applyOpPending = false

    /** op 在排队期间又有新的请求 (含 END): 由排队中的 op 收尾时补投一次, 避免"补丁永不生效" */
    @Volatile
    private var reapplyRequested = false

    /** 抬笔后仍在等 onEnd 的补丁: 在截止时间前有界重试, 保证 END 的补丁最终被应用一次 */
    @Volatile
    private var finalApplyPending = false

    @Volatile
    private var finalApplyDeadlineMs = 0L

    /**
     * 抬笔 / 取消 / 断开之后、下一次 [beginStroke] 之前: 迟到的补丁**一律不再应用**。
     *
     * 否则"排队中的 op 收尾时补投一次"会把 onEnd 的补丁写到**已经还原**的笔刷上 ——
     * 插件值就留在用户笔刷里了 (只写不回滚的老问题换个时序复发)。
     */
    @Volatile
    private var applyBlocked = false

    /** 已应用的补丁序号 (只在本渲染线程 op 里读写; 会话侧 seq 全局单调, 换工具也不回退) */
    private var lastAppliedSeq = 0L

    /** 已写入引擎的次要色 (只在本渲染线程 op 里读写; 避免 30Hz 重复写同一个值) */
    private var lastSecondaryHex: String? = null

    /** 落笔前的笔刷参数快照 (主线程读写; null = 当前没有需要还原的插件调制) */
    private class Baseline(
        val size: Double,
        val opacity: Double,
        val flow: Double,
        val secondaryColor: String,
    )

    private var baseline: Baseline? = null

    /** 一次 op 实际写进引擎的值 (渲染线程写, 主线程 `after` 读; 经 Handler 传递, 无可见性问题) */
    private class Applied(val size: Double?, val opacity: Double?, val flow: Double?, val secondaryColor: String?)

    // ---------------------------------------------------------------- 落笔期快照 / 还原 (主线程)

    /**
     * 落笔前快照 (主线程): 补丁只写不回滚的话, 下一次 `applyTool` 或用户拖滑块 (commit = true) 调
     * `rememberToolParamSnapshot()` 时, 插件调制的值会被写进**用户真实笔刷记忆**并落盘。
     *
     * 上一笔没还原干净时保留最早的快照 (宁可多还原一次, 也不把插件值当基线)。
     */
    fun beginStroke(vm: PaintViewModel) {
        applyBlocked = false
        if (baseline != null) return
        val p = vm.brushParams
        baseline = Baseline(p.size, p.opacity, p.flow, vm.brushSecondaryColor)
    }

    /**
     * 抬笔 / 取消 / 会话断开 / 退出工具 / 文档切换: 把笔刷参数还原回落笔前的快照 (主线程)。
     *
     * Compose 镜像立刻还原; 引擎值走渲染 FIFO (排在 `touchEnd` 之后), 不与在途笔触数据竞争。
     * 没有快照时是空操作 (没声明 stroke 的工具 / 补丁从未被应用)。
     * 还原后一律 [applyBlocked]: 排队中的 op 收尾时补投的请求、以及迟到的 onEnd 补丁都不得再写回来。
     */
    fun endStroke(vm: PaintViewModel) {
        finalApplyPending = false
        reapplyRequested = false
        applyBlocked = true
        val b = baseline ?: return
        baseline = null
        vm.brushParams = vm.brushParams.copy(size = b.size, opacity = b.opacity, flow = b.flow)
        vm.brushSecondaryColor = b.secondaryColor
        vm.runCore(render = false) {
            BrushApply.applyLive(ControlId.SIZE, b.size)
            BrushApply.applyLive(ControlId.OPACITY, b.opacity)
            BrushApply.applyLive(ControlId.FLOW, b.flow)
            ReverieCoreBridge.setBrushSecondaryColor(b.secondaryColor)
            lastSecondaryHex = b.secondaryColor
        }
    }

    /** 是否挂着未还原的落笔期快照 (调试/自检用) */
    fun hasPendingBaseline(): Boolean = baseline != null

    // ---------------------------------------------------------------- 补丁应用

    /**
     * 主线程: 投递一个"取最新补丁并应用"的渲染线程 op (**不阻塞**, 不等 JS)。
     *
     * 调用点是手势层的每一次**被会话受理**的提交 (START / MOVE / END), 因此天然按声明的
     * `intervalMs` (≤32ms) 节流; 同一时刻只排一个 op, 补丁按 seq 去重, 不会重复写引擎。
     */
    fun requestApply(vm: PaintViewModel) {
        if (vm.renderHandler == null) return
        if (applyBlocked) return
        if (applyOpPending) {
            // 已有 op 在排队: 记一笔, 由它收尾时补投一次 (否则撞上排队的 op 的请求会被永久丢弃)
            reapplyRequested = true
            return
        }
        // 门控快照与夹取上下界必须在主线程取 (都是 Compose 快照状态)
        val modulate = modulationAllowed(vm)
        val minL = vm.brushMinSizeLimit.coerceAtLeast(0.5)
        val maxL = vm.effectiveBrushMaxSize.coerceAtLeast(minL)
        applyOpPending = true
        var applied: Applied? = null
        vm.runCore(
            render = false,
            after = {
                applyMirror(vm, applied)
                if (finalApplyPending) {
                    if (SystemClock.uptimeMillis() < finalApplyDeadlineMs) {
                        vm.mainHandler.postDelayed({ requestApply(vm) }, FINAL_RETRY_MS)
                    } else {
                        finalApplyPending = false
                    }
                } else if (reapplyRequested) {
                    reapplyRequested = false
                    requestApply(vm)
                }
            },
        ) {
            try {
                if (modulate) applied = applyOnRenderThread(minL, maxL)
            } finally {
                applyOpPending = false
            }
        }
    }

    /**
     * 主线程: 抬笔后保证 onEnd 的补丁最终被应用一次。
     *
     * onEnd 的结果由会话派发线程异步写回 (最晚 [PluginStrokeSession.CALLBACK_TIMEOUT_MS]), 而抬笔之后
     * 再没有新的 submit 来触发应用 —— 单槽 `applyOpPending` 撞车时 END 的补丁会被永久丢弃。
     * 这里挂一个有界重试窗口: 窗口内每 [FINAL_RETRY_MS] 再读一次最新补丁, 超时即收。
     */
    fun requestFinalApply(vm: PaintViewModel) {
        finalApplyPending = true
        finalApplyDeadlineMs = SystemClock.uptimeMillis() + FINAL_DEADLINE_MS
        requestApply(vm)
    }

    /** 主线程: 这一笔是否允许应用补丁 (拒绝时只影响调制, 笔画照常画完) */
    private fun modulationAllowed(vm: PaintViewModel): Boolean =
        vm.activeStrokeToolOverride == null && !vm.isPresetLoading && !vm.collab.isActive

    /**
     * 渲染线程: 读最新补丁并把**夹取后的值**用裸 JNI 落到引擎。
     *
     * 只做三件事: 读 @Volatile 快照、算术夹取 (上下界由主线程带进来)、调裸 JNI。
     * 不读也不写任何 Compose 快照状态; 实际生效的值返回给主线程写镜像。
     */
    private fun applyOnRenderThread(minL: Double, maxL: Double): Applied? {
        val patch = pluginStrokeLatestPatch() ?: return null
        if (patch.isEmpty) return null
        if (patch.seq <= lastAppliedSeq) return null
        lastAppliedSeq = patch.seq
        val size = patch.size?.toDouble()?.coerceIn(minL, maxL)
        val opacity = patch.opacity?.toDouble()?.coerceIn(0.0, 1.0)
        val flow = patch.flow?.toDouble()?.coerceIn(0.0, 1.0)
        if (size != null) BrushApply.applyLive(ControlId.SIZE, size)
        if (opacity != null) BrushApply.applyLive(ControlId.OPACITY, opacity)
        if (flow != null) BrushApply.applyLive(ControlId.FLOW, flow)
        val hex = patch.secondaryColor
        if (hex != null && hex != lastSecondaryHex) {
            lastSecondaryHex = hex
            ReverieCoreBridge.setBrushSecondaryColor(hex)
        }
        return Applied(size, opacity, flow, hex)
    }

    /** 主线程 (`runCore` 的 after): 把渲染线程实际写进引擎的值同步到 Compose 镜像 */
    private fun applyMirror(vm: PaintViewModel, applied: Applied?) {
        val a = applied ?: return
        // 抬笔后迟到的镜像写一律丢弃: 快照已还原, 再写回来等于把插件值留在用户笔刷上
        if (applyBlocked) return
        var p = vm.brushParams
        a.size?.let { p = p.copy(size = it) }
        a.opacity?.let { p = p.copy(opacity = it) }
        a.flow?.let { p = p.copy(flow = it) }
        if (p !== vm.brushParams) vm.brushParams = p
        a.secondaryColor?.let { vm.brushSecondaryColor = it }
    }
}
