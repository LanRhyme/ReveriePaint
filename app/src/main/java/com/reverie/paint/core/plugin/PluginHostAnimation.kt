/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostAnimation.kt - 动画时间轴 (animation.*)
 *
 * 引擎真身在 Krita: 每条轨道 = 一个图层的 KisRasterKeyframeChannel。读走 engineSync,
 * 镜像更新走主线程护栏 (guardedMainRead / guardedAfterMain), 不新增任何绕过既有同步入口的写路径。
 *
 * 未暴露的能力 (附原因):
 * - animation.setLength: 引擎没有 setter, animationLength() 是"末关键帧帧号 + 1"的派生值,
 *   只能靠增删关键帧改变, 直接写会与引擎真身分叉
 * - 洋葱皮写: animationApplyOnionSkin 由 anim.* 一整组 Compose 字段 + 逐图层 Pinned 模式推导,
 *   插件单独改会让 UI 与 C++ m_onionSkinActive 失步 (syncAnimationFromNative 的注释已明确这条约束)
 * - 关键帧移动 / 复制 / 剪贴板 / 一拍N / 推挤删除: 依赖时间轴多选与引擎全局剪贴板状态, 属 UI 交互面
 * - 分镜轨 (storyboard) 上的关键帧增删: 需要 prepareAnimationCel 拆曝光, 只在时间轴 UI 路径里有完整上下文
 *
 * 写操作的三条硬约束 (审查修复):
 * 1. 关键帧增删会 pushUndoCommand 落进**任何已开着的事务**里, 与 cancelTransformPreview 的回滚顺序冲突,
 *    因此必须先过 pluginGeometryBlockReason (变换预览 / 滤镜会话在途一律拒绝) —— 与 transform.* 同口径;
 * 2. 图层校验与真正写入必须在**同一次** engineSync 内完成, 且按 layerId 重定位 (下标会随协同/脚本/用户
 *    增删图层漂移, 两次往返之间就可能对错误图层动刀 = 不可撤销的数据损坏);
 * 3. 引擎侧失败不得标脏文档: engineSync(notify = true) 的 after 块**不看 op 结果**, 失败也会 notify,
 *    所以这里一律 notify = false, 由 afterMain 在成功时才 notifyLayerChanged + 同步镜像。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.R
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetFramerate
import com.reverie.paint.core.animationSetPlaybackRange
import com.reverie.paint.core.discardTransientTransformSelection
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.getString
import com.reverie.paint.core.isStoryboardTrackOnRenderThread
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.syncAnimationFromNativeAfter
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val ANIM_OP_TIMEOUT_MS = 5_000L

/** 帧号硬上限: 防病态输入把时间轴拉到无意义的长度 */
private const val MAX_FRAME = 100_000

/** 写操作前的活状态门 (播放中改时间/改帧会与播放循环打架; 落笔中改帧会打断在途笔画) */
private class AnimGate(val playing: Boolean, val strokeActive: Boolean)

/** 读活状态门; 返回 null = 同步桥失败或主线程闭包失败 */
private fun animGate(ctx: PluginHostContext): AnimGate? {
    var gate: AnimGate? = null
    ctx.guardedMainRead("animation.gate") {
        gate = AnimGate(ctx.vm.anim.isPlaying, ctx.vm.activeStrokeToolOverride != null)
    }?.let { return null }
    return gate
}

private fun gateBlocked(gate: AnimGate): String? = when {
    gate.playing -> PluginHostBridge.error("animation is playing")
    gate.strokeActive -> PluginHostBridge.error("stroke in progress")
    else -> null
}

/**
 * 把 layer 参数 (缺省 = 当前图层) 解析成**引擎侧稳定的 layerId**。
 *
 * 返回 null = 镜像越界或镜像没有 id (镜像与引擎失步, 拒绝而不是猜)。
 */
private fun wantedLayerId(ctx: PluginHostContext): Long? {
    val index = if (ctx.args.has("layer")) ctx.args.optInt("layer", -1) else ctx.snap.currentLayerIndex
    val id = ctx.snap.layers.getOrNull(index)?.id ?: return null
    return if (id == 0L) null else id
}

/** 引擎线程内按 layerId 重定位下标; 找不到返回 -1 (图层已被协同/脚本/用户删除或重排) */
private fun layerIndexById(id: Long): Int {
    val n = ReverieCoreBridge.layerCount()
    for (i in 0 until n) {
        if (ReverieCoreBridge.layerId(i) == id) return i
    }
    return -1
}

