/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PaintViewModelPluginFilter.kt - 插件 Shader 滤镜会话编排 (ViewModel partial, AGENTS.md §6)
 *
 * 管线: beginFilterPreviewMulti 备份 → pluginShaderReadSource(引擎) → GL 渲染(独立线程)
 *       → pluginShaderWritePreview(引擎, 选区混合) → commitFilterMulti 单步撤销 / cancelFilterMulti 回滚
 * 预览串行化 (latest-state-wins): 同一时刻只有一帧在管线中, 中间改值合并为 pending 重请求
 */
package com.reverie.paint.core

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.PluginDiagnostics
import com.reverie.paint.core.plugin.PluginPixelRuntime
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginShaderRuntime
import com.reverie.paint.core.plugin.PluginWasmRuntime
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PluginFilterSession(
    val pluginId: String,
    val pluginName: String,
    val indices: IntArray,
)

internal var PaintViewModel.pluginFilterSession: PluginFilterSession? by mutableStateOf(null)
internal var PaintViewModel.pluginFilterPreviewOn: Boolean by mutableStateOf(true)
internal var PaintViewModel.pluginFilterSchema: PluginParamSchema by mutableStateOf(PluginParamSchema.EMPTY)
internal var PaintViewModel.pluginFilterValues: Map<String, PluginParamValue> by mutableStateOf(emptyMap())
internal var PaintViewModel.pluginShaderErrors: Map<String, String> by mutableStateOf(emptyMap())

// 会话级私有持有者 (单实例引擎假设, 同 PaintViewModelFilters 的 pending runnable 惯例)
private var pfRuntime: PluginPixelRuntime? = null
private var pfSrcBitmap: Bitmap? = null

// begin 的 IO 协程可能在 withContext 前被取消 (onCleared/文档切换),
// 已创建的运行时由此持有者兜底销毁, 防 GL/线程泄漏
@Volatile
private var pfPendingRuntime: PluginPixelRuntime? = null
private var pfBusy = false
private var pfPending = false
private var pfGeneration = 0
private var pfSeed = 0f

/** 启用且已授权 LAYER_WRITE 的像素滤镜插件 (Shader / WASM, 滤镜页插件入口列表) */
internal fun PaintViewModel.enabledPixelFilterPlugins(): List<InstalledPlugin> =
    installedPlugins.filter {
        !it.isBroken && it.enabled &&
            (it.manifest?.type == PluginType.FILTER_SHADER || it.manifest?.type == PluginType.PIXEL_WASM) &&
            PluginPermission.LAYER_WRITE in it.granted
    }

