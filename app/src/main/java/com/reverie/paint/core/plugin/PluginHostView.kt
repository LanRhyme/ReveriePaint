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
 * 保持态是**粘性**的: 置位后一直有效, 直到插件自己置回 false, 或插件停用/卸载/授权变化/文档切换/
 * **工具改选 / 脚本会话结束** (见 [resetPluginViewHolds])。
 * 复位只动插件自己的**来源位** ([ViewHoldSource.PLUGIN]), 不会抢走用户键盘按住或手势长按的保持态
 * (来源位记账在 core/PaintViewModelShortcuts.kt 的 ViewHoldBits)。
 *
 * 视图态读接口 [view.get] 返回触摸视图的几何快照: panX/panY 是屏幕空间平移量
 * (视口中心相对画布中心的屏幕像素偏移), 不是文档像素 —— 文档像素绝对定位走 canvas.setPan;
 * 同时给出 fitScale / docToScreenScale / 视口与文档尺寸 / 视口中心的文档坐标, 免得插件自己换算出错。
 */
package com.reverie.paint.core.plugin

import android.os.Looper
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ViewHoldBits
import com.reverie.paint.core.ViewHoldSource
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.panHoldSources
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.rotateHoldSources
import com.reverie.paint.core.setPanHoldSource
import com.reverie.paint.core.setRotateHoldSource
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

/** 只清插件自己的来源位 (VM 不在时用; 有 VM 时走 [resetPluginViewHoldsNow] 以同步 Compose 状态) */
private fun clearPluginHoldBits() {
    ViewHoldBits.rotate = ViewHoldBits.rotate and ViewHoldSource.PLUGIN.inv()
    ViewHoldBits.pan = ViewHoldBits.pan and ViewHoldSource.PLUGIN.inv()
}

/**
 * 插件停用 / 卸载 / 授权变化 / 文档切换 / 工具改选 / 脚本会话结束时复位插件置位的视图保持态。
 *
 * 挂接点: bumpPluginAuthEpoch() (启停/授权/安装/卸载/覆盖升级)、pluginDocGeneration 的 setter (文档切换)、
 * exitPluginTool() / selectPluginToolKey() (工具改选) 与 resetPluginScriptState() (脚本会话结束)。
 * Compose 状态只能在主线程写: 已在主线程时同步复位, 否则 post 到主线程; 没有会话实例时只清来源位。
 */
internal fun resetPluginViewHolds() {
    if (rotateHoldSources() and ViewHoldSource.PLUGIN == 0 &&
        panHoldSources() and ViewHoldSource.PLUGIN == 0
    ) {
        return
    }
    val vm = PaintViewModel.currentInstance
    if (vm == null) {
        clearPluginHoldBits()
        return
    }
    if (Looper.myLooper() === Looper.getMainLooper()) {
        resetPluginViewHoldsNow(vm)
    } else {
        vm.mainHandler.post { resetPluginViewHoldsNow(vm) }
    }
}

/** 主线程同步复位插件置位的保持态 (只清插件位, 键盘 / 手势按住的保持态不受影响) */
internal fun resetPluginViewHoldsNow(vm: PaintViewModel) {
    vm.setRotateHoldSource(ViewHoldSource.PLUGIN, false)
    vm.setPanHoldSource(ViewHoldSource.PLUGIN, false)
    clearPluginHoldBits()
}

/** view.get 的主线程读取结果: 视图不可用与同步桥失败必须区分开 (mainRead 超时同样返回 null) */
private class ViewStateRead(val viewMissing: Boolean, val json: JSONObject?)

/**
 * 保持态写入: rotate=true 写旋转保持位, false 写平移保持位。
 *
 * 置位沿用 applyPluginViewport 的既有拒绝口径 (视图不存在 / 视图锁定 / 手势进行中):
 * 触摸视图一旦在途 (isInteracting / isTransformActive), 保持态分支会整段吞掉后续事件,
 * 在途笔画就没人收口, 所以宁可不置位让插件重试。释放永远放行。
 *
 * 两种保持态**互斥**: 手势层里平移分支先于旋转分支, 同时置位只会让旋转被静默吃掉, 故置位时
 * 若另一种保持态已在生效直接报错 (而不是"看起来成功但没效果")。
 * 返回 { active } = 写入后的**实际**状态 (键盘/手势仍按住时释放不会抢走, 因此可能仍为 true)。
 */
