/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginScript.kt - QuickJS 脚本插件执行与白名单 Host API (ViewModel partial)
 *
 * 线程模型: 脚本在独立 JS 工作线程执行; host.invoke 向上调用本分发层,
 * 只读查询/受控写操作一律经 runCore 串行派发到引擎线程 (有界 latch 等待),
 * 写操作包裹 beginUndoMacro/endUndoMacro 单步撤销 + 协同门控 + 镜像同步
 */
package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginScriptRuntime
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.model.CollabToolSupportPolicy
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.Tool
import com.reverie.paint.model.plugin.PluginParamValueCodec
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal var PaintViewModel.pluginScriptBusy: Boolean by mutableStateOf(false)
internal var PaintViewModel.pluginScriptLastResult: String? by mutableStateOf(null)

/** 脚本请求导出 (EXPORT 权限): 由 UI 宿主消费并走 SAF 确认 */
internal var PaintViewModel.pluginExportRequest: String? by mutableStateOf(null)

/** 文档代际: 每次文档切换/新建/回主页递增, 用于拦截跨文档的脚本异步写操作 */
internal var PaintViewModel.pluginDocGeneration: Int by mutableIntStateOf(0)
private var PaintViewModel.pluginScriptDocGen: Int by mutableIntStateOf(-1)

/** 当前插件工具 (Tool.PLUGIN) 选中的脚本插件 id */
internal var PaintViewModel.activePluginToolId: String? by mutableStateOf(null)

/** 可作为工具注册的插件: 启用且已授权的脚本插件 (宏工具, 不落笔) */
internal fun PaintViewModel.pluginToolCandidates(): List<InstalledPlugin> =
    installedPlugins.filter {
        !it.isBroken && it.enabled && it.manifest?.type == PluginType.SCRIPT_JS &&
            PluginPermission.LAYER_WRITE in it.granted
    }

internal fun PaintViewModel.selectPluginTool(id: String) {
    activePluginToolId = id
    openPluginForm(id)
    applyTool(Tool.PLUGIN.id, force = true)
}

private const val SCRIPT_MEMORY_LIMIT = 32L * 1024 * 1024
private const val SCRIPT_STACK_LIMIT = 1L * 1024 * 1024
private const val SCRIPT_EVAL_TIMEOUT_MS = 5_000L
private const val SCRIPT_CALL_TIMEOUT_MS = 10_000L

// ---------------------------------------------------------------- 执行入口

internal fun PaintViewModel.executePluginScript(id: String) {
    if (!isAppContextReady() || pluginScriptBusy) return
    val plugin = installedPlugins.find { it.id == id } ?: return
    val manifest = plugin.manifest ?: return
    if (manifest.type != PluginType.SCRIPT_JS || !plugin.enabled) return
    if (plugin.needsPermissionConfirm) {
        pluginPermissionPrompt = plugin
        return
    }
    val scriptPath = manifest.scriptPath ?: return
    pluginScriptBusy = true
    pluginScriptDocGen = pluginDocGeneration
    viewModelScope.launch(Dispatchers.IO) {
        val source = PluginRepository.readEntryText(plugin, scriptPath, 256L * 1024)
        val schema = PluginRepository.loadParams(plugin)
        val values = PluginRepository.loadParamValues(prefs, plugin, schema)
        val envelope: String = if (source == null) {
            PluginHostBridge.error("cannot read script source")
        } else {
            val runtime = PluginScriptRuntime(id)
            if (!runtime.start(SCRIPT_MEMORY_LIMIT, SCRIPT_STACK_LIMIT)) {
                PluginHostBridge.error("cannot create script sandbox")
            } else {
                val evalError = runtime.evalBlocking(source, scriptPath, SCRIPT_EVAL_TIMEOUT_MS)
                val result = if (evalError != null) {
                    PluginHostBridge.error(evalError)
                } else {
                    runtime.callBlocking("main", PluginParamValueCodec.toJson(values), SCRIPT_CALL_TIMEOUT_MS)
                }
                runtime.destroy()
                result
            }
        }
        PluginDiagnostics.log("script.run", "id" to id, "result" to envelope.take(200))
        withContext(Dispatchers.Main) {
            pluginScriptBusy = false
            pluginScriptLastResult = envelope
            val ok = try {
                JSONObject(envelope).optBoolean("ok", false)
            } catch (_: Exception) {
                false
            }
            if (ok) {
                showActionToast(R.string.plugin_script_done, null, plugin.displayName)
            } else {
                showActionToast(R.string.plugin_script_failed, null, plugin.displayName)
            }
        }
    }
}

