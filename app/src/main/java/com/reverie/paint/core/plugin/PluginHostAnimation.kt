/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostAnimation.kt - 动画时间轴 (animation.*)
 *
 * 引擎真身在 Krita: 每条轨道 = 一个图层的 KisRasterKeyframeChannel。读走 engineSync,
 * 镜像更新走主线程护栏 (guardedMainRead / guardedAfterMain), 不新增任何绕过既有同步入口的写路径。
 *
 * 未暴露的能力 (附原因):
 * - 动画长度写 (既有 animation.setLength 保持"明确报错"桩不变): 引擎没有 setter,
 *   animationLength() 是"末关键帧帧号 + 1"的派生值, 只能靠增删关键帧改变, 直接写会与引擎真身分叉
 * - 洋葱皮**逐图层 Pinned 模式**写 (setLayerOnionSkinMode): 引擎侧模式与 anim.layerOnionModes 镜像
 *   只在时间轴轨道头的切换手势里成对演进, 插件单独写会让"当前层 Pinned OFF"这类推导
 *   (syncAnimationFromNative 的 anyNativeOnion / curLayerPinnedOff 分支) 与 C++ 门失步
 *   —— 全局参数 (开关/前后帧数/不透明度/着色/仅关键帧/衰减/色板) 已可写, 见 animation.onionSkin.set
 * - 摄影机关键帧写: 引擎**没有** camera JNI, 键存在 .revp 资源 (reverie.anim.camera) + anim.cameraKeys 镜像,
 *   且该资产不产生任何撤销步 (storeRevAsset 不入撤销栈), 违背"写操作恰好一个撤销步", 故只读
 * - 音频轨写 (移动/裁剪/静音/音量): 片段元数据同样是 .revp 资产 (无撤销步), 且静音/音量会牵动
 *   播放期 MediaPlayer 实时状态 (updateLiveAudioPlayerState), 属播放交互面, 故只读
 * - 关键帧剪贴板 (copyKeyframeToClipboard / pasteKeyframeFromClipboard): 引擎**全局**剪贴板,
 *   插件写入会顶掉用户剪贴板里的帧, 且粘贴语义依赖时间轴 UI 上下文
 * - 共享像素克隆帧 (cloneKeyframe) / 一拍N (setAllKeyframesDuration / setSelectedKeyframesDuration) /
 *   推挤删除与批量多选: 依赖时间轴多选集合与整轨重排, 属 UI 交互面
 * - 分镜轨 (storyboard) 上的关键帧增删/移动/复制: 需要 prepareAnimationCel 拆曝光,
 *   只在时间轴 UI 路径里有完整上下文; 本文件对"存在分镜字幕"的文档一律拒绝关键帧结构写
 *
 * 写操作的三条硬约束 (审查修复):
 * 1. 关键帧增删会 pushUndoCommand 落进**任何已开着的事务**里, 与 cancelTransformPreview 的回滚顺序冲突,
 *    因此必须先过 pluginGeometryBlockReason (变换预览 / 滤镜会话在途一律拒绝) —— 与 transform.* 同口径;
 * 2. 图层校验与真正写入必须在**同一次** engineSync 内完成, 且按 layerId 重定位 (下标会随协同/脚本/用户
 *    增删图层漂移, 两次往返之间就可能对错误图层动刀 = 不可撤销的数据损坏);
 * 3. 引擎侧失败不得标脏文档: engineSync(notify = true) 的 after 块**不看 op 结果**, 失败也会 notify,
 *    所以这里一律 notify = false, 由 afterMain 在成功时才 notifyLayerChanged + 同步镜像。
 *
 * 撤销步口径: keyframe.add / keyframe.move / keyframe.copy / onionSkin.set 各自**只发一条 JNI**
 * (引擎侧 addKeyframe / moveKeyframe / copyKeyframe 各自 pushUndoCommand 一条命令), 因此**不外包**
 * beginUndoMacro (再包一层只会多一个空宏步); 只有 keyframe.remove 因为要连带复位末帧保持时长
 * (removeKeyframe + animationSetLastFrameHold 两条命令) 才自己开宏。洋葱皮写的是 KisImageConfig,
 * 引擎侧本来就不入撤销栈 (与 UI 滑块同语义), 不存在"半个撤销步"。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.R
