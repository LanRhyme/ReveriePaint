/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostAnimation.kt - 动画时间轴 (animation.*)
 *
 * 引擎真身在 Krita: 每条轨道 = 一个图层的 KisRasterKeyframeChannel。读走 engineSync,
 * 镜像更新走 mainRead / engineSync.afterMain (不新增任何绕过既有同步入口的写路径)。
 *
 * 未暴露的能力 (附原因):
 * - animation.setLength: 引擎没有 setter, animationLength() 是"末关键帧帧号 + 1"的派生值,
 *   只能靠增删关键帧改变, 直接写会与引擎真身分叉
 * - 洋葱皮写: animationApplyOnionSkin 由 anim.* 一整组 Compose 字段 + 逐图层 Pinned 模式推导,
 *   插件单独改会让 UI 与 C++ m_onionSkinActive 失步 (syncAnimationFromNative 的注释已明确这条约束)
 * - 关键帧移动 / 复制 / 剪贴板 / 一拍N / 推挤删除: 依赖时间轴多选与引擎全局剪贴板状态, 属 UI 交互面
 * - 分镜轨 (storyboard) 上的关键帧增删: 需要 prepareAnimationCel 拆曝光, 只在时间轴 UI 路径里有完整上下文
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.R
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetFramerate
import com.reverie.paint.core.animationSetPlaybackRange
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.getString
import com.reverie.paint.core.isStoryboardTrackOnRenderThread
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.syncAnimationFromNativeAfter
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val ANIM_OP_TIMEOUT_MS = 5_000L

/** 帧号硬上限: 防病态输入把时间轴拉到无意义的长度 */
private const val MAX_FRAME = 100_000

/** engineSync 返回 null 既可能是同步桥失败也可能是"没找到", 用盒子区分 */
private class AnimBox<T>(val value: T?)

/** 写操作前的活状态门 (播放中改时间/改帧会与播放循环打架; 落笔中改帧会打断在途笔画) */
private class AnimGate(val playing: Boolean, val strokeActive: Boolean)

private fun animGate(ctx: PluginHostContext): AnimGate? =
    ctx.vm.mainRead {
        AnimGate(ctx.vm.anim.isPlaying, ctx.vm.activeStrokeToolOverride != null)
    }

private fun gateBlocked(gate: AnimGate): String? = when {
    gate.playing -> PluginHostBridge.error("animation is playing")
    gate.strokeActive -> PluginHostBridge.error("stroke in progress")
    else -> null
}

private class LayerArg(val index: Int, val outOfRange: Boolean)