internal val pluginAnimationMethods: Map<String, PluginHostHandler> = mapOf(

    // 时间轴总览: 全部取引擎真身, 不读 Compose 镜像
    "animation.info" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val info = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val range = ReverieCoreBridge.animationPlaybackRange()
            JSONObject()
                .put("enabled", ReverieCoreBridge.animationEnabled())
                .put("fps", ReverieCoreBridge.animationFramerate())
                .put("length", ReverieCoreBridge.animationLength())
                .put("currentTime", ReverieCoreBridge.animationCurrentTime())
                .put(
                    "playbackRange",
                    JSONArray()
                        .put(range.getOrElse(0) { 0 })
                        .put(range.getOrElse(1) { 0 }),
                )
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        var playing: Boolean? = null
        ctx.guardedMainRead("animation.info") { playing = ctx.vm.anim.isPlaying }
            ?.let { return@to it }
        val isPlaying = playing ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(info.put("playing", isPlaying))
    },

    // 帧率: 引擎侧 1..240, 越界直接报错而不是静默丢弃
    "animation.setFps" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        val fps = ctx.args.optInt("fps", -1)
        if (fps !in 1..240) return@to PluginHostBridge.error("fps must be in 1..240")
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        var posted = false
        ctx.guardedMainRead("animation.setFps") {
            ctx.vm.animationSetFramerate(fps)
            posted = true
        }?.let { return@to it }
        if (!posted) return@to ctx.vm.pluginSyncFailure("main thread timeout")
        // animationSetFramerate 只是 runCore(after = …) 异步投递, mainRead 一返回就 ok 等于"假成功":
        // 引擎拒绝 / 渲染线程没起来时插件无从得知。这里回读引擎真身复核 (队列 FIFO, 回读必然排在写入之后)
        val applied = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            ReverieCoreBridge.animationFramerate()
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (applied != fps) return@to PluginHostBridge.error("cannot set fps")
        PluginHostBridge.ok(JSONObject().put("fps", applied))
    },

    // 跳帧: 只允许落在内容范围内 (0..length-1), 不记撤销 (与时间轴拖动同语义)
    "animation.setCurrentTime" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        val frame = ctx.args.optInt("frame", -1)
        if (frame < 0) return@to PluginHostBridge.error("frame must be >= 0")
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        val last = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            maxOf(0, ReverieCoreBridge.animationLength() - 1)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (frame > last) return@to PluginHostBridge.error("frame must be in 0..$last")
        var posted = false
        ctx.guardedMainRead("animation.setCurrentTime") {
            ctx.vm.animationSeek(frame, recordUndo = false)
            posted = true
        }?.let { return@to it }
        if (!posted) return@to ctx.vm.pluginSyncFailure("main thread timeout")
        // 同 setFps: 回读引擎真身确认真的落地
        val applied = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            ReverieCoreBridge.animationCurrentTime()
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (applied != frame) return@to PluginHostBridge.error("cannot seek")
        PluginHostBridge.ok(JSONObject().put("frame", applied))
    },

    // 播放范围 (闭区间): 置为自定义范围, 与时间轴面板同入口
    "animation.setPlaybackRange" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        val start = ctx.args.optInt("start", -1)
        val end = ctx.args.optInt("end", -1)
        if (start < 0 || end < start) return@to PluginHostBridge.error("require 0 <= start <= end")
        if (end > MAX_FRAME) return@to PluginHostBridge.error("end must be <= $MAX_FRAME")
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        var posted = false
        ctx.guardedMainRead("animation.setPlaybackRange") {
            ctx.vm.animationSetPlaybackRange(start, end)
            posted = true
        }?.let { return@to it }
        if (!posted) return@to ctx.vm.pluginSyncFailure("main thread timeout")
        val range = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            ReverieCoreBridge.animationPlaybackRange()
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        val appliedStart = range.getOrElse(0) { -1 }
        val appliedEnd = range.getOrElse(1) { -1 }
        if (appliedStart != start || appliedEnd != end) {
            return@to PluginHostBridge.error("cannot set playback range")
        }
        PluginHostBridge.ok(JSONObject().put("start", appliedStart).put("end", appliedEnd))
    },

    // 长度是派生值 (末关键帧 + 1), 引擎无 setter: 明确报错, 不做假成功
    "animation.setLength" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        PluginHostBridge.error("animation length is derived from keyframes; add or remove keyframes instead")
    },

    // 单条轨道的关键帧列表 (layer 缺省 = 当前图层); 按 layerId 重定位, 读到的永远是同一支笔的轨道
    "animation.keyframes.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val wantedId = wantedLayerId(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        var missing = false
        val info = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val layer = layerIndexById(wantedId)
            if (layer < 0) {
                missing = true
                return@engineSync null
            }
            val times = ReverieCoreBridge.keyframeTimes(layer)
            val arr = JSONArray()
            for (t in times) arr.put(t)
            JSONObject()
                .put("layer", layer)
                .put("animatable", ReverieCoreBridge.layerAnimatable(layer))
                .put("animated", ReverieCoreBridge.layerAnimated(layer))
                .put("count", ReverieCoreBridge.keyframeCount(layer))
                .put("lastFrameHold", ReverieCoreBridge.animationLastFrameHold(layer))
                .put("times", arr)
        } ?: return@to if (missing) {
            PluginHostBridge.error("layer no longer exists")
        } else {
            ctx.vm.pluginSyncFailure("engine timeout")
        }
        PluginHostBridge.ok(info)
    },

    // 在指定帧打一个空白关键帧 (time 缺省 = 当前帧); 单步撤销, 不移动播放头
    "animation.keyframe.add" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        // 变换预览 / 滤镜会话在途时增删关键帧会把撤销命令落进开着的事务, 与回滚顺序冲突
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        val wantedId = wantedLayerId(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        val wantTime = if (ctx.args.has("time")) ctx.args.optInt("time", -1) else -1
        if (ctx.args.has("time") && (wantTime < 0 || wantTime > MAX_FRAME)) {
            return@to PluginHostBridge.error("time must be in 0..$MAX_FRAME")
        }
        val mirrorIndex = if (ctx.args.has("layer")) ctx.args.optInt("layer", -1) else ctx.snap.currentLayerIndex
        if (!ctx.layerEditable(mirrorIndex)) return@to ctx.notEditable()
        var placed = -1
        var resolvedLayer = -1
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = ANIM_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("animation.keyframe.add") {
                if (resolvedLayer >= 0) {
                    ctx.vm.notifyLayerChanged()
                    ctx.vm.syncAnimationFromNativeAfter()
                }
            },
        ) {
            val layer = layerIndexById(wantedId)
            if (layer < 0) {
                failure = "layer no longer exists"
                return@engineSync false
            }
            // 协同门是在快照下标 (mirrorIndex) 上做的, 写入按 layerId 重定位:
            // 下标变了说明期间图层被重排, 门与写不同源 —— 直接放弃, 不对另一个图层动手
            if (layer != mirrorIndex) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            if (!ReverieCoreBridge.layerAnimatable(layer)) {
                failure = "layer is not animatable"
                return@engineSync false
            }
            if (ReverieCoreBridge.layerLocked(layer)) {
                failure = "layer is locked"
                return@engineSync false
            }
            if (ctx.vm.isStoryboardTrackOnRenderThread(layer)) {
                failure = "storyboard track is not supported"
                return@engineSync false
            }
            if (!ReverieCoreBridge.layerAnimated(layer)) ReverieCoreBridge.enableLayerAnimation(layer)
            val t = if (wantTime >= 0) wantTime else ReverieCoreBridge.animationCurrentTime()
            if (t < 0 || t > MAX_FRAME) {
                failure = "time must be in 0..$MAX_FRAME"
                return@engineSync false
            }
            if (!ReverieCoreBridge.hasKeyframe(layer, t)) {
                if (!ReverieCoreBridge.addKeyframe(layer, t)) {
                    failure = "cannot add keyframe on this layer"
                    return@engineSync false
                }
            }
            placed = t
            resolvedLayer = layer
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot add keyframe on this layer")
        PluginHostBridge.ok(JSONObject().put("layer", resolvedLayer).put("time", placed))
    },

    // 删除指定帧的关键帧 (time 缺省 = 当前帧); 单步撤销宏, 末帧保持时长同步复位, 删末帧后回拨播放头
    "animation.keyframe.remove" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        val wantedId = wantedLayerId(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        val wantTime = if (ctx.args.has("time")) ctx.args.optInt("time", -1) else -1
        if (ctx.args.has("time") && (wantTime < 0 || wantTime > MAX_FRAME)) {
            return@to PluginHostBridge.error("time must be in 0..$MAX_FRAME")
        }
        val mirrorIndex = if (ctx.args.has("layer")) ctx.args.optInt("layer", -1) else ctx.snap.currentLayerIndex
        if (!ctx.layerEditable(mirrorIndex)) return@to ctx.notEditable()
        // 与 UI animationRemoveKeyframe 同口径: 变换工具留下的临时暂存选区先丢弃, 否则"撤销变换选区"
        // 会还原出过期选区。放在参数/协同门之后, 引擎写入之前。
        ctx.guardedMainRead("animation.keyframe.remove.discard") {
            ctx.vm.discardTransientTransformSelection()
        }?.let { return@to it }
        var removedAt = -1
        var resolvedLayer = -1
        var seekBack = -1
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = ANIM_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("animation.keyframe.remove") {
                if (resolvedLayer >= 0) {
                    ctx.vm.notifyLayerChanged()
                    ctx.vm.syncAnimationFromNativeAfter()
                }
            },
        ) {
            val layer = layerIndexById(wantedId)
            if (layer < 0) {
                failure = "layer no longer exists"
                return@engineSync false
            }
            // 协同门是在快照下标 (mirrorIndex) 上做的, 写入按 layerId 重定位:
            // 下标变了说明期间图层被重排, 门与写不同源 —— 直接放弃, 不对另一个图层动手
            if (layer != mirrorIndex) {
                failure = "layer order changed during call"
                return@engineSync false
            }
            if (!ReverieCoreBridge.layerAnimatable(layer) || ReverieCoreBridge.layerLocked(layer)) {
                failure = "layer is not editable"
                return@engineSync false
            }
            if (ctx.vm.isStoryboardTrackOnRenderThread(layer)) {
                failure = "storyboard track is not supported"
                return@engineSync false
            }
            val t = if (wantTime >= 0) wantTime else ReverieCoreBridge.animationCurrentTime()
            if (!ReverieCoreBridge.hasKeyframe(layer, t)) {
                failure = "no keyframe at frame $t"
                return@engineSync false
            }
            if (ReverieCoreBridge.keyframeCount(layer) <= 1) {
                failure = "cannot remove the last keyframe of a track"
                return@engineSync false
            }
            val times = ReverieCoreBridge.keyframeTimes(layer)
            val wasLast = times.isNotEmpty() && t == times[times.size - 1]
            val playhead = ReverieCoreBridge.animationCurrentTime()
            ReverieCoreBridge.beginUndoMacro(ctx.vm.getString(R.string.timeline_delete_frame))
            try {
                if (!ReverieCoreBridge.removeKeyframe(layer, t)) {
                    failure = "cannot remove keyframe"
                    return@engineSync false
                }
                if (wasLast && ReverieCoreBridge.animationLastFrameHold(layer) > 1) {
                    ReverieCoreBridge.animationSetLastFrameHold(layer, 1, true)
                }
            } finally {
                ReverieCoreBridge.endUndoMacro()
            }
            ReverieCoreBridge.flushOnionSkinCaches()
            // 删掉末帧后播放头停在已删帧之后会指向不存在的帧: 与 UI 路径一样回拨到新的末帧
            if (wasLast && playhead >= t) {
                val remaining = ReverieCoreBridge.keyframeTimes(layer)
                val newSeek = remaining.lastOrNull() ?: maxOf(0, ReverieCoreBridge.animationLength() - 1)
                ReverieCoreBridge.setAnimationCurrentTime(newSeek, false)
                ReverieCoreBridge.flushOnionSkinCaches()
                seekBack = newSeek
            }
            removedAt = t
            resolvedLayer = layer
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot remove keyframe")
        val out = JSONObject().put("layer", resolvedLayer).put("time", removedAt)
        if (seekBack >= 0) out.put("playhead", seekBack)
        PluginHostBridge.ok(out)
    },

    // 洋葱皮只读: 引擎真身 (是否生效 / 色板与着色强度 / 逐图层模式) + UI 镜像 (前后帧数等)
    "animation.onionSkin.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val native = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val cfg = ReverieCoreBridge.onionSkinConfig()
            val modes = ReverieCoreBridge.allLayerOnionSkinModes()
            val modeObj = JSONObject()
            var i = 0
            while (i + 1 < modes.size) {
                modeObj.put(modes[i].toString(), modes[i + 1])
                i += 2
            }
            JSONObject()
                .put("active", ReverieCoreBridge.anyLayerOnionSkin())
                .put("colorBackward", cfg.getOrElse(0) { 0 })
                .put("colorForward", cfg.getOrElse(1) { 0 })
                .put("nativeTint", cfg.getOrElse(2) { 0 })
                .put("layerModes", modeObj)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        var mirror: JSONObject? = null
        ctx.guardedMainRead("animation.onionSkin.get") {
            val a = ctx.vm.anim
            mirror = JSONObject()
                .put("enabled", a.onionSkin)
                .put("prev", a.onionPrev)
                .put("next", a.onionNext)
                .put("opacity", a.onionOpacity)
                .put("tint", a.onionTint)
                .put("keyframesOnly", a.onionKeyframesOnly)
                .put("decayMode", a.onionDecayMode.name)
        }?.let { return@to it }
        val ui = mirror ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(JSONObject().put("native", native).put("ui", ui))
    },
)
