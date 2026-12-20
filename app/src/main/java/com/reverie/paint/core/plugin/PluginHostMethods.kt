/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostMethods.kt - host.invoke 方法注册表 (能力域各自一个 provider 文件)
 *
 * 分发层 (dispatchPluginHostApi) 先查本表, 查不到再落回它自带的 when。
 * 这样新增能力域不需要都挤进同一个大 when, 各域的权限门控/引擎往返/错误信封自己负责。
 *
 * 约定:
 * - 方法名必须带域前缀 (如 "adjust.create" / "net.fetch"), 与既有扁平命名不冲突
 * - handler 返回完整信封 (PluginHostBridge.ok / error), 不返回 null
 * - 写操作必须自己复核权限 (ctx.requirePerm) 与协同门控 (ctx.layerEditable), 并走 engineSync/mainSync 同步桥
 * - 不得在工作线程直读 Compose 快照状态: 一律用 ctx.snap 或 ctx.mainRead { }
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PluginDispatchSnapshot
import com.reverie.paint.core.ensureCollabLayerEditable
import com.reverie.paint.core.ensureCollabLayerPropsEditable
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject

/** 单次 host.invoke 的只读上下文: 快照 + 参数 + 授权集, 不含任何可在工作线程读的 Compose 状态 */
internal class PluginHostContext(
    val vm: PaintViewModel,
    val snap: PluginDispatchSnapshot,
    val pluginId: String,
    val args: JSONObject,
    val granted: Set<PluginPermission>,
) {
    fun requirePerm(perm: PluginPermission): Boolean = perm in granted

    fun denied(perm: PluginPermission): String =
        PluginHostBridge.error("permission denied: ${perm.wireName}")

    /** 协同门控: 未激活直接放行; 读不到主线程状态时按不可编辑处理 (调用方用 ctx.bridgeFailed 区分) */
    var bridgeFailed: Boolean = false
        private set

    fun layerEditable(index: Int): Boolean {
        if (!snap.collabActive) return true
        val ok = vm.mainRead { vm.ensureCollabLayerEditable(index, showToast = false) }
        if (ok == null) bridgeFailed = true
        return ok ?: false
    }

    fun propsEditable(index: Int): Boolean {
        if (!snap.collabActive) return true
        val ok = vm.mainRead { vm.ensureCollabLayerPropsEditable(index, showToast = false) }
        if (ok == null) bridgeFailed = true
        return ok ?: false
    }

    fun notEditable(): String =
        if (bridgeFailed) vm.pluginSyncFailure("main thread timeout")
        else PluginHostBridge.error("layer not editable")
}

internal typealias PluginHostHandler = (PluginHostContext) -> String

/**
 * 方法注册表: 各能力域在自己的文件里声明 `internal val pluginXxxMethods: Map<String, PluginHostHandler>`,
 * 在这里汇总。顺序无关 (方法名全表唯一), 重复注册以先声明者为准。
 */
internal object PluginHostMethods {

    val handlers: Map<String, PluginHostHandler> by lazy {
        buildMap {
            putAll(pluginAdjustmentMethods)
            putAll(pluginStrokeMethods)
            putAll(pluginOverlayMethods)
            putAll(pluginBrushMethods)
            putAll(pluginAnimationMethods)
            putAll(pluginTransformMethods)
            putAll(pluginExportMethods)
            putAll(pluginNetMethods)
            putAll(pluginStylusMethods)
            putAll(pluginDocumentMethods)
            putAll(pluginMaskMethods)
            putAll(pluginFillMethods)
            putAll(pluginBrushEngineMethods)
            putAll(pluginTextMethods)
            putAll(pluginCollabMethods)
            putAll(pluginAssetMethods)
            putAll(pluginLayerExtrasMethods)
            putAll(pluginLayerStampMethods)
            putAll(pluginStrokeDrawMethods)
            putAll(pluginViewMethods)
            putAll(pluginModelMethods)
            putAll(pluginLayerQueryMethods)
            putAll(pluginLayerBatchMethods)
            putAll(pluginWorkspaceMethods)
            putAll(pluginFileMethods)
            putAll(pluginBrushImportMethods)
            putAll(pluginBusMethods)
            putAll(pluginGestureMethods)
            putAll(pluginWasmMethods)
            putAll(pluginSettingsMethods)
            putAll(pluginPanelUiMethods)
            putAll(pluginPointerMethods)
            putAll(pluginGamepadMethods)
            putAll(pluginShortcutMethods)
            putAll(pluginToolOptionsMethods)
            putAll(pluginExtrasMethods)
        }
    }

    fun handlerFor(method: String): PluginHostHandler? = handlers[method]
}