/** 解析 layer 参数 (缺省用当前图层) 并在引擎侧校验下标; 返回 null = 引擎同步桥失败 */
private fun resolveLayer(ctx: PluginHostContext): LayerArg? {
    val layer = if (ctx.args.has("layer")) ctx.args.optInt("layer", -1) else ctx.snap.currentLayerIndex
    val count = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) { ReverieCoreBridge.layerCount() }
        ?: return null
    return LayerArg(layer, layer !in 0 until count)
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
        val playing = ctx.vm.mainRead { ctx.vm.anim.isPlaying }
            ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(info.put("playing", playing))
    },

    // 帧率: 引擎侧 1..240, 越界直接报错而不是静默丢弃
    "animation.setFps" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        val fps = ctx.args.optInt("fps", -1)
        if (fps !in 1..240) return@to PluginHostBridge.error("fps must be in 1..240")
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        val done = ctx.vm.mainRead {
            ctx.vm.animationSetFramerate(fps)
            true
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!done) return@to PluginHostBridge.error("cannot set fps")
        PluginHostBridge.ok(JSONObject().put("fps", fps))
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
        val done = ctx.vm.mainRead {
            ctx.vm.animationSeek(frame, recordUndo = false)
            true
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!done) return@to PluginHostBridge.error("cannot seek")
        PluginHostBridge.ok(JSONObject().put("frame", frame))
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
        val done = ctx.vm.mainRead {
            ctx.vm.animationSetPlaybackRange(start, end)
            true
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (!done) return@to PluginHostBridge.error("cannot set playback range")
        PluginHostBridge.ok(JSONObject().put("start", start).put("end", end))
    },

    // 长度是派生值 (末关键帧 + 1), 引擎无 setter: 明确报错, 不做假成功
    "animation.setLength" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        PluginHostBridge.error("animation length is derived from keyframes; add or remove keyframes instead")
    },

    // 单条轨道的关键帧列表 (layer 缺省 = 当前图层)
    "animation.keyframes.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_READ)) return@to ctx.denied(PluginPermission.LAYER_READ)
        val layerArg = resolveLayer(ctx) ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (layerArg.outOfRange) return@to PluginHostBridge.error("layer index out of range")
        val layer = layerArg.index
        val info = ctx.vm.engineSync(timeoutMs = ANIM_OP_TIMEOUT_MS) {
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
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        PluginHostBridge.ok(info)
    },

    // 在指定帧打一个空白关键帧 (time 缺省 = 当前帧); 单步撤销, 不移动播放头
    "animation.keyframe.add" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        val layerArg = resolveLayer(ctx) ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (layerArg.outOfRange) return@to PluginHostBridge.error("layer index out of range")
        val layer = layerArg.index
        val wantTime = if (ctx.args.has("time")) ctx.args.optInt("time", -1) else -1
        if (ctx.args.has("time") && (wantTime < 0 || wantTime > MAX_FRAME)) {
            return@to PluginHostBridge.error("time must be in 0..$MAX_FRAME")
        }
        if (!ctx.layerEditable(layer)) return@to ctx.notEditable()
        val box = ctx.vm.engineSync(notify = true, timeoutMs = ANIM_OP_TIMEOUT_MS, afterMain = {
            ctx.vm.syncAnimationFromNativeAfter()
        }) {
            if (!ReverieCoreBridge.layerAnimatable(layer)) {
                return@engineSync AnimBox<Int?>(null)
            }
            if (ReverieCoreBridge.layerLocked(layer)) {
                return@engineSync AnimBox<Int?>(null)
            }
            if (ctx.vm.isStoryboardTrackOnRenderThread(layer)) {
                return@engineSync AnimBox<Int?>(null)
            }
            if (!ReverieCoreBridge.layerAnimated(layer)) ReverieCoreBridge.enableLayerAnimation(layer)
            val t = if (wantTime >= 0) wantTime else ReverieCoreBridge.animationCurrentTime()
            if (t < 0 || t > MAX_FRAME) return@engineSync AnimBox<Int?>(null)
            if (!ReverieCoreBridge.hasKeyframe(layer, t)) {
                if (!ReverieCoreBridge.addKeyframe(layer, t)) return@engineSync AnimBox<Int?>(null)
            }
            AnimBox<Int?>(t)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        val placed = box.value ?: return@to PluginHostBridge.error("cannot add keyframe on this layer")
        PluginHostBridge.ok(JSONObject().put("layer", layer).put("time", placed))
    },

    // 删除指定帧的关键帧 (time 缺省 = 当前帧); 单步撤销宏, 末帧保持时长同步复位
    "animation.keyframe.remove" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return@to ctx.denied(PluginPermission.LAYER_WRITE)
        val gate = animGate(ctx) ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        gateBlocked(gate)?.let { return@to it }
        val layerArg = resolveLayer(ctx) ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (layerArg.outOfRange) return@to PluginHostBridge.error("layer index out of range")
        val layer = layerArg.index
        val wantTime = if (ctx.args.has("time")) ctx.args.optInt("time", -1) else -1
        if (ctx.args.has("time") && (wantTime < 0 || wantTime > MAX_FRAME)) {
            return@to PluginHostBridge.error("time must be in 0..$MAX_FRAME")
        }
        if (!ctx.layerEditable(layer)) return@to ctx.notEditable()
        var removedAt = -1
        val box = ctx.vm.engineSync(notify = true, timeoutMs = ANIM_OP_TIMEOUT_MS, afterMain = {
            ctx.vm.syncAnimationFromNativeAfter()
        }) {
            if (!ReverieCoreBridge.layerAnimatable(layer) || ReverieCoreBridge.layerLocked(layer)) {
                return@engineSync AnimBox<String?>("layer is not editable")
            }
            if (ctx.vm.isStoryboardTrackOnRenderThread(layer)) {
                return@engineSync AnimBox<String?>("storyboard track is not supported")
            }
            val t = if (wantTime >= 0) wantTime else ReverieCoreBridge.animationCurrentTime()
            if (!ReverieCoreBridge.hasKeyframe(layer, t)) {
                return@engineSync AnimBox<String?>("no keyframe at frame $t")
            }
            if (ReverieCoreBridge.keyframeCount(layer) <= 1) {
                return@engineSync AnimBox<String?>("cannot remove the last keyframe of a track")
            }
            val times = ReverieCoreBridge.keyframeTimes(layer)
            val wasLast = times.isNotEmpty() && t == times[times.size - 1]
            ReverieCoreBridge.beginUndoMacro(ctx.vm.getString(R.string.timeline_delete_frame))
            try {
                if (!ReverieCoreBridge.removeKeyframe(layer, t)) {
                    return@engineSync AnimBox<String?>("cannot remove keyframe")
                }
                if (wasLast && ReverieCoreBridge.animationLastFrameHold(layer) > 1) {
                    ReverieCoreBridge.animationSetLastFrameHold(layer, 1, true)
                }
            } finally {
                ReverieCoreBridge.endUndoMacro()
            }
            ReverieCoreBridge.flushOnionSkinCaches()
            removedAt = t
            AnimBox<String?>(null)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        box.value?.let { return@to PluginHostBridge.error(it) }
        PluginHostBridge.ok(JSONObject().put("layer", layer).put("time", removedAt))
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
        val mirror = ctx.vm.mainRead {
            val a = ctx.vm.anim
            JSONObject()
                .put("enabled", a.onionSkin)
                .put("prev", a.onionPrev)
                .put("next", a.onionNext)
                .put("opacity", a.onionOpacity)
                .put("tint", a.onionTint)
                .put("keyframesOnly", a.onionKeyframesOnly)
                .put("decayMode", a.onionDecayMode.name)
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        PluginHostBridge.ok(JSONObject().put("native", native).put("ui", mirror))
    },
)