internal fun PaintViewModel.beginPluginFilter(pluginId: String, indices: IntArray) {
    if (!isAppContextReady()) return
    if (pluginFilterSession != null) return
    // 与内置滤镜会话互斥: 两者共用引擎 m_filterBackups 备份表, 交错会污染撤销/回滚
    if (isFilterAdjustActive) {
        showActionToast(R.string.plugin_filter_builtin_active)
        return
    }
    if (indices.isEmpty()) return
    if (!ensureCollabEditTargetsEditable(indices.toList())) return
    val plugin = installedPlugins.find { it.id == pluginId } ?: return
    val manifest = plugin.manifest ?: return
    val isWasm = manifest.type == PluginType.PIXEL_WASM
    if ((manifest.type != PluginType.FILTER_SHADER && !isWasm) || !plugin.enabled) return
    if (PluginPermission.LAYER_WRITE !in plugin.granted) {
        pluginPermissionPrompt = plugin
        return
    }
    // 大图像素预算: 超预算优雅拒绝, 避免全尺寸 Bitmap + GL 纹理 + 结果位图三重分配 OOM
    if (docWidth.toLong() * docHeight > PluginWasmRuntime.MAX_PIXELS) {
        PluginDiagnostics.log("filter.tooLarge", "id" to pluginId, "w" to docWidth, "h" to docHeight)
        showActionToast(R.string.plugin_filter_too_large)
        return
    }
    val beginGen = pluginDocGeneration
    viewModelScope.launch(Dispatchers.IO) {
        val runtime: PluginPixelRuntime? = if (isWasm) {
            val path = manifest.wasmPath
            val bytes = path?.let { PluginRepository.readEntryBytes(plugin, it, 16L * 1024 * 1024) }
            if (bytes == null) null else PluginWasmRuntime(bytes).also { it.start() }
        } else {
            val path = manifest.shaderPath
            val source = path?.let { PluginRepository.readEntryText(plugin, it, 256L * 1024) }
            if (source == null) null else PluginShaderRuntime(source).also { it.start() }
        }
        val schema = PluginRepository.loadParams(plugin)
        val values = PluginRepository.loadParamValues(prefs, plugin, schema)
        pfPendingRuntime = runtime
        withContext(Dispatchers.Main) {
            // 协程在途期间文档已切换: 丢弃旧会话意图, 销毁运行时
            if (beginGen != pluginDocGeneration) {
                pfPendingRuntime = null
                runtime?.destroy()
                return@withContext
            }
            if (runtime == null) {
                pfPendingRuntime = null
                showActionToast(R.string.plugin_shader_read_failed)
                return@withContext
            }
            if (pluginFilterSession != null) {
                pfPendingRuntime = null
                runtime.destroy()
                return@withContext
            }
            val w = docWidth
            val h = docHeight
            val src = try {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                null
            }
            if (src == null) {
                pfPendingRuntime = null
                runtime.destroy()
                PluginDiagnostics.log("filter.oom", "id" to pluginId, "w" to w, "h" to h)
                showActionToast(R.string.plugin_filter_too_large)
                return@withContext
            }
            pfPendingRuntime = null
            pfRuntime = runtime
            pfSeed = Math.random().toFloat()
            pfGeneration++
            pfBusy = false
            pfPending = false
            pfSrcBitmap = src
            pluginFilterSchema = schema
            pluginFilterValues = values
            pluginFilterPreviewOn = true
            pluginFilterSession = PluginFilterSession(pluginId, plugin.displayName, indices)
            PluginDiagnostics.log("filter.begin", "id" to pluginId, "layers" to indices.size)
            runCore(render = false) {
                ReverieCoreBridge.beginFilterPreviewMulti(indices)
            }
            requestPluginFilterPreview()
        }
    }
}

internal fun PaintViewModel.updatePluginFilterValue(key: String, value: PluginParamValue) {
    val s = pluginFilterSession ?: return
    val def = pluginFilterSchema.byKey[key] ?: return
    pluginFilterValues = pluginFilterValues + (key to def.coerce(value))
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, s.pluginId, pluginFilterValues)
    }
    requestPluginFilterPreview()
}

internal fun PaintViewModel.resetPluginFilterValues() {
    val s = pluginFilterSession ?: return
    pluginFilterValues = pluginFilterSchema.defaultValues()
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, s.pluginId, pluginFilterValues)
    }
    requestPluginFilterPreview()
}

internal fun PaintViewModel.togglePluginFilterPreview() {
    val s = pluginFilterSession ?: return
    val next = !pluginFilterPreviewOn
    pluginFilterPreviewOn = next
    pfGeneration++
    if (next) {
        runCore(render = false) {
            ReverieCoreBridge.beginFilterPreviewMulti(s.indices)
        }
        requestPluginFilterPreview()
    } else {
        runCore(after = { notifyLayerChanged() }) {
            ReverieCoreBridge.cancelFilterMulti(s.indices)
        }
    }
}

