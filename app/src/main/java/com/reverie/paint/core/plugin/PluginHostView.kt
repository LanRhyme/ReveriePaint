/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostView.kt - 插件可触发的视图保持态与视图态快照 (view.holdRotate / view.holdPan / view.get)
 *
 * 宿主已经实现"按住 + 拖动旋转 / 抓手平移" (R 键 / 空格键按住):
 * `vm.isRotateHolding` / `vm.isSpacePanning` 是 Compose 状态, CanvasView 靠重组把它们推给触摸视图,
 * 而 CanvasTouchViewTouchDispatch 在**落笔之前**就消费事件并 return true, 所以保持态期间全程不落墨。
 * 插件不能在自己的落笔回调里调画布方法 (Tool.PLUGIN 的 host.invoke 被哨兵 token 硬禁),
 * 因此这里只做一件事: 把这两个既有标志暴露成可写/可读的宿主方法, 判定仍然全部由宿主手势层完成。
 *
 * 线程: 两个标志是 Compose 快照状态, 只能在主线程读写 —— 写走 mainSync, 读走 mainRead,
 * 绝不在 JS 工作线程直读。
 *
 * 保持态是**粘性**的: 置位后一直有效, 直到插件自己置回 false, 或插件停用/卸载/授权变化/文档切换
 * (见 [resetPluginViewHolds], 挂在 bumpPluginAuthEpoch 与 pluginDocGeneration 上)。
 * 复位只动插件自己置的标志 (PluginViewHoldState 记账), 不会抢走用户键盘按住的保持态。
 *
 * 视图态读接口 [view.get] 返回的是**触摸视图的原始状态**: panX/panY 是屏幕空间平移量
 * (视口中心相对画布中心的屏幕像素偏移), 不是文档像素 —— 文档像素绝对定位走 canvas.setPan。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

/**
 * 插件置位的保持态记账: 只复位插件自己置的标志, 不误伤用户键盘按住 (空格 / R) 的保持态。
 * 跨线程读写 (JS 线程置位, 主线程复位), 故用 @Volatile 普通字段而非 Compose 状态。
 */
private object PluginViewHoldState {
    @Volatile var rotateByPlugin: Boolean = false
    @Volatile var panByPlugin: Boolean = false

    fun clear() {
        rotateByPlugin = false
        panByPlugin = false
    }
}

/**
 * 插件停用 / 卸载 / 授权变化 / 文档切换时复位插件置位的视图保持态。
 *
 * 挂接点: bumpPluginAuthEpoch() (启停/授权/安装/卸载/覆盖升级) 与 pluginDocGeneration 的 setter (文档切换)。
 * Compose 状态只能在主线程写, 故一律 post 到主线程; 没有会话实例时只清记账。
 */
internal fun resetPluginViewHolds() {
    if (!PluginViewHoldState.rotateByPlugin && !PluginViewHoldState.panByPlugin) return
    val vm = PaintViewModel.currentInstance
    if (vm == null) {
        PluginViewHoldState.clear()
        return
    }
    vm.mainHandler.post {
        if (PluginViewHoldState.rotateByPlugin) vm.isRotateHolding = false
        if (PluginViewHoldState.panByPlugin) vm.isSpacePanning = false
        PluginViewHoldState.clear()
    }
}

/** view.get 的主线程读取结果: 视图不可用与同步桥失败必须区分开 (mainRead 超时同样返回 null) */
private class ViewStateRead(val viewMissing: Boolean, val json: JSONObject?)

/**
 * 保持态写入: rotate=true 写 isRotateHolding, false 写 isSpacePanning。
 *
 * 置位沿用 applyPluginViewport 的既有拒绝口径 (视图不存在 / 视图锁定 / 手势进行中):
 * 触摸视图一旦在途 (isInteracting / isTransformActive), 保持态分支会整段吞掉后续事件,
 * 在途笔画就没人收口, 所以宁可不置位让插件重试。释放永远放行。
 * 返回 { active } = 写入后的**实际**状态 (键盘已按住时释放不会抢走, 因此可能仍为 true)。
 */
private fun holdViewState(ctx: PluginHostContext, rotate: Boolean, active: Boolean): String {
    var reject: String? = null
    var effective = false
    val done = ctx.vm.mainSync {
        val vm = ctx.vm
        val view = com.reverie.paint.ui.painting.canvas.CanvasTouchView.activeTouchView
        if (!active) {
            if (rotate) {
                if (PluginViewHoldState.rotateByPlugin) {
                    vm.isRotateHolding = false
                    PluginViewHoldState.rotateByPlugin = false
                }
            } else if (PluginViewHoldState.panByPlugin) {
                vm.isSpacePanning = false
                PluginViewHoldState.panByPlugin = false
            }
        } else {
            when {
                view == null -> reject = "canvas view unavailable"
                vm.isViewTransformLocked -> reject = "view transform locked"
                view.isInteracting || view.isTransformActive -> reject = "view busy"
                else -> {
                    if (rotate) {
                        vm.isRotateHolding = true
                        PluginViewHoldState.rotateByPlugin = true
                    } else {
                        vm.isSpacePanning = true
                        PluginViewHoldState.panByPlugin = true
                    }
                }
            }
        }
        effective = if (rotate) vm.isRotateHolding else vm.isSpacePanning
    }
    if (!done) return ctx.vm.pluginSyncFailure("main thread timeout")
    val reason = reject
    if (reason != null) return PluginHostBridge.error(reason)
    return PluginHostBridge.ok(JSONObject().put("active", effective))
}

internal val pluginViewMethods: Map<String, PluginHostHandler> = mapOf(

    // 进入/退出"按住旋转"保持态: 置位后下一次落笔即绕视口中心旋转画布 (与 R 键按住同一条路径)
    "view.holdRotate" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        if (!ctx.args.has("active")) return@to PluginHostBridge.error("active required (boolean)")
        holdViewState(ctx, rotate = true, active = ctx.args.optBoolean("active", false))
    },

    // 进入/退出"抓手平移"保持态: 置位后下一次落笔即拖动画布 (与空格键按住同一条路径)
    "view.holdPan" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        if (!ctx.args.has("active")) return@to PluginHostBridge.error("active required (boolean)")
        holdViewState(ctx, rotate = false, active = ctx.args.optBoolean("active", false))
    },

    // 视图态只读快照: 触摸视图的原始状态, 主线程读取 (不得在 JS 线程直读 Compose 状态)
    "view.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val read = ctx.vm.mainRead {
            val vm = ctx.vm
            val view = com.reverie.paint.ui.painting.canvas.CanvasTouchView.activeTouchView
            if (view == null) {
                ViewStateRead(true, null)
            } else {
                ViewStateRead(
                    false,
                    JSONObject()
                        .put("zoom", view.canvasZoom.toDouble())
                        .put("rotationDeg", view.canvasRotation.toDouble())
                        // 屏幕空间平移量 (视口中心相对画布中心的偏移), 不是文档像素
                        .put("panX", view.canvasPanX.toDouble())
                        .put("panY", view.canvasPanY.toDouble())
                        .put("flipX", view.canvasFlipX)
                        .put("transformLocked", vm.isViewTransformLocked)
                        // 与 applyPluginViewport 的拒绝口径一致: true 时视口写入会被拒
                        .put("interacting", view.isInteracting || view.isTransformActive),
                )
            }
        } ?: return@to ctx.vm.pluginSyncFailure("main thread timeout")
        if (read.viewMissing) return@to PluginHostBridge.error("canvas view unavailable")
        PluginHostBridge.ok(read.json)
    },
)
