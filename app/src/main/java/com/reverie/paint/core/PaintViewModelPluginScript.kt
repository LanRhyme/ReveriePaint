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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginScriptRuntime
import com.reverie.paint.model.CollabToolSupportPolicy
import com.reverie.paint.model.QuickActionCatalog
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
    val granted = plugin.granted
    val args = try {
        JSONObject(argsJson)
    } catch (_: Exception) {
        JSONObject()
    }

    fun denied(perm: PluginPermission) =
        PluginHostBridge.error("permission denied: ${perm.wireName}")

    fun require(perm: PluginPermission): Boolean = perm in granted

    return when (method) {
        // ---- 只读查询 ----
        "document.info" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            PluginHostBridge.ok(
                JSONObject()
                    .put("width", docWidth)
                    .put("height", docHeight)
                    .put("name", docName)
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
                ReverieCoreBridge.layerCount() - 1
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(JSONObject().put("index", index))
        }
        "layers.rename" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val name = args.optString("name", "")
            if (name.isBlank()) return PluginHostBridge.error("name required")
            if (!ensureCollabLayerPropsEditable(index)) return PluginHostBridge.error("layer not editable")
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
            if (!ensureCollabLayerEditable(index)) return PluginHostBridge.error("layer not editable")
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
            if (!ensureCollabLayerPropsEditable(index)) return PluginHostBridge.error("layer not editable")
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
            if (!ensureCollabLayerPropsEditable(index)) return PluginHostBridge.error("layer not editable")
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
            if (!ensureCollabLayerEditable(index)) return PluginHostBridge.error("layer not editable")
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    ReverieCoreBridge.mergeDown(index)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                syncLayersFromNative()
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "selection.selectAll", "selection.clear", "selection.invert" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            val ok = engineSync(notify = true) {
                when (method) {
                    "selection.selectAll" -> ReverieCoreBridge.selectAll()
                    "selection.clear" -> ReverieCoreBridge.clearSelection()
                    else -> ReverieCoreBridge.invertSelection()
                }
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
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
            if (!ensureCollabEditTargetsEditable(indices)) return PluginHostBridge.error("layer not editable")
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
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    ReverieCoreBridge.scaleImage(w, h, 0)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                true
            } ?: return PluginHostBridge.error("engine timeout")
            PluginHostBridge.ok(ok)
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

/** 在引擎线程同步执行 (有界等待); notify=true 时 after 刷新图层镜像/脏标记 */
private fun <T> PaintViewModel.engineSync(notify: Boolean = false, timeoutMs: Long = 2500, op: () -> T): T? {
    var out: T? = null
    val latch = CountDownLatch(1)
    runCore(
        render = false,
        after = {
            if (notify) notifyLayerChanged()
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