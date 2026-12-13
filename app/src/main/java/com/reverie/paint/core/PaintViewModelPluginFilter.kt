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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class PluginFilterSession(
    val pluginId: String,
    val pluginName: String,
    val indices: IntArray,
    val isWasm: Boolean = false,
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

/** 链在 GL/引擎线程判失效时读它, 故必须 volatile (写侧全在主线程) */
@Volatile
private var pfGeneration = 0
private var pfSeed = 0f

/** 会话镜像: 链与写回守卫读它, 不跨线程读 Compose 快照状态 */
@Volatile
private var pfSessionMirror: PluginFilterSession? = null

/** 提交在途: 期间冻结参数/预览开关/预览重算, 否则代际被顶掉会让提交链中止却仍提交最后一次预览的像素 */
private var pfCommitting = false

/** 提交请求在预览链在途时挂起: 链收尾后再提交, 避免两条链同时读写同一 src/结果位图 */
private var pfPendingCommit = false

/** 单层写回目标 (复用单元素数组, 避免每层每帧分配) */
private val pfWriteTargets = IntArray(1)

/** 逐层管线结果: 失败 / 中止 (会话已失效, 不得提交) / 实际写出的层数 */
private class PluginFilterChainResult(val error: String?, val aborted: Boolean, val written: Int)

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
                showActionToast(if (isWasm) R.string.plugin_wasm_read_failed else R.string.plugin_shader_read_failed)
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
            pluginFilterSession = PluginFilterSession(pluginId, plugin.displayName, indices, isWasm = isWasm)
            pfSessionMirror = pluginFilterSession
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
    if (pfCommitting) return
    val def = pluginFilterSchema.byKey[key] ?: return
    val next = pluginFilterValues + (key to def.coerce(value))
    pluginFilterValues = next
    schedulePluginParamPersist(s.pluginId, next)
    requestPluginFilterPreview()
}

internal fun PaintViewModel.resetPluginFilterValues() {
    val s = pluginFilterSession ?: return
    if (pfCommitting) return
    val defaults = pluginFilterSchema.defaultValues()
    pluginFilterValues = defaults
    cancelPluginParamPersist(s.pluginId)
    if (isAppContextReady()) {
        PluginRepository.saveParamValues(prefs, s.pluginId, defaults)
    }
    requestPluginFilterPreview()
}

internal fun PaintViewModel.togglePluginFilterPreview() {
    val s = pluginFilterSession ?: return
    if (pfCommitting) return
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
    if (pfCommitting) return
    if (pfBusy) {
        pfPending = true
        return
    }
    pfBusy = true
    val gen = ++pfGeneration
    val schema = pluginFilterSchema
    val values = pluginFilterValues
    val seed = pfSeed
    // 逐层 read(引擎线程) → render(插件线程) → write(引擎线程): 渲染不占引擎线程, 卡死的插件只拖住自己
    renderPluginFilterLayers(s, runtime, src, schema, values, seed, gen) { res ->
        // 旧链的迟到回调: 会话已清/已换或代际已顶掉, 不得动新会话的忙碌位与错误徽标,
        // 也不得在取消回滚之后重起一条链 (否则预览像素会写进已回滚的图层且无撤销项)
        if (pfSessionMirror !== s || gen != pfGeneration) return@renderPluginFilterLayers
        if (res.error != null) {
            pluginShaderErrors = pluginShaderErrors + (s.pluginId to res.error)
            showActionToast(if (s.isWasm) R.string.plugin_wasm_compile_failed else R.string.plugin_shader_compile_failed)
        }
        pfBusy = false
        if (pfPendingCommit) {
            pfPendingCommit = false
            commitPluginFilter()
            return@renderPluginFilterLayers
        }
        if (pfPending && !pfCommitting) {
            pfPending = false
            requestPluginFilterPreview()
        }
    }
}

/** 单层渲染看门狗: 插件线程卡死 (GL 死循环/无返回) 时隔离该插件, 不让预览链永久挂起 */
private const val PF_RENDER_WATCHDOG_MS = 6_000L