import com.reverie.paint.core.OnionDecayMode
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.animationApplyOnionSkin
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetFramerate
import com.reverie.paint.core.animationSetPlaybackRange
import com.reverie.paint.core.discardTransientTransformSelection
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.getString
import com.reverie.paint.core.isStoryboardTrackOnRenderThread
import com.reverie.paint.core.loadAudioClipsOnRenderThread
import com.reverie.paint.core.notifyLayerChanged
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.syncAnimationFromNativeAfter
import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationLayerOps
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val ANIM_OP_TIMEOUT_MS = 5_000L

/** 帧号硬上限: 防病态输入把时间轴拉到无意义的长度 */
private const val MAX_FRAME = 100_000

/** 洋葱皮前后帧数上限: 与时间轴步进器 (0..10) 及引擎 configureOnionSkin 的 qBound(0, n, 10) 同口径 */
private const val ONION_FRAMES_MAX = 10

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

    // ============================================================ 只读: 轨道结构 / 曝光 / 分镜 / 音频 / 摄影机 / 循环段
    // 全部读引擎真身 (JNI 或 .revp 资产); 唯一例外是 Compose 镜像 (selectedTrack / storyboard / hiddenAssets),
    // 一律经 guardedMainRead 在主线程取值后再交给引擎线程使用。

    // 轨道结构: 逐图层 (轨道) 的动画能力 / 帧数 / 帧号 / 末帧保持 / 洋葱皮覆盖模式 / 是否分镜主轨
    "animation.tracks.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        var selectedTrack = -1
        ctx.guardedMainRead("animation.tracks.list") { selectedTrack = ctx.vm.anim.selectedTrack }
            ?.let { return@to it }
        val out = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val modes = ReverieCoreBridge.allLayerOnionSkinModes()
            val modeOf = HashMap<Int, Int>(modes.size / 2)
            var mi = 0
            while (mi + 1 < modes.size) {
                modeOf[modes[mi]] = modes[mi + 1]
                mi += 2
            }
            val tracks = JSONArray()
            val count = ReverieCoreBridge.layerCount()
            for (i in 0 until count) {
                val animated = ReverieCoreBridge.layerAnimated(i)
                val times = JSONArray()
                if (animated) {
                    for (t in ReverieCoreBridge.keyframeTimes(i)) times.put(t)
                }
                tracks.put(
                    JSONObject()
                        .put("index", i)
                        .put("id", ReverieCoreBridge.layerId(i))
                        .put("name", ReverieCoreBridge.layerName(i))
                        .put("depth", ReverieCoreBridge.layerDepth(i))
                        .put("isGroup", ReverieCoreBridge.layerIsGroup(i))
                        .put("visible", ReverieCoreBridge.layerVisible(i))
                        .put("locked", ReverieCoreBridge.layerLocked(i))
                        .put("animatable", ReverieCoreBridge.layerAnimatable(i))
                        .put("animated", animated)
                        .put("keyframeCount", ReverieCoreBridge.keyframeCount(i))
                        .put("times", times)
                        .put("lastFrameHold", ReverieCoreBridge.animationLastFrameHold(i))
                        .put("onionMode", modeOf[i] ?: 0)
                        .put("storyboardTrack", ctx.vm.isStoryboardTrackOnRenderThread(i)),
                )
            }
            JSONObject()
                .put("currentLayer", ReverieCoreBridge.currentLayerIndex())
                .put("selectedTrack", selectedTrack)
                .put("tracks", tracks)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        PluginHostBridge.ok(out)
    },

    // 单轨曝光: 逐关键帧的持续帧数 (末帧为 -1 = 持续到无穷) / 色标 / 是否空白帧
    "animation.exposure.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val wantedId = wantedLayerId(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        var missing = false
        val info = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val layer = layerIndexById(wantedId)
            if (layer < 0) {
                missing = true
                return@engineSync JSONObject()
            }
            val empty = ReverieCoreBridge.animationEmptyKeyframes()
            val emptyTimes = HashSet<Int>()
            var ei = 0
            while (ei + 1 < empty.size) {
                if (empty[ei] == layer) emptyTimes.add(empty[ei + 1])
                ei += 2
            }
            val frames = JSONArray()
            for (t in ReverieCoreBridge.keyframeTimes(layer)) {
                frames.put(
                    JSONObject()
                        .put("time", t)
                        .put("duration", ReverieCoreBridge.keyframeDuration(layer, t))
                        .put("tag", ReverieCoreBridge.animationKeyframeTag(layer, t))
                        .put("empty", t in emptyTimes),
                )
            }
            JSONObject()
                .put("layer", layer)
                .put("animated", ReverieCoreBridge.layerAnimated(layer))
                .put("count", ReverieCoreBridge.keyframeCount(layer))
                .put("lastFrameHold", ReverieCoreBridge.animationLastFrameHold(layer))
                .put("frames", frames)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        // 只在 engineSync 正常返回 (闩锁已 countDown) 后才读 missing, 超时路径不碰引擎线程写的变量
        if (missing) return@to PluginHostBridge.error("layer no longer exists")
        PluginHostBridge.ok(info)
    },

    // 分镜 (SRT 字幕) 只读: 字幕 / 帧映射 / 主轨绑定 / 进行中的导入导出标志 (全部取主线程镜像)
    "animation.storyboard.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        var mirror: JSONObject? = null
        ctx.guardedMainRead("animation.storyboard.get") {
            val sb = ctx.vm.anim.storyboard
            val cues = JSONArray()
            for (c in sb.cues) {
                cues.put(JSONObject().put("startMs", c.startMs).put("endMs", c.endMs).put("text", c.text))
            }
            val frames = JSONArray()
            sb.frames.forEachIndexed { i, f ->
                frames.put(
                    JSONObject()
                        .put("index", i)
                        .put("start", f.start)
                        .put("endExclusive", f.endExclusive)
                        .put("startMs", f.cue.startMs)
                        .put("endMs", f.cue.endMs)
                        .put("text", f.cue.text),
                )
            }
            mirror = JSONObject()
                .put("singleFrameMode", sb.singleFrameMode)
                .put("trackIndex", sb.trackIndex)
                .put("trackId", sb.trackId)
                .put("fps", sb.fps)
                .put("generation", sb.generation)
                .put("importing", sb.importing)
                .put("adding", sb.adding)
                .put("exportingPdf", sb.exportingPdf)
                .put("cueCount", sb.allCues.size)
                .put("cues", cues)
                .put("frames", frames)
        }?.let { return@to it }
        val out = mirror ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(out)
    },

    // 音频轨只读: 资源名 + 片段位置/裁剪/静音/音量 (写操作见文件头"未暴露的能力")
    "animation.audio.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        var hidden: Set<String> = emptySet()
        ctx.guardedMainRead("animation.audio.list") { hidden = ctx.vm.anim.hiddenAssets.toSet() }
            ?.let { return@to it }
        val out = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val names = AnimationLayerOps.audioAssetsOf(ReverieCoreBridge.revAssetNames().toList())
                .filterNot { it in hidden }
            val fps = ReverieCoreBridge.animationFramerate()
            val clips = AnimationAudioClips.reconcile(ctx.vm.loadAudioClipsOnRenderThread(), names, fps)
            val arr = JSONArray()
            for (c in clips) {
                arr.put(
                    JSONObject()
                        .put("name", c.name)
                        .put("startFrame", c.startFrame)
                        .put("durationFrames", c.durationFrames)
                        .put("sourceDurationFrames", c.sourceDurationFrames)
                        .put("trimOffsetFrames", c.trimOffsetFrames)
                        .put("muted", c.muted)
                        .put("volume", c.volume.toDouble()),
                )
            }
            JSONObject().put("fps", fps).put("assets", JSONArray(names)).put("clips", arr)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        PluginHostBridge.ok(out)
    },

    // 摄影机关键帧只读: 引擎无 camera JNI, 读 .revp 资产真身 (写操作见文件头"未暴露的能力");
    // frame 缺省不带插值, 给出时附该帧的插值结果 (identity = 单位变换)
    "animation.camera.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val wantAt = ctx.args.has("frame")
        val at = if (wantAt) ctx.args.optInt("frame", -1) else -1
        if (wantAt && (at < 0 || at > MAX_FRAME)) {
            return@to PluginHostBridge.error("frame must be in 0..$MAX_FRAME")
        }
        val out = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val saved = runCatching {
                ReverieCoreBridge.revAssetBytes(AnimationCameraModel.ASSET_NAME)?.decodeToString()
            }.getOrNull()
            val keys = AnimationCameraModel.decode(saved)
            val arr = JSONArray()
            for (k in keys) {
                arr.put(
                    JSONObject()
                        .put("time", k.time)
                        .put("tx", k.tx.toDouble())
                        .put("ty", k.ty.toDouble())
                        .put("scale", k.scale.toDouble())
                        .put("rotDeg", k.rotDeg.toDouble()),
                )
            }
            val obj = JSONObject()
                .put("enabled", keys.isNotEmpty())
                .put("count", keys.size)
                .put("keys", arr)
            if (wantAt) {
                val atKey = AnimationCameraModel.interpolate(keys, at)
                obj.put(
                    "at",
                    JSONObject()
                        .put("time", atKey.time)
                        .put("tx", atKey.tx.toDouble())
                        .put("ty", atKey.ty.toDouble())
                        .put("scale", atKey.scale.toDouble())
                        .put("rotDeg", atKey.rotDeg.toDouble())
                        .put("identity", AnimationCameraModel.isIdentity(atKey)),
                )
            }
            obj
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        PluginHostBridge.ok(out)
    },

    // 曝光循环段只读 (播放/导出按展开序列走帧); 资产真身, 不读 anim.cycles 镜像
    "animation.cycles.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val out = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
            val saved = runCatching {
                ReverieCoreBridge.revAssetBytes(AnimationCycleModel.ASSET_NAME)?.decodeToString()
            }.getOrNull()
            val cycles = AnimationCycleModel.decode(saved)
            val arr = JSONArray()
            for (c in cycles) {
                arr.put(
                    JSONObject()
                        .put("startFrame", c.startFrame)
                        .put("endFrame", c.endFrame)
                        .put("plays", c.plays),
                )
            }
            JSONObject().put("count", cycles.size).put("cycles", arr)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        PluginHostBridge.ok(out)
    },

    // ============================================================ 写: 关键帧移动 / 复制 / 洋葱皮全局参数

    // 把关键帧从 from 移到 to (目标位必须为空: 引擎 moveKeyframe 是"拖拽覆盖"语义, 会先删掉目标帧,
    // 插件侧不允许静默毁帧)。单条 JNI = 引擎一条 "Move Keyframe" 撤销命令, 不外包宏。
    "animation.keyframe.move" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        if (!ctx.args.has("from") || !ctx.args.has("to")) {
            return@to PluginHostBridge.error("from and to are required")
        }
        val from = ctx.args.optInt("from", -1)
        val to = ctx.args.optInt("to", -1)
        if (from < 0 || from > MAX_FRAME || to < 0 || to > MAX_FRAME) {
            return@to PluginHostBridge.error("from and to must be in 0..$MAX_FRAME")
        }
        if (from == to) return@to PluginHostBridge.error("from and to must differ")
        val wantedId = wantedLayerId(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        val mirrorIndex = if (ctx.args.has("layer")) ctx.args.optInt("layer", -1) else ctx.snap.currentLayerIndex
        if (!ctx.layerEditable(mirrorIndex)) return@to ctx.notEditable()
        // 存在分镜字幕时, 非主轨的关键帧结构改动必须先经 prepareAnimationCel 拆曝光 (只有时间轴 UI 有完整上下文)
        var storyboardCues = false
        ctx.guardedMainRead("animation.keyframe.move.storyboard") {
            storyboardCues = ctx.vm.anim.storyboard.cues.isNotEmpty()
        }?.let { return@to it }
        if (storyboardCues) {
            return@to PluginHostBridge.error("storyboard cues present: exposure split needs the timeline UI")
        }
        // 与 UI animationRemoveKeyframe 同口径: 变换工具留下的临时暂存选区先丢弃, 否则"撤销变换选区"会还原出过期选区
        ctx.guardedMainRead("animation.keyframe.move.discard") {
            ctx.vm.discardTransientTransformSelection()
        }?.let { return@to it }
        var resolvedLayer = -1
        var length = 0
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = ANIM_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("animation.keyframe.move") {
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
            if (!ReverieCoreBridge.hasKeyframe(layer, from)) {
                failure = "no keyframe at frame $from"
                return@engineSync false
            }
            if (ReverieCoreBridge.hasKeyframe(layer, to)) {
                failure = "frame $to already has a keyframe"
                return@engineSync false
            }
            if (!ReverieCoreBridge.moveKeyframe(layer, from, to)) {
                failure = "cannot move keyframe"
                return@engineSync false
            }
            // 回读引擎真身复核 (不假成功): 目标位必须真有帧, 原位必须已空
            if (!ReverieCoreBridge.hasKeyframe(layer, to) || ReverieCoreBridge.hasKeyframe(layer, from)) {
                failure = "move did not apply"
                return@engineSync false
            }
            length = ReverieCoreBridge.animationLength()
            resolvedLayer = layer
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot move keyframe")
        PluginHostBridge.ok(
            JSONObject().put("layer", resolvedLayer).put("from", from).put("to", to).put("length", length),
        )
    },

    // 把 from 处的帧复制成 to 处的独立副本 (目标位必须为空)。单条 JNI = 引擎一条 "Copy Keyframe" 撤销命令。
    // 共享像素的克隆帧 (cloneKeyframe) 不暴露: 两个关键帧共用同一份像素, 后续作画语义对插件不可控。
    "animation.keyframe.copy" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        if (!ctx.args.has("from") || !ctx.args.has("to")) {
            return@to PluginHostBridge.error("from and to are required")
        }
        val from = ctx.args.optInt("from", -1)
        val to = ctx.args.optInt("to", -1)
        if (from < 0 || from > MAX_FRAME || to < 0 || to > MAX_FRAME) {
            return@to PluginHostBridge.error("from and to must be in 0..$MAX_FRAME")
        }
        if (from == to) return@to PluginHostBridge.error("from and to must differ")
        val wantedId = wantedLayerId(ctx)
            ?: return@to PluginHostBridge.error("layer index out of range (or layer mirror out of sync)")
        val mirrorIndex = if (ctx.args.has("layer")) ctx.args.optInt("layer", -1) else ctx.snap.currentLayerIndex
        if (!ctx.layerEditable(mirrorIndex)) return@to ctx.notEditable()
        var storyboardCues = false
        ctx.guardedMainRead("animation.keyframe.copy.storyboard") {
            storyboardCues = ctx.vm.anim.storyboard.cues.isNotEmpty()
        }?.let { return@to it }
        if (storyboardCues) {
            return@to PluginHostBridge.error("storyboard cues present: exposure split needs the timeline UI")
        }
        var resolvedLayer = -1
        var length = 0
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = ANIM_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("animation.keyframe.copy") {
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
            if (!ReverieCoreBridge.hasKeyframe(layer, from)) {
                failure = "no keyframe at frame $from"
                return@engineSync false
            }
            if (ReverieCoreBridge.hasKeyframe(layer, to)) {
                failure = "frame $to already has a keyframe"
                return@engineSync false
            }
            if (!ReverieCoreBridge.copyKeyframe(layer, from, to)) {
                failure = "cannot copy keyframe"
                return@engineSync false
            }
            if (!ReverieCoreBridge.hasKeyframe(layer, to)) {
                failure = "copy did not apply"
                return@engineSync false
            }
            length = ReverieCoreBridge.animationLength()
            resolvedLayer = layer
            true
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "cannot copy keyframe")
        PluginHostBridge.ok(
            JSONObject().put("layer", resolvedLayer).put("from", from).put("to", to).put("length", length),
        )
    },

    // 洋葱皮全局参数写: 只走 animationApplyOnionSkin 这一个既有入口 (与时间轴设置卡 / 快捷键完全同源),
    // 写完由 afterMain 调既有同步入口 syncAnimationFromNativeAfter 让镜像跟着引擎真身走, 再回读引擎复核。
    // 参数全部可选, 至少给一个; 逐图层 Pinned 模式不暴露 (见文件头)。
    "animation.onionSkin.set" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        pluginGeometryBlockReason(ctx.snap)?.let { return@to PluginHostBridge.error(it) }
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        val args = ctx.args
        val hasEnabled = args.has("enabled")
        val hasPrev = args.has("prev")
        val hasNext = args.has("next")
        val hasOpacity = args.has("opacity")
        val hasTint = args.has("tint")
        val hasKeyframesOnly = args.has("keyframesOnly")
        val hasDecayMode = args.has("decayMode")
        val hasColorBackward = args.has("colorBackward")
        val hasColorForward = args.has("colorForward")
        if (!hasEnabled && !hasPrev && !hasNext && !hasOpacity && !hasTint && !hasKeyframesOnly &&
            !hasDecayMode && !hasColorBackward && !hasColorForward
        ) {
            return@to PluginHostBridge.error("no onion skin parameter given")
        }
        val prev = if (hasPrev) args.optInt("prev", -1) else -1
        val next = if (hasNext) args.optInt("next", -1) else -1
        val opacity = if (hasOpacity) args.optInt("opacity", -1) else -1
        val tint = if (hasTint) args.optInt("tint", -1) else -1
        if (hasPrev && prev !in 0..ONION_FRAMES_MAX) {
            return@to PluginHostBridge.error("prev must be in 0..$ONION_FRAMES_MAX")
        }
        if (hasNext && next !in 0..ONION_FRAMES_MAX) {
            return@to PluginHostBridge.error("next must be in 0..$ONION_FRAMES_MAX")
        }
        if (hasOpacity && opacity !in 0..255) return@to PluginHostBridge.error("opacity must be in 0..255")
        if (hasTint && tint !in 0..100) return@to PluginHostBridge.error("tint must be in 0..100")
        val decayName = if (hasDecayMode) args.optString("decayMode", "").trim().lowercase() else ""
        val decay = when (decayName) {
            "linear" -> OnionDecayMode.LINEAR
            "smooth" -> OnionDecayMode.SMOOTH
            "constant" -> OnionDecayMode.CONSTANT
            else -> null
        }
        if (hasDecayMode && decay == null) {
            return@to PluginHostBridge.error("decayMode must be linear, smooth or constant")
        }
        val wantEnabled = if (hasEnabled) args.optBoolean("enabled", false) else null
        // 透光台 / 临时透光 / 翻帧比对期间洋葱皮状态由这些会话独占推导, 插件改参数会与它们打架
        var busy: String? = null
        ctx.guardedMainRead("animation.onionSkin.set") {
            val a = ctx.vm.anim
            when {
                a.shiftTraceActive -> busy = "shift and trace is active"
                a.isTemporaryOnionSkin -> busy = "temporary onion skin is active"
                a.isFlipPeeking -> busy = "flip peek is active"
                else -> {
                    if (wantEnabled != null) a.onionSkin = wantEnabled
                    if (hasPrev) a.onionPrev = prev
                    if (hasNext) a.onionNext = next
                    if (hasOpacity) a.onionOpacity = opacity
                    if (hasTint) a.onionTint = tint
                    if (hasKeyframesOnly) a.onionKeyframesOnly = args.optBoolean("keyframesOnly", false)
                    if (decay != null) a.onionDecayMode = decay
                    // 色板传 0 = 引擎侧"不改" (保留上一次写入的值), 与既有 configureOnionSkin 语义一致
                    if (hasColorBackward) a.onionColorBackward = args.optInt("colorBackward", 0)
                    if (hasColorForward) a.onionColorForward = args.optInt("colorForward", 0)
                    ctx.vm.animationApplyOnionSkin()
                }
            }
        }?.let { return@to it }
        busy?.let { return@to PluginHostBridge.error(it) }
        // apply 是 runCore 异步投递, 这里的回读必然排在写入之后 (队列 FIFO); 同步入口也在 afterMain 里跟着跑
        val native = ctx.vm.engineSync(
            notify = false,
            timeoutMs = ANIM_OP_TIMEOUT_MS,
            afterMain = ctx.guardedAfterMain("animation.onionSkin.set") {
                ctx.vm.syncAnimationFromNativeAfter()
            },
        ) {
            val cfg = ReverieCoreBridge.onionSkinConfig()
            JSONObject()
                .put("active", ReverieCoreBridge.anyLayerOnionSkin())
                .put("colorBackward", cfg.getOrElse(0) { 0 })
                .put("colorForward", cfg.getOrElse(1) { 0 })
                .put("nativeTint", cfg.getOrElse(2) { 0 })
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        // 显式给了 enabled 却不生效 = 假成功 (前后帧数都是 0, 或所有图层都被 Pinned OFF): 明确报错
        val active = native.optBoolean("active", false)
        if (wantEnabled != null && wantEnabled != active) {
            return@to PluginHostBridge.error(
                if (wantEnabled) {
                    "onion skin is not active after apply (no neighbouring frames, or every layer is pinned off)"
                } else {
                    "onion skin is still active after apply"
                },
            )
        }
        PluginHostBridge.ok(native)
    },
)