private fun holdViewState(ctx: PluginHostContext, rotate: Boolean, active: Boolean): String {
    var reject: String? = null
    var effective = false
    val done = ctx.vm.mainSync {
        val vm = ctx.vm
        val view = com.reverie.paint.ui.painting.canvas.CanvasTouchView.activeTouchView
        val source = ViewHoldSource.PLUGIN
        if (!active) {
            if (rotate) vm.setRotateHoldSource(source, false) else vm.setPanHoldSource(source, false)
        } else {
            when {
                view == null -> reject = "canvas view unavailable"
                vm.isViewTransformLocked -> reject = "view transform locked"
                view.isInteracting || view.isTransformActive -> reject = "view busy"
                rotate && panHoldSources() != 0 -> reject = "pan hold already active"
                !rotate && rotateHoldSources() != 0 -> reject = "rotate hold already active"
                else -> {
                    if (rotate) vm.setRotateHoldSource(source, true) else vm.setPanHoldSource(source, true)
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

/** active 必须是**真正的布尔值**: optBoolean 对数字/非布尔字符串一律回落 false, "置位"会静默变成"释放" */
private fun readHoldActive(ctx: PluginHostContext): Boolean? {
    if (!ctx.args.has("active")) return null
    return ctx.args.opt("active") as? Boolean
}

internal val pluginViewMethods: Map<String, PluginHostHandler> = mapOf(

    // 进入/退出"按住旋转"保持态: 置位后下一次落笔即绕视口中心旋转画布 (与 R 键按住同一条路径)
    "view.holdRotate" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        if (!ctx.args.has("active")) return@to PluginHostBridge.error("active required (boolean)")
        val active = readHoldActive(ctx) ?: return@to PluginHostBridge.error("active must be a boolean")
        holdViewState(ctx, rotate = true, active = active)
    },

    // 进入/退出"抓手平移"保持态: 置位后下一次落笔即拖动画布 (与空格键按住同一条路径)
    "view.holdPan" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        if (!ctx.args.has("active")) return@to PluginHostBridge.error("active required (boolean)")
        val active = readHoldActive(ctx) ?: return@to PluginHostBridge.error("active must be a boolean")
        holdViewState(ctx, rotate = false, active = active)
    },

    // 视图态只读快照: 触摸视图的几何快照, 主线程读取 (不得在 JS 线程直读 Compose 状态)
    "view.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val read = ctx.vm.mainRead {
            val vm = ctx.vm
            val view = com.reverie.paint.ui.painting.canvas.CanvasTouchView.activeTouchView
            if (view == null) {
                ViewStateRead(true, null)
            } else {
                // 下标含义见 CanvasTouchView.viewGeometrySnapshot 的注释
                val g = view.viewGeometrySnapshot()
                ViewStateRead(
                    false,
                    JSONObject()
                        // zoom 只是画布缩放, **不含**适应缩放; 文档像素 → 屏幕像素看 docToScreenScale
                        .put("zoom", g[0])
                        .put("fitScale", g[1])
                        .put("docToScreenScale", g[2])
                        .put("rotationDeg", g[3])
                        // 屏幕空间平移量 (视口中心相对画布中心的偏移), 不是文档像素
                        .put("panX", g[4])
                        .put("panY", g[5])
                        .put("viewportWidth", g[6])
                        .put("viewportHeight", g[7])
                        .put("docWidth", g[8])
                        .put("docHeight", g[9])
                        // 视口中心当前对准的文档坐标 (插件不必自己用 panX/panY 反算)
                        .put("viewportCenterDocX", g[10])
                        .put("viewportCenterDocY", g[11])
                        .put("flipX", g[12] != 0.0)
                        .put("flipY", g[13] != 0.0)
                        .put("rotateHolding", vm.isRotateHolding)
                        .put("panHolding", vm.isSpacePanning)
                        // 来源位 (1=键盘 2=手势 4=插件; 0=无人按住), 便于插件判断"保持态是谁按住的"
                        .put("rotateHoldSources", rotateHoldSources())
                        .put("panHoldSources", panHoldSources())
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