/**
 * 逐层管线: 引擎线程读源 → 插件工作线程渲染 → 引擎线程写回
 *
 * 渲染走 renderAsync, 引擎线程全程不阻塞; 任一层失败/超时即终止整条链并回调结果,
 * 结果区分"失败 / 中止 (代际或会话已失效, 调用方不得提交) / 实际写出的层数"
 */
private fun PaintViewModel.renderPluginFilterLayers(
    s: PluginFilterSession,
    runtime: PluginPixelRuntime,
    src: Bitmap,
    schema: PluginParamSchema,
    values: Map<String, PluginParamValue>,
    seed: Float,
    gen: Int,
    onFinished: (PluginFilterChainResult) -> Unit,
) {
    val indices = s.indices
    val chainDone = AtomicBoolean(false)
    val written = AtomicInteger(0)
    var layer = 0

    fun finish(error: String?, aborted: Boolean) {
        if (chainDone.compareAndSet(false, true)) {
            val count = written.get()
            mainHandler.post { onFinished(PluginFilterChainResult(error, aborted, count)) }
        }
    }

    fun stale(): Boolean = chainDone.get() || gen != pfGeneration || pfSessionMirror !== s

    fun next() {
        if (stale()) {
            finish(null, true)
            return
        }
        if (layer >= indices.size) {
            finish(null, false)
            return
        }
        val index = indices[layer]
        var read = false
        runCore(render = false, after = {
            if (stale()) {
                finish(null, true)
                return@runCore
            }
            if (!read) {
                // 该层读不到 (已删除/不可编辑): 跳过并记诊断; 全跳过时提交侧按"零写出"回滚
                PluginDiagnostics.log("filter.readSkip", "id" to s.pluginId, "layer" to index)
                layer++
                next()
                return@runCore
            }
            val layerDone = AtomicBoolean(false)
            val watchdog = Runnable {
                if (layerDone.compareAndSet(false, true)) {
                    // 会话已失效时不是插件卡死, 而是这条链本就该停: 按中止上报, 免得给已结束的会话挂徽标
                    if (stale()) {
                        finish(null, true)
                    } else {
                        PluginDiagnostics.log("filter.renderWatchdog", "id" to s.pluginId)
                        finish("render timed out (plugin isolated)", false)
                    }
                }
            }
            mainHandler.postDelayed(watchdog, PF_RENDER_WATCHDOG_MS)
            runtime.renderAsync(src, schema, values, seed) { result ->
                if (!layerDone.compareAndSet(false, true)) return@renderAsync
                mainHandler.removeCallbacks(watchdog)
                if (stale()) {
                    finish(null, true)
                    return@renderAsync
                }
                if (result == null) {
                    finish(runtime.compileError ?: "render failed", false)
                    return@renderAsync
                }
                // 写回必须触发重绘 (render = true): 预览期间没有触摸事件, 不排渲染的话画布不会刷新,
                // 拖参数时看不到预览效果 (旧同步实现在 op 末尾统一排一次渲染)
                runCore(render = true, after = {
                    layer++
                    next()
                }) {
                    if (gen == pfGeneration && pfSessionMirror === s) {
                        pfWriteTargets[0] = index
                        if (ReverieCoreBridge.pluginShaderWritePreview(pfWriteTargets, result)) {
                            written.incrementAndGet()
                        } else {
                            PluginDiagnostics.log("filter.writeSkip", "id" to s.pluginId, "layer" to index)
                        }
                    }
                }
            }
        }) {
            read = ReverieCoreBridge.pluginShaderReadSource(index, src)
        }
    }

    next()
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
    if (pfCommitting) return
    flushPluginParamPersist(s.pluginId)
    // 在途预览链仍占着插件线程并读写同一份 src/结果位图: 顶掉代际只能让它的回调不写回,
    // 挡不住正在跑的渲染, 故先挂起提交, 等链收尾 (onFinished) 再提交
    if (pfBusy) {
        pfPendingCommit = true
        return
    }
    pfPendingCommit = false
    val schema = pluginFilterSchema
    val values = pluginFilterValues
    val seed = pfSeed
    // 提交在途期间冻结参数与预览开关: 否则预览链会顶掉提交链的代际, 提交侧却仍提交最后一次预览的像素
    pfCommitting = true
    pfGeneration++
    pfPending = false
    val gen = pfGeneration
    // 运行时已隔离 (编译失败/超预算/超时): 像素未改动, 走回滚而非提交空撤销
    if (runtime.isFailed) {
        runCore(after = {
            notifyLayerChanged()
            clearPluginFilterSession()
        }) {
            ReverieCoreBridge.cancelFilterMulti(s.indices)
        }
        PluginDiagnostics.log("filter.commit", "id" to s.pluginId, "failed" to true)
        return
    }
    // 预览关闭时像素已回滚: 重建备份后再落最终结果, 否则 commit 静默无效果
    if (!pluginFilterPreviewOn) {
        runCore(render = false) {
            ReverieCoreBridge.beginFilterPreviewMulti(s.indices)
        }
    }
    renderPluginFilterLayers(s, runtime, src, schema, values, seed, gen) { res ->
        // 链跑完到回调之间会话可能已取消/切文档: 引擎备份已被回滚, 再提交只会误报 committed 事件
        if (pfSessionMirror !== s || gen != pfGeneration) {
            PluginDiagnostics.log("filter.commitAborted", "id" to s.pluginId)
            return@renderPluginFilterLayers
        }
        pfCommitting = false
        // 中止 = 取消/切换文档已负责回滚与会话清理, 再提交就是把预览残留像素写进撤销栈
        if (res.aborted) {
            PluginDiagnostics.log("filter.commitAborted", "id" to s.pluginId)
            return@renderPluginFilterLayers
        }
        if (res.error != null || res.written == 0) {
            if (res.error != null) {
                pluginShaderErrors = pluginShaderErrors + (s.pluginId to res.error)
            }
            PluginDiagnostics.log(
                "filter.commitFailed",
                "id" to s.pluginId,
                "written" to res.written,
                "err" to (res.error ?: "-"),
            )
            runCore(after = {
                notifyLayerChanged()
                clearPluginFilterSession()
            }) {
                ReverieCoreBridge.cancelFilterMulti(s.indices)
            }
            return@renderPluginFilterLayers
        }
        runCore(after = {
            notifyLayerChanged()
            com.reverie.paint.core.plugin.PluginEvents.post("filter.committed", s.pluginName)
            clearPluginFilterSession()
        }) {
            ReverieCoreBridge.commitFilterMulti(s.indices, s.pluginName)
        }
    }
    PluginDiagnostics.log("filter.commit", "id" to s.pluginId, "failed" to false)
}