internal fun PaintViewModel.requestPluginFilterPreview() {
    val s = pluginFilterSession ?: return
    val runtime = pfRuntime ?: return
    val src = pfSrcBitmap ?: return
    if (s.indices.isEmpty()) return
    if (!pluginFilterPreviewOn || runtime.isFailed) return
    if (pfBusy) {
        pfPending = true
        return
    }
    pfBusy = true
    val gen = ++pfGeneration
    val schema = pluginFilterSchema
    val values = pluginFilterValues
    val seed = pfSeed
    // 逐层 read/render/write: 多选时不能把第一层结果覆盖到其余层
    runCore(after = {
        pfBusy = false
        if (pfPending) {
            pfPending = false
            requestPluginFilterPreview()
        }
    }) {
        if (gen != pfGeneration) return@runCore
        for (index in s.indices) {
            if (!ReverieCoreBridge.pluginShaderReadSource(index, src)) continue
            val result = runtime.renderBlocking(src, schema, values, seed)
            if (result == null) {
                val err = runtime.compileError
                mainHandler.post {
                    if (err != null) {
                        pluginShaderErrors = pluginShaderErrors + (s.pluginId to err)
                        showActionToast(R.string.plugin_shader_compile_failed)
                    }
                }
                break
            }
            ReverieCoreBridge.pluginShaderWritePreview(intArrayOf(index), result)
        }
    }
}

/** 提交: 先同步落最终 shader 结果, 再包成单步撤销 (与内置滤镜 commit 语义一致) */
internal fun PaintViewModel.commitPluginFilter() {
    val s = pluginFilterSession ?: return
    val runtime = pfRuntime ?: return
    val src = pfSrcBitmap ?: return
    if (s.indices.isEmpty()) {
        cancelPluginFilter()
        return
    }
    val schema = pluginFilterSchema
    val values = pluginFilterValues
    val seed = pfSeed
    pfGeneration++
    pfPending = false
    // 运行时已隔离 (编译失败/超预算/超时): 像素未改动, 走回滚而非提交空撤销
    val failed = runtime.isFailed
    val previewWasOn = pluginFilterPreviewOn
    runCore(after = {
        notifyLayerChanged()
        com.reverie.paint.core.plugin.PluginEvents.post("filter.committed", s.pluginName)
        clearPluginFilterSession()
    }) {
        if (failed) {
            ReverieCoreBridge.cancelFilterMulti(s.indices)
        } else {
            // 预览关闭时像素已回滚: 重建备份后再落最终结果, 否则 commit 静默无效果
            if (!previewWasOn) ReverieCoreBridge.beginFilterPreviewMulti(s.indices)
            for (index in s.indices) {
                if (!ReverieCoreBridge.pluginShaderReadSource(index, src)) continue
                val result = runtime.renderBlocking(src, schema, values, seed)
                if (result != null) {
                    ReverieCoreBridge.pluginShaderWritePreview(intArrayOf(index), result)
                }
            }
            ReverieCoreBridge.commitFilterMulti(s.indices, s.pluginName)
        }
    }
    PluginDiagnostics.log("filter.commit", "id" to s.pluginId, "failed" to failed)
}

internal fun PaintViewModel.cancelPluginFilter() {
    val s = pluginFilterSession ?: return
    pfGeneration++
    pfPending = false
    runCore(after = {
        notifyLayerChanged()
        clearPluginFilterSession()
    }) {
        ReverieCoreBridge.cancelFilterMulti(s.indices)
    }
    PluginDiagnostics.log("filter.cancel", "id" to s.pluginId)
}

internal fun PaintViewModel.clearPluginFilterSession() {
    pluginFilterSession = null
    pluginFilterSchema = PluginParamSchema.EMPTY
    pluginFilterValues = emptyMap()
    pluginFilterPreviewOn = true
    val src = pfSrcBitmap
    pfSrcBitmap = null
    val owner = pfRuntime ?: pfPendingRuntime
    if (src != null) {
        if (owner != null) owner.recycleSource(src) else src.recycle()
    }
    pfPendingRuntime?.destroy()
    pfPendingRuntime = null
    pfRuntime?.destroy()
    pfRuntime = null
    pfBusy = false
    pfPending = false
}

/** 文档切换/退出时调用 (resetPluginRuntimeState → teardownPluginRuntimes) */
internal fun PaintViewModel.teardownPluginFilterSession() {
    val s = pluginFilterSession
    pfGeneration++
    if (s != null) {
        runCore(render = false) {
            ReverieCoreBridge.cancelFilterMulti(s.indices)
        }
    }
    // 无条件清理: begin 的 IO 协程在途时 pfPendingRuntime 也须销毁
    clearPluginFilterSession()
}