/** 文档切换/退出时清理脚本会话态 (运行时随执行结束即销毁, 此处清镜像) */
internal fun PaintViewModel.resetPluginScriptState() {
    pluginScriptBusy = false
    pluginScriptLastResult = null
    pluginExportRequest = null
    pluginScriptDocGen = -1
}

// ---------------------------------------------------------------- 快捷动作挂载

internal fun PaintViewModel.syncPluginQuickActions() {
    val enabled = installedPlugins.filter {
        !it.isBroken && it.enabled && it.manifest?.type == PluginType.SCRIPT_JS
    }
    val ids = enabled.map { "plugin:${it.id}" }.toSet()
    QuickActionCatalog.retainDynamic(ids)
    for (p in enabled) {
        QuickActionCatalog.registerDynamic(
            "plugin:${p.id}",
            pluginTexts[p.id]?.name ?: p.displayName,
            R.drawable.ic_plugin,
        )
    }
}

// ---------------------------------------------------------------- Host API 分发

/**
 * 白名单 Host API (C++ 沙盒 host.invoke 向上调用, 运行在插件 JS 工作线程)
 * pluginId 由沙盒绑定注入; 权限按该插件已授权集校验, 未授权一律拒绝
 */
internal fun PaintViewModel.dispatchPluginHostApi(pluginId: String, method: String, argsJson: String): String {
    if (method == "__log") {
        PluginDiagnostics.log("script.log", "id" to pluginId, "msg" to argsJson.take(500))
        return PluginHostBridge.ok(null)
    }
    val plugin = installedPlugins.find { it.id == pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    if (!plugin.enabled) return PluginHostBridge.error("plugin disabled")
    // 代际守卫: 脚本运行期间用户切换/关闭文档后, 拒绝把旧脚本的写操作落到新文档
    if (pluginScriptDocGen != pluginDocGeneration) {
        return PluginHostBridge.error("document changed during script run")
    }
    val granted = plugin.granted
    val args = try {
        JSONObject(argsJson)
    } catch (_: Exception) {
        JSONObject()
    }

    fun denied(perm: PluginPermission) =
        PluginHostBridge.error("permission denied: ${perm.wireName}")

    fun require(perm: PluginPermission): Boolean = perm in granted

    // 后台线程严禁弹 toast: 协同门控一律 showToast=false, 失败经脚本错误信封回主线程提示
    fun layerEditable(index: Int): Boolean = ensureCollabLayerEditable(index, showToast = false)

    fun propsEditable(index: Int): Boolean = ensureCollabLayerPropsEditable(index, showToast = false)

    fun indexValid(index: Int): Boolean {
        val n = engineSync { ReverieCoreBridge.layerCount() } ?: return false
        return index in 0 until n
    }

    return when (method) {
        // ---- 只读查询 ----
        "document.info" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            val extra = engineSync {
                JSONObject()
                    .put("layerCount", ReverieCoreBridge.layerCount())
                    .put("currentLayer", ReverieCoreBridge.currentLayerIndex())
                    .put("hasSelection", ReverieCoreBridge.hasSelection())
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(
                JSONObject()
                    .put("width", docWidth)
                    .put("height", docHeight)
                    .put("name", docName)
                    .put("layerCount", extra.optInt("layerCount"))
                    .put("currentLayer", extra.optInt("currentLayer"))
                    .put("hasSelection", extra.optBoolean("hasSelection"))
            )
        }
        "layers.list" -> {
            if (!require(PluginPermission.LAYER_READ)) return denied(PluginPermission.LAYER_READ)
            val arr = engineSync {
                val out = JSONArray()
                val n = ReverieCoreBridge.layerCount()
                val current = ReverieCoreBridge.currentLayerIndex()
                for (i in 0 until n) {
                    out.put(
                        JSONObject()
                            .put("index", i)
                            .put("name", ReverieCoreBridge.layerName(i))
                            .put("visible", ReverieCoreBridge.layerVisible(i))
                            .put("locked", ReverieCoreBridge.layerLocked(i))
                            .put("opacity", ReverieCoreBridge.layerOpacity(i))
                            .put("current", i == current)
                    )
                }
                out
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(arr)
        }
        "selection.info" -> {
            if (!require(PluginPermission.SELECTION_READ)) return denied(PluginPermission.SELECTION_READ)
            val active = engineSync { ReverieCoreBridge.hasSelection() }
                ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(JSONObject().put("active", active))
        }
        "palettes.list" -> {
            if (!require(PluginPermission.PALETTE_READ)) return denied(PluginPermission.PALETTE_READ)
            val arr = JSONArray()
            for (p in userPalettes) {
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("colors", JSONArray(p.colors))
                )
            }
            PluginHostBridge.ok(arr)
        }
        "colors.current" -> {
            if (!require(PluginPermission.PALETTE_READ)) return denied(PluginPermission.PALETTE_READ)
            PluginHostBridge.ok(JSONObject().put("foreground", brushColor))
        }

        // ---- 受控写操作 ----
        "layers.create" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val name = args.optString("name", "").ifBlank { "Plugin Layer" }
            val index = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro(name)
                try {
                    ReverieCoreBridge.addLayer(name)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                syncLayersFromNative()
                // addLayer 按当前插入位插入并设为当前层, 不能用 layerCount-1 猜测
                ReverieCoreBridge.currentLayerIndex()
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(JSONObject().put("index", index))
        }
        "layers.rename" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val name = args.optString("name", "")
            if (name.isBlank()) return PluginHostBridge.error("name required")
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            if (!propsEditable(index)) return PluginHostBridge.error("layer not editable")
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.setLayerName(index, name.trim())
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.remove" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            if (!layerEditable(index)) return PluginHostBridge.error("layer not editable")
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    ReverieCoreBridge.removeLayer(index)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.setVisible" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val visible = args.optBoolean("visible", true)
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            if (!propsEditable(index)) return PluginHostBridge.error("layer not editable")
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.setLayerVisible(index, visible)
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.setOpacity" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val opacity = args.optDouble("opacity", 1.0).coerceIn(0.0, 1.0)
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            if (!propsEditable(index)) return PluginHostBridge.error("layer not editable")
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.setLayerOpacity(index, opacity)
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.mergeDown" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            if (!indexValid(index) || index < 1) {
                return PluginHostBridge.error("layer index out of range or no layer below")
            }
            // 合并同时改动本层与下方目标层, 两者都必须可编辑
            if (!layerEditable(index) || !layerEditable(index - 1)) {
                return PluginHostBridge.error("layer not editable")
            }
            val ok = engineSync(notify = true) {
                var merged = false
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    merged = ReverieCoreBridge.mergeDown(index)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                syncLayersFromNative()
                merged
            } ?: return PluginHostBridge.error("engine timeout")
            if (!ok) return PluginHostBridge.error("merge down rejected by engine")
            PluginHostBridge.ok(ok)
        }
        "layers.duplicate" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            // 背景层 (index 0) 不可复制 (引擎 copyLayer 同样拒绝)
            if (!indexValid(index) || index < 1) {
                return PluginHostBridge.error("layer index out of range or background")
            }
            // VM 包装: 协同类型门控 + 副本名本地化 + 3D/文字状态搬移;
            // JNI copyLayer 自带单步撤销 (含蒙版时内部宏), 不再外包宏
            val done = mainSync { copyLayer(index) }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "layers.move" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val toIndex = args.optInt("toIndex", -1)
            // 引擎约束: 背景层 (0) 既不能被移动也不能作为落点
            if (!indexValid(index) || index < 1 || !indexValid(toIndex) || toIndex < 1) {
                return PluginHostBridge.error("layer index out of range")
            }
            if (!propsEditable(index)) return PluginHostBridge.error("layer not editable")
            val ok = engineSync(notify = true) {
                // JNI moveLayer 自带单步撤销 (KisImageLayerMoveCommand), 不重复包宏;
                // 锁定/蒙版/组子树/协同落点组门控由引擎兜底
                val moved = ReverieCoreBridge.moveLayer(index, toIndex)
                syncLayersFromNative()
                moved
            } ?: return PluginHostBridge.error("engine timeout")
            if (!ok) return PluginHostBridge.error("move rejected by engine")
            PluginHostBridge.ok(true)
        }
        "layers.group" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val indicesArr = args.optJSONArray("indices")
            val indices = if (indicesArr != null) {
                (0 until indicesArr.length()).map { indicesArr.optInt(it, -1) }.distinct()
            } else {
                emptyList()
            }
            if (indices.isEmpty()) return PluginHostBridge.error("indices required")
            if (indices.any { it < 1 || !indexValid(it) }) {
                return PluginHostBridge.error("layer index out of range")
            }
            if (indices.any { !propsEditable(it) }) return PluginHostBridge.error("layer not editable")
            val name = args.optString("name", "").ifBlank { "Plugin Group" }
            var groupIndex = -1
            val ok = engineSync(notify = true) {
                // 锁定层不可入组: 脚本路径显式拒绝 (VM addGroupLayer 为过滤语义)
                if (indices.any { ReverieCoreBridge.layerLocked(it) }) return@engineSync false
                val ids = indices.map { ReverieCoreBridge.layerId(it) }.toSet()
                // 建组与入组各自带撤销命令, 外层宏合并为单步撤销
                ReverieCoreBridge.beginUndoMacro(name)
                try {
                    if (ReverieCoreBridge.addGroupLayer(name) < 0) return@engineSync false
                    // 建组后索引漂移, 按 layerId 重新定位组与源层 (与 addGroupLayer VM 包装同策略)
                    val groupIdx = ReverieCoreBridge.currentLayerIndex()
                    val moveIndices = (1 until ReverieCoreBridge.layerCount()).filter {
                        it != groupIdx && ReverieCoreBridge.layerId(it) in ids && !ReverieCoreBridge.layerLocked(it)
                    }
                    if (moveIndices.isEmpty()) return@engineSync false
                    if (!ReverieCoreBridge.moveLayersToGroup(moveIndices.toIntArray(), groupIdx)) {
                        return@engineSync false
                    }
                    // moveLayersToGroup 成功后引擎把当前层设为组 (重定位后的索引)
                    groupIndex = ReverieCoreBridge.currentLayerIndex()
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            if (!ok) return PluginHostBridge.error("group rejected by engine")
            PluginHostBridge.ok(JSONObject().put("index", groupIndex))
        }
        "layers.setActive" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            // VM setter: currentLayerIndex 镜像 + 切层闪现/3D 清理 + 引擎 setCurrentLayer;
            // 纯选中不改内容, 无撤销语义
            val done = mainSync { setCurrentLayer(index) }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "selection.selectAll", "selection.clear", "selection.invert" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            // 走 VM 动作包装: 引擎执行 + 主线程刷新选区蚂蚁线/hasSelection 镜像
            val done = mainSync {
                when (method) {
                    "selection.selectAll" -> selectAllCanvasAction()
                    "selection.clear" -> clearSelectionAction()
                    else -> invertSelectionAction()
                }
            }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "selection.fromLayer" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            val index = args.optInt("index", -1)
            val mode = args.optInt("mode", 0)
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            if (mode !in 0..3) return PluginHostBridge.error("invalid mode")
            // VM 包装: 引擎按图层 alpha 建选区 (自带单步撤销) + 蚂蚁线/hasSelection 镜像刷新
            val done = mainSync { selectionFromLayer(index, mode) }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "palettes.create" -> {
            if (!require(PluginPermission.PALETTE_WRITE)) return denied(PluginPermission.PALETTE_WRITE)
            val name = args.optString("name", "").ifBlank { "Plugin Palette" }
            val colorsArr = args.optJSONArray("colors") ?: JSONArray()
            val colors = (0 until colorsArr.length()).mapNotNull { colorsArr.optString(it).ifBlank { null } }
            if (colors.isEmpty()) return PluginHostBridge.error("colors required")
            val done = mainSync { createNewPalette(name, colors) }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(null)
        }
        "filter.apply" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val filterId = args.optInt("filterId", -1)
            val indicesArr = args.optJSONArray("indices")
            val indices = if (indicesArr != null) {
                (0 until indicesArr.length()).map { indicesArr.optInt(it) }
            } else {
                listOf(currentLayerIndex)
            }
            if (indices.isEmpty() || indices.any { !indexValid(it) }) {
                return PluginHostBridge.error("layer index out of range")
            }
            if (!ensureCollabEditTargetsEditable(indices, showToast = false)) {
                return PluginHostBridge.error("layer not editable")
            }
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    ReverieCoreBridge.applyFilterMulti(indices.toIntArray(), filterId)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "canvas.resize" -> {
            if (!require(PluginPermission.CANVAS_WRITE)) return denied(PluginPermission.CANVAS_WRITE)
            if (!CollabToolSupportPolicy.canResizeOrCropCanvas(collab.isActive)) {
                return PluginHostBridge.error("canvas resize disabled in collab")
            }
            val w = args.optInt("width", 0)
            val h = args.optInt("height", 0)
            if (w <= 0 || h <= 0 || w > 16384 || h > 16384) return PluginHostBridge.error("invalid size")
            var newSize: Pair<Int, Int>? = null
            val ok = engineSync(
                notify = false,
                afterMain = {
                    // 与 PaintViewModelTools.scaleImage 的 after 镜像更新保持一致
                    val sz = newSize
                    if (sz != null && sz.first > 0 && sz.second > 0 &&
                        (sz.first != docWidth || sz.second != docHeight)
                    ) {
                        coreW = sz.first
                        coreH = sz.second
                        docWidth = sz.first
                        docHeight = sz.second
                        checkBrushSizeLimit()
                        renderW = -1
                        renderH = -1
                        notifyLayerChanged(pixelChanged = true)
                        triggerTimelapseCapture(isChanged = true, force = true)
                    }
                },
            ) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    ReverieCoreBridge.scaleImage(w, h, 0)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                newSize = ReverieCoreBridge.docWidth() to ReverieCoreBridge.docHeight()
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "undo", "redo" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            // 变换预览期间引擎拒绝历史回滚 (C++ 兜底 no-op), 这里显式报错而不是假成功
            if (isHistoryBlockedByTransform) {
                return PluginHostBridge.error("history blocked during transform")
            }
            val isUndo = method == "undo"
            var stepped = false
            var newSize: Pair<Int, Int>? = null
            val done = engineSync(
                notify = false,
                afterMain = {
                    if (stepped) {
                        // 与 PaintViewModelTools.undo 的 after 镜像更新保持一致:
                        // 撤销可能回滚画布缩放, 尺寸镜像需跟随引擎
                        val sz = newSize
                        if (sz != null && sz.first > 0 && sz.second > 0) {
                            coreW = sz.first
                            coreH = sz.second
                            if (sz.first != docWidth || sz.second != docHeight) {
                                docWidth = sz.first
                                docHeight = sz.second
                                renderW = -1
                                renderH = -1
                                checkBrushSizeLimit()
                                triggerTimelapseCapture(isChanged = true, force = true)
                            }
                        }
                        // notifyLayerChanged 内部做 syncLayersFromNative/动画同步/渲染调度
                        notifyLayerChanged(forceThumbs = false, pixelChanged = true)
                        refreshSelection()
                        refreshUndoCounts()
                    }
                },
            ) {
                val available = if (isUndo) ReverieCoreBridge.canUndo() else ReverieCoreBridge.canRedo()
                if (!available) return@engineSync false
                // 历史回滚本身就是撤销栈操作, 不包宏; 协同期间引擎走 collabUndo/collabRedo
                if (isUndo) ReverieCoreBridge.undo() else ReverieCoreBridge.redo()
                stepped = true
                newSize = ReverieCoreBridge.docWidth() to ReverieCoreBridge.docHeight()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            if (!done) return PluginHostBridge.error(if (isUndo) "nothing to undo" else "nothing to redo")
            PluginHostBridge.ok(true)
        }
        "document.save" -> {
            // 保存落盘用户文件, 与导出同归 EXPORT 权限
            if (!require(PluginPermission.EXPORT)) return denied(PluginPermission.EXPORT)
            if (isCollabFullSaveRestricted()) {
                return PluginHostBridge.error("save restricted in collab")
            }
            // 复用手动保存路径异步落盘 (.revp, 阻塞进度/失败提示由 UI 呈现), ok 仅表示已发起
            val done = mainSync { saveProject(docName) {} }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "export.request" -> {
            if (!require(PluginPermission.EXPORT)) return denied(PluginPermission.EXPORT)
            val format = args.optString("format", "png").lowercase()
            if (format !in listOf("png", "jpg", "jpeg", "webp", "kra", "psd")) {
                return PluginHostBridge.error("unsupported format")
            }
            val done = mainSync { pluginExportRequest = format }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(null)
        }
        "selection.feather", "selection.grow", "selection.shrink", "selection.smooth" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            val px = args.optInt("radius", args.optInt("px", 0)).coerceIn(0, 250)
            if (px <= 0) return PluginHostBridge.error("radius/px must be > 0")
            // VM 动作包装: 引擎执行 + 主线程刷新蚂蚁线镜像
            val done = mainSync {
                when (method) {
                    "selection.feather" -> featherSelection(px)
                    "selection.grow" -> expandSelection(px)
                    "selection.shrink" -> contractSelection(px)
                    else -> smoothSelection(px)
                }
            }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "selection.save" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            val name = args.optString("name", "").ifBlank { null }
            val id = engineSync { ReverieCoreBridge.saveCurrentSelection(name) }
                ?: return PluginHostBridge.error("engine timeout")
            if (id < 0) return PluginHostBridge.error("no active selection")
            PluginHostBridge.ok(JSONObject().put("id", id))
        }
        "layers.setBlendMode" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val mode = args.optString("mode", "")
            if (mode.isBlank()) return PluginHostBridge.error("mode required")
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            if (!propsEditable(index)) return PluginHostBridge.error("layer not editable")
            val done = mainSync { setLayerBlendMode(index, mode) }
            if (!done) return PluginHostBridge.error("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "layers.setAlphaLocked", "layers.setClipped" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val flag = args.optBoolean("value", args.optBoolean("locked", args.optBoolean("clipped", false)))
            if (!indexValid(index)) return PluginHostBridge.error("layer index out of range")
            if (!propsEditable(index)) return PluginHostBridge.error("layer not editable")
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    if (method == "layers.setAlphaLocked") {
                        ReverieCoreBridge.setLayerAlphaLocked(index, flag)
                    } else {
                        ReverieCoreBridge.setLayerClipped(index, flag)
                    }
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        else -> PluginHostBridge.error("unknown method: $method")
    }
}

// ---------------------------------------------------------------- 脚本导出 (SAF 确认)

/** 消费 pluginExportRequest: 经 SAF 目标确认后导出当前文档 */
internal fun PaintViewModel.exportPluginDocumentToUri(uri: android.net.Uri, format: String) {
    if (!isAppContextReady()) return
    val context = appContext
    val ext = format.lowercase()
    val tempFile = java.io.File(context.cacheDir, "plugin_export_${System.currentTimeMillis()}.$ext")
    exportDocument(
        format = ext,
        targetFile = tempFile,
        onSuccess = { file ->
            viewModelScope.launch(Dispatchers.IO) {
                val ok = try {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { input -> input.copyTo(out) }
                    } != null
                } catch (_: Exception) {
                    false
                } finally {
                    file.delete()
                }
                withContext(Dispatchers.Main) {
                    showActionToast(if (ok) R.string.plugin_export_done else R.string.plugin_export_failed)
                }
            }
        },
        onError = {
            viewModelScope.launch(Dispatchers.Main) {
                showActionToast(R.string.plugin_export_failed)
            }
        },
    )
}

// ---------------------------------------------------------------- 线程桥 helpers

/** 在引擎线程同步执行 (有界等待); notify=true 时 after 刷新脏标记; afterMain 在主线程执行镜像更新 */
private fun <T> PaintViewModel.engineSync(
    notify: Boolean = false,
    timeoutMs: Long = 2500,
    afterMain: (() -> Unit)? = null,
    op: () -> T,
): T? {
    var out: T? = null
    val latch = CountDownLatch(1)
    runCore(
        render = false,
        after = {
            if (notify) notifyLayerChanged()
            afterMain?.invoke()
            latch.countDown()
        },
    ) { out = op() }
    latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    return out
}

private fun PaintViewModel.mainSync(timeoutMs: Long = 1500, op: () -> Unit): Boolean {
    val latch = CountDownLatch(1)
    mainHandler.post {
        op()
        latch.countDown()
    }
    return latch.await(timeoutMs, TimeUnit.MILLISECONDS)
}