internal fun PaintViewModel.cancelPluginFilter() {
    val s = pluginFilterSession ?: return
    flushPluginParamPersist(s.pluginId)
    pfGeneration++
    pfPending = false
    pfPendingCommit = false
    runCore(after = {
        notifyLayerChanged()
        clearPluginFilterSession()
    }) {
        ReverieCoreBridge.cancelFilterMulti(s.indices)
    }
    PluginDiagnostics.log("filter.cancel", "id" to s.pluginId)
}

internal fun PaintViewModel.clearPluginFilterSession() {
    pluginFilterSession?.let { flushPluginParamPersist(it.pluginId) }
    pluginFilterSession = null
    pfSessionMirror = null
    pluginFilterSchema = PluginParamSchema.EMPTY
    pluginFilterValues = emptyMap()
    pluginFilterPreviewOn = true
    // 编译错误是会话级诊断: 会话结束即清, 免得重装/换文档后还挂着上一次的失败徽标
    pluginShaderErrors = emptyMap()
    val src = pfSrcBitmap
    pfSrcBitmap = null
    val owners = listOfNotNull(pfRuntime, pfPendingRuntime).distinct()
    pfRuntime = null
    pfPendingRuntime = null
    if (owners.isEmpty()) {
        src?.recycle()
    } else {
        // 回收与销毁都排在引擎队列之后: 在途的 pluginShaderReadSource 仍可能往位图里写像素,
        // 而 destroy 会关掉工作线程 (之后 recycleSource 只能主线程直接回收, 可能撞上在途 render)
        runCore(render = false, after = {
            src?.let { owners.first().recycleSource(it) }
            owners.forEach { it.destroy() }
        }) { }
    }
    pfBusy = false
    pfPending = false
    pfCommitting = false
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