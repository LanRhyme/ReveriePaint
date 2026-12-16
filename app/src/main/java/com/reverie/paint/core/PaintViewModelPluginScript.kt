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
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.core.plugin.PluginHostBridge
import com.reverie.paint.core.plugin.PluginHostContext
import com.reverie.paint.core.plugin.PluginHostMethods
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.core.plugin.PluginRunContext
import com.reverie.paint.core.plugin.PluginScriptRuntime
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.core.plugin.JobScheduler
import com.reverie.paint.core.plugin.netFingerprintOf
import com.reverie.paint.core.plugin.resetPluginGestureSuppressions
import com.reverie.paint.core.plugin.resetPluginViewHolds
import com.reverie.paint.model.CollabToolSupportPolicy
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.Tool
import com.reverie.paint.model.plugin.PluginManifest
import com.reverie.paint.model.plugin.PluginPalettePack
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginParamValueCodec
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.sin

internal var PaintViewModel.pluginScriptBusy: Boolean
    get() = pluginScriptState.pluginScriptBusy
    set(value) { pluginScriptState.pluginScriptBusy = value }
internal var PaintViewModel.pluginScriptLastResult: String?
    get() = pluginScriptState.pluginScriptLastResult
    set(value) { pluginScriptState.pluginScriptLastResult = value }

/**
 * 脚本入口函数名 (单插件多动作): 动作发起方在 [executePluginScript] 前写入,
 * 执行结束清空; null/空白回落默认入口 "main"。不改变 executePluginScript 既有签名。
 */
internal var PaintViewModel.pluginScriptEntry: String?
    get() = pluginScriptState.pluginScriptEntry
    set(value) { pluginScriptState.pluginScriptEntry = value }

/** 脚本请求导出 (EXPORT 权限): 由 UI 宿主消费并走 SAF 确认 */
internal var PaintViewModel.pluginExportRequest: String?
    get() = pluginScriptState.pluginExportRequest
    set(value) { pluginScriptState.pluginExportRequest = value }

/** 导出请求是否已被宿主弹过 SAF: 页面重挂载 (旋转/切回) 时不得重复弹窗 */
internal var PaintViewModel.pluginExportRequestConsumed: Boolean
    get() = pluginScriptState.pluginExportRequestConsumed
    set(value) { pluginScriptState.pluginExportRequestConsumed = value }

/** 授权变更作用于同一安装目录中的所有插件运行时，文档和脚本序号则按 ViewModel 隔离。 */
private object PluginRunGuards {
    @Volatile var authEpoch: Int = 0
}

/**
 * 授权纪元: 插件启停/授权/安装/卸载任一变化即自增。
 *
 * 同步桥在闭包内复核它, 授权集在途被改 (停用/卸载/改授权) 时正在跑的多段操作立刻中止,
 * 避免"停用瞬间已在途的 pixels.write 仍把像素落到图层上"。
 * 后台路径只读，不参与守卫自校验。
 */
internal fun currentPluginAuthEpoch(): Int = PluginRunGuards.authEpoch

internal fun bumpPluginAuthEpoch() {
    PluginRunGuards.authEpoch++
    // 插件启停/授权/安装/卸载任一变化: 插件置位的视图保持态 (旋转/抓手) 必须一并收回,
    // 否则停用后画布会卡在旋转态 (见 PluginHostView.kt)
    resetPluginViewHolds()
    // 手势屏蔽是**声明式**的 (例如"橡皮/液化下不吸色"), 不是会话状态: 这里**不能**清。
    // 插件列表刷新 (打开插件管理页) 也会 bump 授权纪元, 清掉会让屏蔽在用户只是打开管理页时
    // 静默失效; 而且插件没有"列表刷新"事件, 没法自己补回来。
    // 真正的清理点挂在停用 / 卸载 / 覆盖升级三处, 且只清那一个插件 (见 PluginHostGesture.kt)。
}

/** 文档代际: 每次文档切换/新建/回主页递增, 用于拦截跨文档的脚本异步写操作 */
internal var PaintViewModel.pluginDocGeneration: Int
    get() = pluginScriptState.docGeneration
    set(value) {
        pluginScriptState.docGeneration = value
        // 换文档后上一个会话的保持态不得带进新文档
        resetPluginViewHolds()
        // 手势屏蔽与文档无关 (它是输入行为偏好), 换文档**不清**: 插件没有文档切换事件,
        // 清了就等于静默失效且无法自愈。
    }

private var PaintViewModel.pluginScriptDocGen: Int
    get() = pluginScriptState.scriptDocGen
    set(value) { pluginScriptState.scriptDocGen = value }

/**
 * 运行序号: 每次脚本/控制台运行与每次会话重置自增
 *
 * 令牌写进 JS 工作线程的 ThreadLocal, 分发层按令牌识别调用归属; 仅靠文档代际不够 ——
 * 新运行会重设代际, 旧文档里仍在跑的脚本就能借新代际通过守卫并写进新文档
 */
internal var PaintViewModel.pluginScriptRunSeq: Long
    get() = pluginScriptState.runSeq
    set(value) { pluginScriptState.runSeq = value }

/**
 * 开启一次脚本/控制台/控件树运行: 自增令牌并对齐代际守卫与事件下限。
 *
 * 与 WebView 宿主调用完全解耦: WebView 调用走独立的 [webViewCallContext] (固定挂载代际与事件下限)
 * 且跳过 runSeq 校验, 故本函数推进 [pluginScriptRunSeq] / [pluginScriptEventFloor] 不会误杀在途的
 * WebView 宿主调用, 反之 WebView 调用也不会推进 runSeq 误杀并发脚本/控制台/面板运行。
 */
internal fun PaintViewModel.beginPluginRun(): Long {
    val token = ++pluginScriptRunSeq
    pluginScriptDocGen = pluginDocGeneration
    pluginScriptEventFloor = PluginEvents.latestSeq()
    return token
}

/** 单次宿主调用 (WebView 桥 / 定时任务) 的线程上下文: 仅绑定当前调用线程, 独立于 QuickJS 脚本的 runSeq/eventFloor */
private data class WebViewCallContext(
    val docGen: Int,
    val eventFloor: Long,
)

private val webViewCallContext = ThreadLocal<WebViewCallContext>()
private val webViewCallActive = AtomicBoolean(false)

/**
 * 定时任务 (jobs.after) 宿主调用在途: 与 [webViewCallActive] **相互独立**, 两者可并发进入分发层。
 *
 * 两条入口不共用锁 (见 [jobDispatchLock]), 各自只串行化自己那一类调用; 脚本/控制台/控件树运行
 * 必须同时对两者让路, 故忙碌判断一律读 [pluginWebViewCallActive] (已含本标志)。
 */
private val jobCallActive = AtomicBoolean(false)

/**
 * 任一宿主调用在途 (WebView 桥 **或** 定时任务): 脚本/控制台/控件树运行必须让路。
 * 宿主调用与脚本运行共用引擎滤镜备份表与撤销栈, 交错会让备份表污染、撤销栈错乱。
 *
 * 名字沿用既有导出名 (控制台与控件树入口按它判忙), 语义已扩到两类宿主调用;
 * WebView 桥与定时任务之间**不**互斥, 二者的安全靠引擎线程串行 + 每个引擎 op 内自洽的滤镜三步协议保证
 * (见 [invokePluginHostFromJob] 的说明)。
 */
internal val PaintViewModel.pluginWebViewCallActive: Boolean
    get() = webViewCallActive.get() || jobCallActive.get()

/** 同步桥失败时的错误信封: 代际已变说明跨文档, 令牌失配说明本次运行已被取代, 都不伪装成超时 */
internal fun PaintViewModel.pluginSyncFailure(what: String): String {
    val wvCtx = webViewCallContext.get()
    if (wvCtx != null) {
        return if (wvCtx.docGen != pluginDocGeneration) {
            PluginHostBridge.error("document changed during plugin session")
        } else {
            PluginHostBridge.error(what)
        }
    }
    return when {
        pluginScriptDocGen != pluginDocGeneration ->
            PluginHostBridge.error("document changed during script run")
        PluginRunContext.token.get()?.let { it != pluginScriptRunSeq } == true ->
            PluginHostBridge.error("script run superseded")
        else -> PluginHostBridge.error(what)
    }
}

/**
 * WebView 宿主调用串行锁: 必须有界等待。
 * 抢不到就按"宿主忙"处理, 不允许无界 synchronized 把主线程的 WebView 同步桥冻住 → ANR。
 */
private val webViewBridgeLock = java.util.concurrent.locks.ReentrantLock()
private const val WEBVIEW_BRIDGE_LOCK_TIMEOUT_MS = 2_000L

/**
 * 定时任务 (jobs.after) 专用派发锁: 与 [webViewBridgeLock] **完全独立**, 两条入口互不阻塞。
 *
 * 定时任务排 engineSync 类方法 (filter.* / transform.* / selection.color.* / adjust.* / layers.*) 单次可达 5~8s;
 * 若与主线程的 WebView 同步桥共用一把锁, 定时任务期间用户点插件面板只能一直拿到 "host busy"。
 * 同样用有界 tryLock: 抢不到按"宿主忙"处理, 由 JobScheduler 侧的有界重试兜底。
 *
 * 定时任务自身另有 NetExecutors.dispatch 单线程串行, 这把锁只做"二次保险 + 语义显式化"。
 */
private val jobDispatchLock = java.util.concurrent.locks.ReentrantLock()
private const val JOB_DISPATCH_LOCK_TIMEOUT_MS = 2_000L

/**
 * 沙盒 WebView 面板/对话框专用宿主 API 桥 (JavaBridge 或 IO 协程后台线程调用)
 *
 * 复用 dispatchPluginHostApi 全部权限门控/单步撤销/协同守卫/诊断日志:
 * - 不调用 [beginPluginRun], 不改写 [pluginScriptRunSeq]/[pluginScriptEventFloor], 避免覆盖 WebView 的事件起点
 *   或误杀并发 QuickJS 脚本/控制台/控件树运行
 * - 通过 [webViewBridgeLock] + [webViewCallActive] 串行化, 并在每次 engineSync/mainSync/mainRead 持续核对
 *   [docGen] == [pluginDocGeneration], 切文档后立刻中止在途写入
 */
internal fun PaintViewModel.invokePluginHostFromWebView(
    pluginId: String,
    docGen: Int,
    method: String,
    argsJson: String,
    eventFloor: Long = 0L,
): String {
    if (!isAppContextReady()) return PluginHostBridge.error("app not ready")
    if (docGen != pluginDocGeneration) {
        return PluginHostBridge.error("document changed during plugin session")
    }
    if (pluginScriptBusy || pluginConsoleBusy) {
        return PluginHostBridge.error("host busy")
    }
    val locked = try {
        webViewBridgeLock.tryLock(WEBVIEW_BRIDGE_LOCK_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
    if (!locked) return PluginHostBridge.error("host busy")
    return try {
        if (docGen != pluginDocGeneration) {
            return PluginHostBridge.error("document changed during plugin session")
        }
        if (pluginScriptBusy || pluginConsoleBusy) {
            return PluginHostBridge.error("host busy")
        }
        webViewCallActive.set(true)
        webViewCallContext.set(WebViewCallContext(docGen = docGen, eventFloor = eventFloor))
        try {
            dispatchPluginHostApi(
                pluginId = pluginId,
                method = method,
                argsJson = argsJson,
                eventFloorOverride = eventFloor,
                skipRunSeqCheck = true,
            )
        } catch (e: Exception) {
            PluginDiagnostics.log("webview.hostErr", "plugin" to pluginId, "method" to method, "msg" to e.message)
            PluginHostBridge.error(e.message ?: e.javaClass.simpleName)
        } finally {
            webViewCallContext.remove()
            webViewCallActive.set(false)
        }
    } finally {
        webViewBridgeLock.unlock()
        scheduleDrainPendingSurfaceActions()
    }
}

/**
 * 定时任务 (jobs.after) 专用宿主 API 桥 (跑在 NetExecutors.dispatch 单线程, 绝不进主线程)
 *
 * 语义与 [invokePluginHostFromWebView] 一致 —— 同样的文档代际校验 (入参 + 持锁后各复核一次)、同样的
 * 脚本/控制台忙碌互斥、同样复用 [webViewCallContext] 让 [pluginSyncFailure] 正确归因到"插件会话"而不是
 * "脚本运行", 同样跳过 runSeq 校验 (不调用 [beginPluginRun], 不推进 [pluginScriptRunSeq]/[pluginScriptEventFloor],
 * 免得误杀并发脚本运行, 也免得被新脚本运行顶掉)。
 *
 * 与 WebView 入口的两点差异:
 * - 用**独立的锁** [jobDispatchLock], 不抢 [webViewBridgeLock]: 定时任务排 engineSync 类方法 (5~8s) 时,
 *   主线程的 WebView 同步桥不再被一起挡成 "host busy"
 * - 用**独立的在途标志** [jobCallActive], **不**置 [webViewCallActive]: 两条入口可以并发进入分发层
 *
 * 并发安全性 (WebView 桥 ∥ 定时任务):
 * - 所有引擎写操作仍经 [engineSync] 排进**同一个引擎线程**串行执行, 两个 op 不会交错
 * - 插件侧所有 beginUndoMacro/endUndoMacro 与滤镜三步协议 (begin → apply/write → commit/cancel)
 *   都在**同一个引擎 op 内**开合, 跨 op 不留半状态, 故撤销栈与 m_filterBackups 不会被对方看到半成品
 * - 残留缺口 (未在本改动内修, 见交付说明): blockReason / sessionBusyLive / pluginGeometryBlockReason
 *   只复核 **UI 会话** (pluginFilterSession / isFilterAdjustActive / isHistoryBlockedByTransform),
 *   并不感知"另一条插件派发在途"; filterPreviewActive() 引擎真身复核也只覆盖 filter.applyType / filter.curves
 */
internal fun PaintViewModel.invokePluginHostFromJob(
    pluginId: String,
    docGen: Int,
    method: String,
    argsJson: String,
    eventFloor: Long = 0L,
): String {
    if (!isAppContextReady()) return PluginHostBridge.error("app not ready")
    if (docGen != pluginDocGeneration) {
        return PluginHostBridge.error("document changed during plugin session")
    }
    if (pluginScriptBusy || pluginConsoleBusy) {
        return PluginHostBridge.error("host busy")
    }
    val locked = try {
        jobDispatchLock.tryLock(JOB_DISPATCH_LOCK_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
    if (!locked) return PluginHostBridge.error("host busy")
    return try {
        // 排队期间文档可能已切换 / 脚本可能刚起跑: 持锁后必须再复核一次
        if (docGen != pluginDocGeneration) {
            return PluginHostBridge.error("document changed during plugin session")
        }
        if (pluginScriptBusy || pluginConsoleBusy) {
            return PluginHostBridge.error("host busy")
        }
        jobCallActive.set(true)
        webViewCallContext.set(WebViewCallContext(docGen = docGen, eventFloor = eventFloor))
        try {
            dispatchPluginHostApi(
                pluginId = pluginId,
                method = method,
                argsJson = argsJson,
                eventFloorOverride = eventFloor,
                skipRunSeqCheck = true,
            )
        } catch (e: Exception) {
            PluginDiagnostics.log("job.hostErr", "plugin" to pluginId, "method" to method, "msg" to e.message)
            PluginHostBridge.error(e.message ?: e.javaClass.simpleName)
        } finally {
            // 单线程 executor 会复用这条线程: 必须 remove, 否则上下文泄漏给下一次定时派发
            webViewCallContext.remove()
            jobCallActive.set(false)
        }
    } finally {
        jobDispatchLock.unlock()
        scheduleDrainPendingSurfaceActions()
    }
}

private fun PaintViewModel.scheduleDrainPendingSurfaceActions() {
    if (pluginSurfacesState.hasPendingSurfaceActions && !pluginWebViewCallActive) {
        mainHandler.post { drainNextPendingSurfaceAction() }
    }
}

/** 当前插件工具 (Tool.PLUGIN) 选中的脚本插件 id */
internal var PaintViewModel.activePluginToolId: String?
    get() = pluginScriptState.activePluginToolId
    set(value) { pluginScriptState.activePluginToolId = value }

/** 本次脚本/控制台运行的事件拉取下限: 之前的会话历史 (含其它文档名) 一律不可见 */
private var PaintViewModel.pluginScriptEventFloor: Long
    get() = pluginScriptState.eventFloor
    set(value) { pluginScriptState.eventFloor = value }

/** 可作为工具注册的插件: 启用且已授权的脚本插件 (宏工具, 不落笔) */
internal fun PaintViewModel.pluginToolCandidates(): List<InstalledPlugin> =
    installedPlugins.filter {
        !it.isBroken && it.enabled && it.manifest?.type == PluginType.SCRIPT_JS &&
            PluginPermission.LAYER_WRITE in it.granted
    }

/** 旧入口 (按插件选工具): 落到该插件声明的第一个工具; 插件没声明 tools[] 就没有工具可选 */
internal fun PaintViewModel.selectPluginTool(id: String) {
    val first = pluginTools.firstOrNull { it.pluginId == id } ?: return
    selectPluginToolKey(first.key)
}

private const val SCRIPT_MEMORY_LIMIT = 32L * 1024 * 1024
private const val SCRIPT_STACK_LIMIT = 1L * 1024 * 1024
private const val SCRIPT_EVAL_TIMEOUT_MS = 5_000L
private const val SCRIPT_CALL_TIMEOUT_MS = 10_000L

/** 插件私有 KV: prefs 键前缀与配额 (键 ≤64 字符 / 单值 ≤8KB / 单插件序列化 ≤64KB) */
private const val PLUGIN_STORE_KEY_PREFIX = "plugin_store_"
private const val PLUGIN_STORE_KEY_MAX = 64
private const val PLUGIN_STORE_VALUE_MAX_BYTES = 8 * 1024
private const val PLUGIN_STORE_QUOTA_BYTES = 64 * 1024
private const val PLUGIN_EVENT_POLL_MAX = 64

/** 脚本可创建的存储选区上限 (引擎侧存量, 与 UI 共享同一份) */
private const val PLUGIN_STORED_SELECTION_MAX = 16

/** 变换工具临时暂存选区的名字前缀 (对脚本不可见, 与 UI 列表同一过滤口径) */
private const val PLUGIN_TRANSIENT_SELECTION_PREFIX = "__transient_transform_stash_"

/** 引擎内置滤镜 id 上限 (ReverieCoreFilters.cpp applyFilterMulti: 0 灰度 / 1 反相 / 2 模糊 / 3 锐化) */
private const val PLUGIN_FILTER_ID_MAX = 3

/** 图层颜色标签上限 (与图层面板同一组标签: 0 = 无标签) */
private const val PLUGIN_COLOR_LABEL_MAX = 8

/** 单次调用的图层索引个数上限 (每个索引都要一次引擎往返校验, 不设上限可被脚本放大成引擎线程压力) */
private const val PLUGIN_INDICES_MAX = 64
private val PLUGIN_HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")

// ---------------------------------------------------------------- 执行入口

internal fun PaintViewModel.executePluginScript(
    id: String,
    explicitEntry: String? = null,
    valuesOverride: Map<String, PluginParamValue>? = null,
) {
    val entry = explicitEntry?.trim()?.ifEmpty { null }
        ?: (pluginScriptEntry?.trim() ?: "").ifEmpty { "main" }
    pluginScriptEntry = null
    runPluginScript(
        id = id,
        entry = entry,
        paramsJsonProvider = { plugin ->
            // 插件面板/对话框用自己的参数态运行, 不读插件主入口的 prefs
            val values = valuesOverride ?: PluginRepository.loadParamValues(prefs, plugin, PluginRepository.loadParams(plugin))
            PluginParamValueCodec.toJson(values)
        },
        onEnvelope = { envelope, plugin ->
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
        },
    )
}

/**
 * 脚本运行原始入口: 一次运行一个沙盒, 调用 [entry] 并把 params JSON 交给它, 结果信封交回 [onEnvelope] (主线程)。
 *
 * 入口名在主线程取快照并立即清空: 早退路径 (忙碌/未找到/停用/待授权) 不得把上一个动作的入口留给下一次运行。
 * 插件面板/对话框的"无状态重入"协议复用这条路径, 只是 params 换成 {surface,id,action,value,state}。
 */
internal fun PaintViewModel.isPluginScriptHostBusy(): Boolean =
    pluginScriptBusy || pluginConsoleBusy || webViewCallActive.get() || jobCallActive.get()

internal fun PaintViewModel.runPluginScript(
    id: String,
    entry: String,
    paramsJsonProvider: (InstalledPlugin) -> String,
    onEnvelope: (envelope: String, plugin: InstalledPlugin) -> Unit,
    silentBusy: Boolean = false,
) {
    if (!isAppContextReady()) return
    if (isPluginScriptHostBusy()) {
        // 忙碌时静默丢弃会让用户以为快捷键失灵: 明确提示 (后台监听等静默路径传 silentBusy=true 跳过)
        if (!silentBusy) {
            showActionToast(R.string.plugin_host_busy)
        }
        return
    }
    val plugin = installedPlugins.find { it.id == id } ?: return
    val manifest = plugin.manifest ?: return
    if (manifest.type != PluginType.SCRIPT_JS || !plugin.enabled) return
    if (plugin.needsPermissionConfirm) {
        pluginPermissionPrompt = plugin
        return
    }
    val scriptPath = manifest.scriptPath ?: return
    pluginScriptBusy = true
    val token = beginPluginRun()
    viewModelScope.launch(Dispatchers.IO) {
        val envelope: String = try {
            val source = PluginRepository.readEntryText(plugin, scriptPath, 256L * 1024)
            if (source == null) {
                PluginHostBridge.error("cannot read script source")
            } else {
                val paramsJson = paramsJsonProvider(plugin)
                val runtime = PluginScriptRuntime(id)
                runtime.runToken = token
                try {
                    if (!runtime.start(SCRIPT_MEMORY_LIMIT, SCRIPT_STACK_LIMIT)) {
                        PluginHostBridge.error("cannot create script sandbox")
                    } else {
                        val evalError = runtime.evalBlocking(source, scriptPath, SCRIPT_EVAL_TIMEOUT_MS)
                        if (evalError != null) {
                            PluginHostBridge.error(evalError)
                        } else {
                            runtime.callBlocking(entry, paramsJson, SCRIPT_CALL_TIMEOUT_MS)
                        }
                    }
                } finally {
                    runtime.destroy()
                }
            }
        } catch (t: Throwable) {
            // 读包/解析参数等异常不得让忙碌位永久置位 (协程取消由 onCleared 的会话重置兜底, 照常上抛)
            if (t is kotlinx.coroutines.CancellationException) throw t
            PluginDiagnostics.log("script.runException", "id" to id, "err" to t.javaClass.simpleName)
            PluginHostBridge.error("script run failed: ${t.javaClass.simpleName}")
        }
        PluginDiagnostics.log("script.run", "id" to id, "entry" to entry, "result" to envelope.take(200))
        withContext(Dispatchers.Main) {
            // 已被文档重置或新运行取代: 不得清掉新运行的忙碌位, 也不弹过期提示
            if (token != pluginScriptRunSeq) return@withContext
            pluginScriptBusy = false
            onEnvelope(envelope, plugin)
            // 脚本里打开的面板/对话框在脚本运行期间只能入队, 这里收尾时排空一次
            drainNextPendingSurfaceAction()
            // 按住动作若在 down 尚未跑完时提前松开, 这里顺手补派挂起的 up 回调
            drainPendingPluginHoldReleases()
        }
    }
}

/**
 * 定时任务 (jobs.afterScript) 的入口白名单: **只认该插件 manifest 已声明的入口函数名**。
 *
 * 白名单 = 主脚本入口 (DEFAULT_SCRIPT_ENTRY) ∪ actions/tools/panels/dialogs 各自声明的 entry。
 * 插件**没有**任何按路径或任意函数名指定入口的手段: 请求串先过 [PluginPathGuard.isValidParamKey]
 * (ASCII 标识符, ≤64 字符) 再查集合, 声明式面板/对话框在 html 模式下 entry 为空串, 一律不入集合。
 * 落笔回调 (tools[].stroke.onStart/onMove/onEnd) 属于落笔生命周期, 刻意**不**进白名单。
 */
private fun isDeclaredPluginScriptEntry(manifest: PluginManifest, entry: String): Boolean {
    if (!PluginPathGuard.isValidParamKey(entry)) return false
    if (manifest.type != PluginType.SCRIPT_JS || manifest.scriptPath.isNullOrEmpty()) return false
    if (entry == PluginManifest.DEFAULT_SCRIPT_ENTRY) return true
    return manifest.actions.any { it.entry == entry || it.onRelease == entry } ||
        manifest.tools.any { it.entry == entry } ||
        manifest.panels.any { it.entry == entry } ||
        manifest.dialogs.any { it.entry == entry } ||
        manifest.listeners.any { it.entry == entry }
}

/**
 * 定时任务 (jobs.afterScript) 到点: 用**新沙盒**执行插件 manifest 已声明的入口函数。
 *
 * 必须在主线程调用 (JobScheduler 的到点回调跑在 mainHandler 上): 入口只做复核 + 置忙碌位 + 起 IO 协程,
 * 立即返回, 不阻塞 UI, 更不碰落笔线程。
 *
 * 并发语义 (与在途宏的关系):
 * - 起跑前要求宿主空闲: 脚本/控制台/控件树运行与 WebView 桥、定时派发**全部不在途**才起跑,
 *   否则本次不派发 (返回 "host busy")。宿主不做重试: 脚本一次运行窗口可达 eval 5s + call 10s,
 *   300ms 级重试等不到空闲; 插件在自己的入口里用 jobs.afterScript 重排即可。
 * - 起跑即 [beginPluginRun]: 推进 runSeq 并对齐代际守卫与事件下限。此刻没有任何在途宏可被误杀;
 *   反之本次运行期间任何新起的脚本/控制台运行都会顶掉它 (其 host.invoke 立刻得到 script run superseded)。
 * - 忙碌位复用 [pluginScriptBusy]: 定时运行期间用户点插件动作与 jobs.after 派发一律按既有 "host busy" 让路。
 * - 事件下限取**登记时刻**的 [eventFloor] (与 jobs.after 同口径): 定时入口能拉到"排定时器到起跑之间"发生的事件,
 *   但看不到更早的会话历史; 文档代际未变是前提, 故不会跨文档泄漏。
 * - 后台路径绝不弹 UI: 不弹 toast、不弹授权弹窗 (高危权限未确认直接不派发), 结果只进诊断日志。
 *
 * 返回本次起跑结果的一句话原因 ("started" / "host busy" / "entry not declared" ...), 供 JobScheduler 记诊断。
 */
internal fun PaintViewModel.startPluginJobScript(
    pluginId: String,
    docGen: Int,
    authEpoch: Int,
    entry: String,
    argsJson: String,
    eventFloor: Long = 0L,
): String {
    if (!isAppContextReady()) return "app not ready"
    if (docGen != pluginDocGeneration) return "document changed"
    if (authEpoch >= 0 && authEpoch != currentPluginAuthEpoch()) return "auth epoch changed"
    val plugin = installedPlugins.find { it.id == pluginId } ?: return "unknown plugin"
    if (!plugin.enabled || plugin.isBroken) return "plugin disabled"
    val manifest = plugin.manifest ?: return "plugin broken"
    val scriptPath = manifest.scriptPath ?: return "no script entry file"
    // 到点复核入口白名单: 覆盖升级可能已把该入口从 manifest 里删掉
    if (!isDeclaredPluginScriptEntry(manifest, entry)) return "entry not declared"
    if (plugin.needsPermissionConfirm) return "permission not confirmed"
    if (pluginScriptBusy || pluginConsoleBusy || webViewCallActive.get() || jobCallActive.get()) {
        return "host busy"
    }
    pluginScriptBusy = true
    val token = beginPluginRun()
    // beginPluginRun 把事件下限抬到了"此刻"; 定时入口要能拉到登记之后发生的事件, 故回落到登记时刻的下限。
    // 此刻宿主空闲 (上面刚复核过), 不会有人在途读这个共享下限。
    if (eventFloor > 0L && eventFloor < PluginEvents.latestSeq()) {
        pluginScriptEventFloor = eventFloor
    }
    viewModelScope.launch(Dispatchers.IO) {
        val envelope: String = try {
            val source = PluginRepository.readEntryText(plugin, scriptPath, 256L * 1024)
            if (source == null) {
                PluginHostBridge.error("cannot read script source")
            } else {
                val runtime = PluginScriptRuntime(pluginId)
                runtime.runToken = token
                try {
                    if (!runtime.start(SCRIPT_MEMORY_LIMIT, SCRIPT_STACK_LIMIT)) {
                        PluginHostBridge.error("cannot create script sandbox")
                    } else {
                        val evalError = runtime.evalBlocking(source, scriptPath, SCRIPT_EVAL_TIMEOUT_MS)
                        if (evalError != null) {
                            PluginHostBridge.error(evalError)
                        } else {
                            runtime.callBlocking(entry, argsJson, SCRIPT_CALL_TIMEOUT_MS)
                        }
                    }
                } finally {
                    runtime.destroy()
                }
            }
        } catch (t: Throwable) {
            // 读包/解析参数等异常不得让忙碌位永久置位 (协程取消由 onCleared 的会话重置兜底, 照常上抛)
            if (t is kotlinx.coroutines.CancellationException) throw t
            PluginDiagnostics.log("jobs.scriptException", "plugin" to pluginId, "msg" to t.javaClass.simpleName)
            PluginHostBridge.error("script run failed: ${t.javaClass.simpleName}")
        }
        PluginDiagnostics.log(
            "jobs.scriptRun",
            "plugin" to pluginId,
            "entry" to entry,
            "result" to envelope.take(200),
        )
        withContext(Dispatchers.Main) {
            // 已被文档重置或新运行取代: 不得清掉新运行的忙碌位
            if (token != pluginScriptRunSeq) return@withContext
            pluginScriptBusy = false
            // 脚本里打开的面板/对话框在运行期间只能入队, 收尾时排空一次 (与普通脚本运行同口径)
            drainNextPendingSurfaceAction()
        }
    }
    return "started"
}

/** 文档切换/退出时清理脚本会话态 (运行时随执行结束即销毁, 此处清镜像) */
internal fun PaintViewModel.resetPluginScriptState() {
    // 自增令牌: 让仍在跑的旧运行 (含控制台) 立刻失去 host.invoke 资格
    pluginScriptRunSeq++
    pluginScriptBusy = false
    // 控制台与脚本共用令牌: 只清脚本忙碌位会让文档切换后的控制台按钮永久禁用 (旧运行的完成回调已早退)
    pluginConsoleBusy = false
    pluginScriptLastResult = null
    pluginScriptEntry = null
    pluginExportRequest = null
    pluginExportRequestConsumed = false
    pluginScriptDocGen = -1
    // 事件下限同步抬到最新: 免得跨文档残留的旧下限让下一次运行看到上一个文档的事件
    pluginScriptEventFloor = PluginEvents.latestSeq()
    // 脚本会话结束/重置: 插件置位的视图保持态 (view.holdRotate / view.holdPan) 一并收回
    resetPluginViewHolds()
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
internal fun PaintViewModel.dispatchPluginHostApi(
    pluginId: String,
    method: String,
    argsJson: String,
    eventFloorOverride: Long? = null,
    skipRunSeqCheck: Boolean = false,
): String {
    val wvCtx = webViewCallContext.get()
    val expectedDocGen = wvCtx?.docGen ?: pluginScriptDocGen
    // 落笔回调会话用哨兵令牌 (永不等于 runSeq), 它的 host.invoke 必须全禁, 但诊断通道要放行:
    // 否则回调里 host.log 永远没有输出, 整条链路不可观测。其它运行保持"连日志也不收"的既有语义。
    if (method == "__log" && PluginRunContext.token.get() == com.reverie.paint.core.plugin.PluginStrokeSession.STROKE_CALLBACK_TOKEN) {
        PluginDiagnostics.log("script.log", "id" to pluginId, "msg" to argsJson.take(500))
        return PluginHostBridge.ok(null)
    }
    if (!skipRunSeqCheck) {
        // 运行令牌: 过期运行 (文档已切换 / 已被新运行取代) 一律拒绝, 连日志也不收, 免得旧运行往新会话写诊断
        val token = PluginRunContext.token.get()
        if (token == null || token != pluginScriptRunSeq) {
            return if (expectedDocGen != pluginDocGeneration) {
                PluginHostBridge.error("document changed during script run")
            } else {
                PluginHostBridge.error("script run superseded")
            }
        }
    }
    // 代际守卫: 运行期间用户切换/关闭文档后, 拒绝把旧会话的写操作落到新文档
    if (expectedDocGen != pluginDocGeneration) {
        return PluginHostBridge.error(
            if (wvCtx != null) "document changed during plugin session"
            else "document changed during script run",
        )
    }
    if (method == "__log") {
        PluginDiagnostics.log("script.log", "id" to pluginId, "msg" to argsJson.take(500))
        val runToken = PluginRunContext.token.get()
        // 控制台运行期将 host.log / console.* 实时回显到脚本控制台 (Compose 状态必须在主线程读写)
        mainHandler.post {
            if (pluginConsoleBusy && (skipRunSeqCheck || runToken == pluginScriptRunSeq)) {
                appendPluginConsoleOutput("[log] $argsJson")
            }
        }
        return PluginHostBridge.ok(null)
    }
    // 镜像读取一律走主线程快照: 分发层在 JS/IO 工作线程, 不得直接读 Compose 快照状态
    val snap = mainRead { capturePluginDispatchSnapshot() }
        ?: return pluginSyncFailure("main thread timeout")
    if (skipRunSeqCheck && snap.scriptOrConsoleBusy) {
        return PluginHostBridge.error("host busy")
    }
    val plugin = snap.plugins.find { it.id == pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    if (!plugin.enabled) return PluginHostBridge.error("plugin disabled")
    val granted = plugin.granted
    val args = try {
        JSONObject(argsJson)
    } catch (_: Exception) {
        JSONObject()
    }

    // 能力域扩展方法 (各域在自己的 provider 文件里注册, 见 PluginHostMethods)
    PluginHostMethods.handlerFor(method)?.let { handler ->
        return handler(PluginHostContext(this, snap, pluginId, args, granted))
    }

    fun denied(perm: PluginPermission) =
        PluginHostBridge.error("permission denied: ${perm.wireName}")

    fun require(perm: PluginPermission): Boolean = perm in granted

    // 后台线程严禁弹 toast: 协同门控一律 showToast=false, 失败经脚本错误信封回主线程提示;
    // 协同未激活时这些门控直接放行, 不必多跑一次主线程往返;
    // 读不到主线程状态 (超时/已过期) 时记失败位, 由 notEditable() 报同步桥失败而不是伪装成"不可编辑"
    var gateBridgeFailed = false

    fun collabGate(op: () -> Boolean): Boolean {
        if (!snap.collabActive) return true
        val ok = mainRead(op = op)
        if (ok == null) gateBridgeFailed = true
        return ok ?: false
    }

    fun notEditable(): String =
        if (gateBridgeFailed) pluginSyncFailure("main thread timeout")
        else PluginHostBridge.error("layer not editable")

    fun layerEditable(index: Int): Boolean =
        collabGate { ensureCollabLayerEditable(index, showToast = false) }

    fun propsEditable(index: Int): Boolean =
        collabGate { ensureCollabLayerPropsEditable(index, showToast = false) }

    /** 索引校验时引擎桥是否失败 (超时/令牌过期): 用于区分"索引越界"与"同步桥失败" */
    var indexBridgeFailed = false

    fun indexValid(index: Int): Boolean {
        val n = engineSync { ReverieCoreBridge.layerCount() }
        if (n == null) {
            indexBridgeFailed = true
            return false
        }
        return index in 0 until n
    }

    /** 索引校验失败的错误信封: 引擎超时/令牌过期不能伪装成"索引越界" */
    fun badIndex(): String =
        if (indexBridgeFailed) pluginSyncFailure("engine timeout")
        else PluginHostBridge.error("layer index out of range")

    return when (method) {
        // ---- 只读查询 ----
        "document.info" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            val extra = engineSync {
                JSONObject()
                    .put("layerCount", ReverieCoreBridge.layerCount())
                    .put("currentLayer", ReverieCoreBridge.currentLayerIndex())
                    .put("hasSelection", ReverieCoreBridge.hasSelection())
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(
                JSONObject()
                    .put("width", snap.docWidth)
                    .put("height", snap.docHeight)
                    .put("name", snap.docName)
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
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(arr)
        }
        "selection.info" -> {
            if (!require(PluginPermission.SELECTION_READ)) return denied(PluginPermission.SELECTION_READ)
            val active = engineSync { ReverieCoreBridge.hasSelection() }
                ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(JSONObject().put("active", active))
        }
        "palettes.list" -> {
            if (!require(PluginPermission.PALETTE_READ)) return denied(PluginPermission.PALETTE_READ)
            val arr = JSONArray()
            for (p in snap.userPalettes) {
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
            PluginHostBridge.ok(JSONObject().put("foreground", snap.brushColor))
        }

        // ---- 受控写操作 ----
        "layers.create" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val name = args.optString("name", "").ifBlank { getString(R.string.plugin_default_layer_name) }
            val index = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro(name)
                try {
                    ReverieCoreBridge.addLayer(name)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                // addLayer 按当前插入位插入并设为当前层, 不能用 layerCount-1 猜测
                ReverieCoreBridge.currentLayerIndex()
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(JSONObject().put("index", index))
        }
        "layers.rename" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val name = args.optString("name", "")
            if (name.isBlank()) return PluginHostBridge.error("name required")
            if (!indexValid(index)) return badIndex()
            if (!propsEditable(index)) return notEditable()
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.setLayerName(index, name.trim())
                true
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.remove" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            if (!indexValid(index)) return badIndex()
            if (!layerEditable(index)) return notEditable()
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    ReverieCoreBridge.removeLayer(index)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                true
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.setVisible" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val visible = args.optBoolean("visible", true)
            if (!indexValid(index)) return badIndex()
            if (!propsEditable(index)) return notEditable()
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.setLayerVisible(index, visible)
                true
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.setOpacity" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val opacity = args.optDouble("opacity", 1.0).coerceIn(0.0, 1.0)
            if (!indexValid(index)) return badIndex()
            if (!propsEditable(index)) return notEditable()
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.setLayerOpacity(index, opacity)
                true
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "layers.mergeDown" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            if (!indexValid(index)) return badIndex()
            if (index < 1) {
                return PluginHostBridge.error("layer index out of range or no layer below")
            }
            // 合并同时改动本层与下方目标层, 两者都必须可编辑
            if (!layerEditable(index) || !layerEditable(index - 1)) {
                return notEditable()
            }
            val ok = engineSync(notify = true) {
                var merged = false
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    merged = ReverieCoreBridge.mergeDown(index)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                merged
            } ?: return pluginSyncFailure("engine timeout")
            if (!ok) return PluginHostBridge.error("merge down rejected by engine")
            PluginHostBridge.ok(ok)
        }
        "layers.duplicate" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            // 背景层 (index 0) 不可复制 (引擎 copyLayer 同样拒绝)
            if (!indexValid(index)) return badIndex()
            if (index < 1) {
                return PluginHostBridge.error("layer index out of range or background")
            }
            // VM 包装: 协同类型门控 + 副本名本地化 + 3D/文字状态搬移;
            // JNI copyLayer 自带单步撤销 (含蒙版时内部宏), 不再外包宏
            val done = mainSync { copyLayer(index) }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "layers.move" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val toIndex = args.optInt("toIndex", -1)
            // 引擎约束: 背景层 (0) 既不能被移动也不能作为落点
            if (!indexValid(index) || !indexValid(toIndex)) return badIndex()
            if (index < 1 || toIndex < 1) {
                return PluginHostBridge.error("layer index out of range")
            }
            if (!propsEditable(index)) return notEditable()
            val ok = engineSync(notify = true) {
                // JNI moveLayer 自带单步撤销 (KisImageLayerMoveCommand), 不重复包宏;
                // 锁定/蒙版/组子树/协同落点组门控由引擎兜底
                val moved = ReverieCoreBridge.moveLayer(index, toIndex)
                moved
            } ?: return pluginSyncFailure("engine timeout")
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
            if (indices.size > PLUGIN_INDICES_MAX) {
                return PluginHostBridge.error("too many indices (max $PLUGIN_INDICES_MAX)")
            }
            if (indices.any { it < 1 || !indexValid(it) }) return badIndex()
            if (indices.any { !propsEditable(it) }) return notEditable()
            val name = args.optString("name", "").ifBlank { getString(R.string.plugin_default_group_name) }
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
                true
            } ?: return pluginSyncFailure("engine timeout")
            if (!ok) return PluginHostBridge.error("group rejected by engine")
            PluginHostBridge.ok(JSONObject().put("index", groupIndex))
        }
        "layers.setActive" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            if (!indexValid(index)) return badIndex()
            // VM setter: currentLayerIndex 镜像 + 切层闪现/3D 清理 + 引擎 setCurrentLayer;
            // 纯选中不改内容, 无撤销语义
            val done = mainSync { setCurrentLayer(index) }
            if (!done) return pluginSyncFailure("main thread timeout")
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
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "selection.fromLayer" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            val index = args.optInt("index", -1)
            val mode = args.optInt("mode", 0)
            if (!indexValid(index)) return badIndex()
            if (mode !in 0..3) return PluginHostBridge.error("invalid mode")
            // VM 包装: 引擎按图层 alpha 建选区 (自带单步撤销) + 蚂蚁线/hasSelection 镜像刷新
            val done = mainSync { selectionFromLayer(index, mode) }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "palettes.create" -> {
            if (!require(PluginPermission.PALETTE_WRITE)) return denied(PluginPermission.PALETTE_WRITE)
            val name = args.optString("name", "")
                .trim()
                .take(PluginPalettePack.MAX_NAME_LENGTH)
                .ifBlank { getString(R.string.plugin_default_palette_name) }
            val colorsArr = args.optJSONArray("colors") ?: JSONArray()
            if (colorsArr.length() == 0) return PluginHostBridge.error("colors required")
            val normalized = ArrayList<String>(colorsArr.length())
            for (i in 0 until colorsArr.length()) {
                val c = colorsArr.optString(i, "").trim()
                if (!PLUGIN_HEX_COLOR.matches(c)) return PluginHostBridge.error("colors must be #RRGGBB")
                normalized.add(c.uppercase())
            }
            val colors = normalized.distinct()
            if (colors.size > PluginPalettePack.MAX_COLORS) {
                return PluginHostBridge.error("too many colors (max ${PluginPalettePack.MAX_COLORS})")
            }
            var created: PaintViewModel.ColorPaletteItem? = null
            val done = mainSync { created = createNewPalette(name, colors) }
            val pal = created
            if (!done || pal == null) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(
                JSONObject()
                    .put("id", pal.id)
                    .put("name", pal.name)
                    .put("count", pal.colors.size)
            )
        }
        "palettes.rename", "palettes.delete" -> {
            if (!require(PluginPermission.PALETTE_WRITE)) return denied(PluginPermission.PALETTE_WRITE)
            val id = args.optString("id", "")
            if (id.isBlank()) return PluginHostBridge.error("id required")
            // 只作用于用户色板: 内置色板 id 不在 userPalettes 里, 删改自然落空
            if (snap.userPalettes.none { it.id == id }) return PluginHostBridge.error("unknown palette")
            if (method == "palettes.rename") {
                val name = args.optString("name", "")
                if (name.isBlank()) return PluginHostBridge.error("name required")
                val done = mainSync { renamePalette(id, name) }
                if (!done) return pluginSyncFailure("main thread timeout")
            } else {
                val done = mainSync { deletePalette(id) }
                if (!done) return pluginSyncFailure("main thread timeout")
            }
            PluginHostBridge.ok(true)
        }
        "colors.set" -> {
            if (!require(PluginPermission.PALETTE_WRITE)) return denied(PluginPermission.PALETTE_WRITE)
            val color = args.optString("color", "").trim()
            if (!PLUGIN_HEX_COLOR.matches(color)) return PluginHostBridge.error("color must be #RRGGBB")
            val done = mainSync { updateBrushColor(color.uppercase()) }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "filter.apply" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val filterId = args.optInt("filterId", -1)
            // 引擎 applyFilterMulti 的 switch 只认 0..3 (灰度/反相/模糊/锐化), 越界会推一个空撤销步
            if (filterId !in 0..PLUGIN_FILTER_ID_MAX) {
                return PluginHostBridge.error("filterId must be 0..$PLUGIN_FILTER_ID_MAX")
            }
            val indicesArr = args.optJSONArray("indices")
            val indices = if (indicesArr != null) {
                (0 until indicesArr.length()).map { indicesArr.optInt(it) }
            } else {
                listOf(snap.currentLayerIndex)
            }
            if (indices.isEmpty()) return PluginHostBridge.error("indices required")
            if (indices.size > PLUGIN_INDICES_MAX) {
                return PluginHostBridge.error("too many indices (max $PLUGIN_INDICES_MAX)")
            }
            if (indices.any { !indexValid(it) }) return badIndex()
            if (!collabGate { ensureCollabEditTargetsEditable(indices, showToast = false) }) {
                return notEditable()
            }
            val ok = engineSync(notify = true) {
                ReverieCoreBridge.beginUndoMacro("")
                try {
                    ReverieCoreBridge.applyFilterMulti(indices.toIntArray(), filterId)
                } finally {
                    ReverieCoreBridge.endUndoMacro()
                }
                true
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "canvas.resize" -> {
            if (!require(PluginPermission.CANVAS_WRITE)) return denied(PluginPermission.CANVAS_WRITE)
            if (!CollabToolSupportPolicy.canResizeOrCropCanvas(snap.collabActive)) {
                return PluginHostBridge.error("canvas resize disabled in collab")
            }
            val w = args.optInt("width", 0)
            val h = args.optInt("height", 0)
            if (w <= 0 || h <= 0 || w > 16384 || h > 16384) return PluginHostBridge.error("invalid size")
            var newSize: Pair<Int, Int>? = null
            val ok = engineSync(
                notify = false,
                afterMain = {
                    // 镜像同步只能在主线程 (引擎线程读快照会与主线程争用 LayerSnapshotProbe 的共享缓冲)
                    syncLayersFromNative()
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
                true
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(ok)
        }
        "undo", "redo" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            // 变换预览期间引擎拒绝历史回滚 (C++ 兜底 no-op), 这里显式报错而不是假成功
            if (snap.transformPreviewActive) {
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
            } ?: return pluginSyncFailure("engine timeout")
            if (!done) return PluginHostBridge.error(if (isUndo) "nothing to undo" else "nothing to redo")
            PluginHostBridge.ok(true)
        }
        "document.save" -> {
            // 保存落盘用户文件, 与导出同归 EXPORT 权限
            if (!require(PluginPermission.EXPORT)) return denied(PluginPermission.EXPORT)
            // 协同门控读的是 Compose 快照状态, 只能在主线程读 (分发层跑在 JS 工作线程)
            val restricted = mainRead { isCollabFullSaveRestricted() }
                ?: return pluginSyncFailure("main thread timeout")
            if (restricted) {
                return PluginHostBridge.error("save restricted in collab")
            }
            // 复用手动保存路径异步落盘 (.revp, 阻塞进度/失败提示由 UI 呈现), ok 仅表示已发起
            val done = mainSync { saveProject(snap.docName) {} }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "export.request" -> {
            if (!require(PluginPermission.EXPORT)) return denied(PluginPermission.EXPORT)
            val format = args.optString("format", "png").lowercase()
            if (format !in listOf("png", "jpg", "jpeg", "webp", "kra", "psd")) {
                return PluginHostBridge.error("unsupported format")
            }
            val outcome = mainRead {
                when {
                    isCollabFullSaveRestricted() -> 1
                    pluginExportRequest != null && currentPage == Page.PAINTING -> 2
                    else -> {
                        pluginExportRequest = format
                        pluginExportRequestConsumed = false
                        0
                    }
                }
            } ?: return pluginSyncFailure("main thread timeout")
            when (outcome) {
                1 -> return PluginHostBridge.error("export restricted in collab")
                2 -> return PluginHostBridge.error("an export request is already awaiting user confirmation")
            }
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
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "selection.save" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            val name = args.optString("name", "").ifBlank { null }
            // 引擎存储选区是整幅克隆且无上限, 脚本循环调用会直接撑爆内存: 复用 UI 侧同一份存量做硬上限
            // 存量检查与保存必须同一次引擎往返, 否则与 UI 侧保存之间存在 TOCTOU
            var limitHit = false
            var noSelection = false
            val payload = engineSync {
                if (ReverieCoreBridge.storedSelectionCount() >= PLUGIN_STORED_SELECTION_MAX) {
                    limitHit = true
                    return@engineSync null
                }
                val index = ReverieCoreBridge.saveCurrentSelection(name)
                if (index < 0) {
                    noSelection = true
                    return@engineSync null
                }
                val uuid = if (index < ReverieCoreBridge.storedSelectionCount()) {
                    ReverieCoreBridge.storedSelectionId(index)
                } else {
                    ""
                }
                JSONObject().put("index", index).put("id", uuid)
            }
            if (limitHit) {
                return PluginHostBridge.error("stored selection limit reached ($PLUGIN_STORED_SELECTION_MAX)")
            }
            if (noSelection) return PluginHostBridge.error("no active selection")
            PluginHostBridge.ok(payload ?: return pluginSyncFailure("engine timeout"))
        }
        "selection.list" -> {
            if (!require(PluginPermission.SELECTION_READ)) return denied(PluginPermission.SELECTION_READ)
            val payload = engineSync {
                val total = ReverieCoreBridge.storedSelectionCount()
                val arr = JSONArray()
                for (i in 0 until total) {
                    val name = ReverieCoreBridge.storedSelectionName(i)
                    // 变换工具的临时暂存选区不是用户可见存量, 与 UI 列表同一过滤口径
                    if (name.startsWith(PLUGIN_TRANSIENT_SELECTION_PREFIX)) continue
                    arr.put(
                        JSONObject()
                            .put("index", i)
                            .put("id", ReverieCoreBridge.storedSelectionId(i))
                            .put("name", name),
                    )
                }
                // count = 过滤后的条数, total = 引擎存量总数; index 一律是引擎原始索引
                JSONObject().put("count", arr.length()).put("total", total).put("items", arr)
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(payload)
        }
        "selection.load", "selection.delete" -> {
            if (!require(PluginPermission.SELECTION_WRITE)) return denied(PluginPermission.SELECTION_WRITE)
            val index = args.optInt("index", -1)
            val mode = args.optInt("mode", 0)
            if (method == "selection.load" && mode !in 0..3) {
                return PluginHostBridge.error("mode must be 0..3 (replace/add/subtract/intersect)")
            }
            // 校验与执行放在同一次引擎往返: 既消除与 UI 侧改动的 TOCTOU, 也让 ok 反映引擎真实结果
            // 选区不属于图层内容: 不能 notify (那会把文档标脏, 拉起自动保存/延时摄影/缩略图重刷)
            var invalid = false
            var loaded = false
            var overlay: SelectionOverlay? = null
            val ok = engineSync(
                // 镜像更新并入 afterMain: 单独再排一次 mainSync 会在超时时出现"报错但镜像稍后仍生效"
                afterMain = {
                    if (method == "selection.load") {
                        if (loaded) {
                            selectionSession.overlay = overlay
                            PluginEvents.post("selection.changed")
                        }
                    } else {
                        refreshSavedSelections()
                    }
                },
            ) {
                val count = ReverieCoreBridge.storedSelectionCount()
                if (index !in 0 until count ||
                    ReverieCoreBridge.storedSelectionName(index).startsWith(PLUGIN_TRANSIENT_SELECTION_PREFIX)
                ) {
                    invalid = true
                    return@engineSync false
                }
                if (method == "selection.load") {
                    loaded = ReverieCoreBridge.loadStoredSelection(index, mode)
                    if (loaded) {
                        overlay = buildSelectionOverlayLocked()
                        refreshDisplay()
                    }
                    loaded
                } else {
                    ReverieCoreBridge.deleteStoredSelection(index)
                }
            } ?: return pluginSyncFailure("engine timeout")
            if (invalid) return PluginHostBridge.error("stored selection index out of range")
            if (!ok) return PluginHostBridge.error("stored selection operation rejected by engine")
            PluginHostBridge.ok(true)
        }
        "layers.setBlendMode" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val mode = args.optString("mode", "")
            if (mode.isBlank()) return PluginHostBridge.error("mode required")
            if (!indexValid(index)) return badIndex()
            if (!propsEditable(index)) return notEditable()
            val done = mainSync { setLayerBlendMode(index, mode) }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "layers.setAlphaLocked", "layers.setClipped", "layers.setLocked", "layers.setColorLabel" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", -1)
            val flag = args.optBoolean("value", args.optBoolean("locked", args.optBoolean("clipped", false)))
            if (!indexValid(index)) return badIndex()
            if (method == "layers.setLocked" || method == "layers.setColorLabel") {
                val label = args.optInt("label", -1)
                if (method == "layers.setColorLabel" && label !in 0..PLUGIN_COLOR_LABEL_MAX) {
                    return PluginHostBridge.error("label must be 0..$PLUGIN_COLOR_LABEL_MAX")
                }
                // 索引校验与背景层门控并入同一次引擎往返: 两次往返之间图层可能被协同/脚本删除
                val gate = engineSync {
                    val n = ReverieCoreBridge.layerCount()
                    when {
                        index !in 0 until n -> -2
                        method == "layers.setLocked" && ReverieCoreBridge.layerBackground(index) -> -1
                        else -> n
                    }
                } ?: return pluginSyncFailure("engine timeout")
                if (gate == -2) return PluginHostBridge.error("layer index out of range")
                if (gate == -1) return PluginHostBridge.error("background layer cannot be locked")
                if (method == "layers.setLocked") {
                    if (!collabGate { ensureCollabLayerLockToggleAllowed(index, showToast = false) }) {
                        return if (gateBridgeFailed) pluginSyncFailure("main thread timeout")
                        else PluginHostBridge.error("layer lock not editable")
                    }
                    val done = mainSync { setLayerLocked(index, flag) }
                    if (!done) return pluginSyncFailure("main thread timeout")
                    return PluginHostBridge.ok(true)
                }
                // 蒙版门控只能读主线程镜像 (无 nodeType JNI): 镜像覆盖不到该索引时拒绝, 不猜
                if (index >= snap.layers.size) {
                    return PluginHostBridge.error("layer mirror out of sync, retry")
                }
                if (LayerNodeType.isMask(snap.layers.getOrNull(index)?.nodeType ?: 0)) {
                    return PluginHostBridge.error("mask layer has no color label")
                }
                if (!collabGate { ensureCollabLayerPropsEditable(index, showToast = false) }) {
                    return notEditable()
                }
                val done = mainSync { setLayerColorLabel(index, label) }
                if (!done) return pluginSyncFailure("main thread timeout")
                return PluginHostBridge.ok(true)
            }
            if (!propsEditable(index)) return notEditable()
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
                true
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(ok)
        }

        // ---- 图层只读详情 (≈Krita libkis Layer 只读属性面) ----
        "layers.info" -> {
            if (!require(PluginPermission.LAYER_READ)) return denied(PluginPermission.LAYER_READ)
            val index = args.optInt("index", -1)
            if (!indexValid(index)) return badIndex()
            val info = engineSync {
                JSONObject()
                    .put("name", ReverieCoreBridge.layerName(index))
                    .put("visible", ReverieCoreBridge.layerVisible(index))
                    .put("locked", ReverieCoreBridge.layerLocked(index))
                    .put("opacity", ReverieCoreBridge.layerOpacity(index))
                    .put("blendMode", ReverieCoreBridge.layerBlendMode(index))
                    .put("alphaLocked", ReverieCoreBridge.layerAlphaLocked(index))
                    .put("clipped", ReverieCoreBridge.layerClipped(index))
                    .put("colorLabel", ReverieCoreBridge.layerColorLabel(index))
            } ?: return pluginSyncFailure("engine timeout")
            PluginHostBridge.ok(info)
        }

        // ---- 笔刷态 (≈Krita libkis View 笔刷面): 影响后续绘制落墨, 归 layer_write ----
        // 一律走既有 VM setter (镜像 + 工具记忆 + BrushApply 引擎施加), 主线程调用与 UI 滑块同路径
        "brush.setSize" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val size = args.optDouble("size", Double.NaN)
            if (!size.isFinite() || size <= 0.0) return PluginHostBridge.error("size must be > 0")
            // VM setter 内部按当前画布/笔刷上下限夹取 (与 UI 滑块一致)
            val done = mainSync { updateBrushSize(size) }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "brush.setOpacity", "brush.setFlow" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val isOpacity = method == "brush.setOpacity"
            val v = args.optDouble(if (isOpacity) "opacity" else "flow", Double.NaN)
            if (!v.isFinite() || v < 0.0 || v > 1.0) {
                return PluginHostBridge.error(if (isOpacity) "opacity must be in 0..1" else "flow must be in 0..1")
            }
            val done = mainSync { if (isOpacity) updateBrushOpacity(v) else updateBrushFlow(v) }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "brush.setColor" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val color = args.optString("color", "")
            if (!PLUGIN_HEX_COLOR.matches(color)) return PluginHostBridge.error("color must be #RRGGBB")
            // VM setter: 蒙版灰度约束 + 色板/取色器镜像 + prefs 持久化 + 引擎 setBrushColor
            val done = mainSync { updateBrushColor(color) }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "brush.selectPreset" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val key = args.optString("id", "").ifBlank { args.optString("name", "") }
            if (key.isBlank()) return PluginHostBridge.error("id or name required")
            var found = false
            // VM 包装为异步加载 (防抖 + 互斥队列 + 引擎线程 loadBrushPreset), ok 仅表示已发起
            val done = mainSync {
                val preset = brushPresets.firstOrNull { it.id == key }
                    ?: brushPresets.firstOrNull { it.name == key }
                if (preset != null) {
                    selectBrushPreset(preset.index)
                    found = true
                }
            }
            if (!done) return pluginSyncFailure("main thread timeout")
            if (!found) return PluginHostBridge.error("preset not found")
            PluginHostBridge.ok(true)
        }

        // ---- 视图态 (≈Krita libkis Canvas 视图面): 只改显示, 不动像素/文档/撤销, 低风险归 document_meta ----
        "canvas.zoomTo", "canvas.setRotation" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            val isZoom = method == "canvas.zoomTo"
            val v = if (isZoom) {
                args.optDouble("zoom", Double.NaN)
            } else {
                args.optDouble("deg", args.optDouble("rotation", Double.NaN))
            }
            if (!v.isFinite() || (if (isZoom) v < 0.05 || v > 64.0 else v < -360.0 || v > 360.0)) {
                return PluginHostBridge.error(if (isZoom) "zoom must be in 0.05..64" else "deg must be in -360..360")
            }
            val err = applyPluginViewport(
                zoom = if (isZoom) v.toFloat() else null,
                rotationDeg = if (isZoom) null else v.toFloat(),
            )
            if (err != null) return PluginHostBridge.error(err)
            PluginHostBridge.ok(true)
        }
        "canvas.setMirror" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            val mirror = args.optBoolean("mirror", false)
            val done = mainSync {
                if (viewFlipX != mirror) {
                    // 与 toggleViewFlipHorizontal 同路径: 镜像显示 + 重绘修订 + 平移补偿命令
                    viewFlipX = mirror
                    displayRevision++
                    requestUiCommand(UI_CMD_VIEW_FLIP_X)
                }
            }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        // 绝对平移: 让文档像素 (x, y) 落在视口中心; 缩放/旋转保持不变, 不走"ratio × 旋转矩阵"保中心补偿
        "canvas.setPan" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            val x = args.optDouble("x", Double.NaN)
            val y = args.optDouble("y", Double.NaN)
            if (!x.isFinite() || !y.isFinite()) {
                return PluginHostBridge.error("x and y must be finite numbers (document pixels)")
            }
            // 允许把视口中心移到画布外一整幅以内, 再远就是纯空白画布, 没有意义。
            // 越界一律**报错**而不是静默夹取: 静默夹取会让插件以为"已经对准 (x, y)", 实际视口停在别处,
            // 之后一切按文档坐标的点击/取色/绘制全部错位, 且插件无从察觉。
            val w = snap.docWidth.coerceAtLeast(1).toDouble()
            val h = snap.docHeight.coerceAtLeast(1).toDouble()
            if (x < -w || x > 2.0 * w || y < -h || y > 2.0 * h) {
                return PluginHostBridge.error(
                    "x must be in [-docWidth, 2*docWidth] and y in [-docHeight, 2*docHeight] (document pixels)",
                )
            }
            val err = applyPluginViewport(
                zoom = null,
                rotationDeg = null,
                panDocX = x,
                panDocY = y,
            )
            if (err != null) return PluginHostBridge.error(err)
            PluginHostBridge.ok(true)
        }

        // ---- 像素级读写 (≈Krita Node.pixelData / setPixelData 的区域子集) ----
        "pixels.read" -> {
            if (!require(PluginPermission.LAYER_READ)) return denied(PluginPermission.LAYER_READ)
            val index = args.optInt("index", snap.currentLayerIndex)
            if (!indexValid(index)) return badIndex()
            pluginPixelsRead(snap, index, args)
        }
        "pixels.write" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", snap.currentLayerIndex)
            if (!indexValid(index)) return badIndex()
            if (!layerEditable(index)) return notEditable()
            pluginPixelsWrite(snap, index, plugin.displayName, args)
        }

        // ---- 图层几何 (≈Krita Node.flipNode / scaleNode / rotateNode / shearNode / moveNode) ----
        "layers.flip" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", snap.currentLayerIndex)
            if (!indexValid(index)) return badIndex()
            if (!layerEditable(index)) return notEditable()
            val axis = args.optString("axis", "horizontal").lowercase()
            if (axis != "horizontal" && axis != "vertical") {
                return PluginHostBridge.error("axis must be horizontal or vertical")
            }
            pluginLayersFlip(snap, index, axis == "horizontal")
        }
        "layers.transform" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", snap.currentLayerIndex)
            if (!indexValid(index)) return badIndex()
            if (!layerEditable(index)) return notEditable()
            pluginLayersTransform(snap, index, args)
        }
        "layers.fill" -> {
            if (!require(PluginPermission.LAYER_WRITE)) return denied(PluginPermission.LAYER_WRITE)
            val index = args.optInt("index", snap.currentLayerIndex)
            if (!indexValid(index)) return badIndex()
            if (!layerEditable(index)) return notEditable()
            val color = args.optString("color", "")
            if (!PLUGIN_HEX_COLOR.matches(color)) return PluginHostBridge.error("color must be #rrggbb")
            pluginLayersFill(snap, index, color)
        }

        // ---- 画布几何 (≈Krita Document.crop / flip) ----
        "canvas.crop" -> {
            if (!require(PluginPermission.CANVAS_WRITE)) return denied(PluginPermission.CANVAS_WRITE)
            if (!CollabToolSupportPolicy.canResizeOrCropCanvas(snap.collabActive)) {
                return PluginHostBridge.error("canvas crop disabled in collab")
            }
            val x = args.optInt("x", 0)
            val y = args.optInt("y", 0)
            val w = args.optInt("width", 0)
            val h = args.optInt("height", 0)
            if (w <= 0 || h <= 0 || x < 0 || y < 0 ||
                x.toLong() + w > snap.docWidth || y.toLong() + h > snap.docHeight
            ) {
                return PluginHostBridge.error("crop region out of document bounds")
            }
            pluginCanvasCrop(snap, x, y, w, h)
        }
        "canvas.flip" -> {
            if (!require(PluginPermission.CANVAS_WRITE)) return denied(PluginPermission.CANVAS_WRITE)
            // 脚本是无人值守的整幅改写: 与 crop/resize 同门控, 避免协同房间里留下半翻转的画布
            if (!CollabToolSupportPolicy.canResizeOrCropCanvas(snap.collabActive)) {
                return PluginHostBridge.error("canvas flip disabled in collab")
            }
            val axis = args.optString("axis", "horizontal").lowercase()
            if (axis != "horizontal" && axis != "vertical") {
                return PluginHostBridge.error("axis must be horizontal or vertical")
            }
            pluginCanvasFlip(snap, axis == "horizontal")
        }

        // ---- 插件私有 KV (≈Krita Document.readSetting/writeSetting 的插件私有子集, 无需额外权限) ----
        // ---- 插件自开对话框 (面板控制已迁至 PluginHostPanelUi.kt) ----
        "dialog.open" -> {
            val id = args.optString("id", "")
            if (id.isBlank()) return PluginHostBridge.error("id required")
            val key = pluginDialogKey(pluginId, id)
            // Compose 状态只能在主线程写, 这里只发起请求
            val done = mainSync {
                openPluginDialog(key)
            }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(true)
        }
        "store.get" -> {
            if (!isAppContextReady()) return PluginHostBridge.error("no active document session")
            val key = validatePluginStoreKey(args)
                ?: return PluginHostBridge.error("key required (<= $PLUGIN_STORE_KEY_MAX chars)")
            var value: String? = null
            // 值只存字符串: opt 取原始对象再安全转型, 键不存在/非字符串一律回落 null
            val done = mainSync { value = readPluginStore(prefs, pluginId).opt(key) as? String }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(JSONObject().put("value", value ?: JSONObject.NULL))
        }
        "store.set" -> {
            if (!isAppContextReady()) return PluginHostBridge.error("no active document session")
            val key = validatePluginStoreKey(args)
                ?: return PluginHostBridge.error("key required (<= $PLUGIN_STORE_KEY_MAX chars)")
            if (!args.has("value") || args.isNull("value")) return PluginHostBridge.error("value required")
            val value = args.optString("value", "")
            if (value.toByteArray(Charsets.UTF_8).size > PLUGIN_STORE_VALUE_MAX_BYTES) {
                return PluginHostBridge.error("value too large (<= 8KB)")
            }
            var quotaError: String? = null
            // 读-改-写统一在主线程串行, 避免并发脚本互相覆盖; 配额按序列化后 UTF-8 字节计
            val done = mainSync {
                val obj = readPluginStore(prefs, pluginId)
                obj.put(key, value)
                val serialized = obj.toString()
                if (serialized.toByteArray(Charsets.UTF_8).size > PLUGIN_STORE_QUOTA_BYTES) {
                    quotaError = "store quota exceeded (64KB)"
                } else {
                    prefs.edit().putString(PLUGIN_STORE_KEY_PREFIX + pluginId, serialized).apply()
                }
            }
            if (!done) return pluginSyncFailure("main thread timeout")
            val err = quotaError
            if (err != null) return PluginHostBridge.error(err)
            PluginHostBridge.ok(true)
        }
        "store.delete" -> {
            if (!isAppContextReady()) return PluginHostBridge.error("no active document session")
            val key = validatePluginStoreKey(args)
                ?: return PluginHostBridge.error("key required (<= $PLUGIN_STORE_KEY_MAX chars)")
            var deleted = false
            val done = mainSync {
                val obj = readPluginStore(prefs, pluginId)
                deleted = obj.has(key)
                if (deleted) {
                    obj.remove(key)
                    val editor = prefs.edit()
                    val prefKey = PLUGIN_STORE_KEY_PREFIX + pluginId
                    if (obj.length() == 0) {
                        editor.remove(prefKey)
                    } else {
                        editor.putString(prefKey, obj.toString())
                    }
                    editor.apply()
                }
            }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(JSONObject().put("deleted", deleted))
        }
        "store.keys" -> {
            if (!isAppContextReady()) return PluginHostBridge.error("no active document session")
            val keys = ArrayList<String>()
            val done = mainSync {
                val obj = readPluginStore(prefs, pluginId)
                val it = obj.keys()
                while (it.hasNext()) keys.add(it.next())
            }
            if (!done) return pluginSyncFailure("main thread timeout")
            keys.sort()
            val arr = JSONArray()
            for (k in keys) arr.put(k)
            PluginHostBridge.ok(JSONObject().put("keys", arr))
        }
        "store.clear" -> {
            if (!isAppContextReady()) return PluginHostBridge.error("no active document session")
            var cleared = 0
            val done = mainSync {
                val prefKey = PLUGIN_STORE_KEY_PREFIX + pluginId
                val obj = readPluginStore(prefs, pluginId)
                cleared = obj.length()
                if (cleared > 0 || prefs.contains(prefKey)) {
                    prefs.edit().remove(prefKey).apply()
                }
            }
            if (!done) return pluginSyncFailure("main thread timeout")
            PluginHostBridge.ok(JSONObject().put("cleared", cleared))
        }

        // ---- 事件拉取 (≈Krita Notifier 的 pull 子集; 只读粗粒度事件, 归 document_meta) ----
        "events.poll" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            // since 不得低于本次运行/WebView 挂载的起点: 更早的会话历史 (含其它文档名) 对本次调用不可见
            val floor = eventFloorOverride ?: wvCtx?.eventFloor ?: pluginScriptEventFloor
            val since = maxOf(args.optLong("since", 0L), floor)
            val events = PluginEvents.poll(since, PLUGIN_EVENT_POLL_MAX)
            // 先取 latest 再兜住本批最大 seq: 拉取期间新到的事件不会被下一轮 since 跳过
            val seq = maxOf(PluginEvents.latestSeq(), events.lastOrNull()?.seq ?: 0L)
            val arr = JSONArray()
            for (e in events) {
                // 文档类事件不带 detail: 文件名属于用户隐私, 不因低风险权限外泄
                val detail = if (e.type.startsWith("document.")) "" else e.detail
                arr.put(JSONObject().put("seq", e.seq).put("type", e.type).put("detail", detail))
            }
            PluginHostBridge.ok(JSONObject().put("seq", seq).put("events", arr))
        }
        "events.latest" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            PluginHostBridge.ok(JSONObject().put("seq", PluginEvents.latestSeq()))
        }

        // ---- 定时重入插件**自己的脚本入口** (jobs.afterScript): 到点用新沙盒执行 manifest 已声明的入口 ----
        // 入口内部调用的 host.invoke 仍按各方法自身的权限与协同门控校验; 插件已停用/卸载/授权纪元变化则不派发
        "jobs.afterScript" -> {
            if (!require(PluginPermission.DOCUMENT_META)) return denied(PluginPermission.DOCUMENT_META)
            if (!isAppContextReady()) return PluginHostBridge.error("no active document session")
            val delayMs = args.optLong("delayMs", 0L)
            if (delayMs < 0L || delayMs > JobScheduler.MAX_DELAY_MS) {
                return PluginHostBridge.error("delayMs must be 0..${JobScheduler.MAX_DELAY_MS}")
            }
            val entry = args.optString("entry", "").trim()
            if (entry.isEmpty() || entry.length > JobScheduler.MAX_ENTRY_CHARS) {
                return PluginHostBridge.error("entry required (<= ${JobScheduler.MAX_ENTRY_CHARS} chars)")
            }
            val manifest = plugin.manifest ?: return PluginHostBridge.error("plugin broken")
            // 只认 manifest 已声明的入口: 任意路径 / 任意函数名一律拒绝
            if (!isDeclaredPluginScriptEntry(manifest, entry)) {
                return PluginHostBridge.error("entry not declared in manifest: $entry")
            }
            val entryArgs = args.optJSONObject("args") ?: JSONObject()
            val entryArgsJson = entryArgs.toString()
            if (entryArgsJson.length > JobScheduler.MAX_ARGS_CHARS) {
                return PluginHostBridge.error("args too large (<= ${JobScheduler.MAX_ARGS_CHARS} chars)")
            }
            JobScheduler.sweep(this)
            val jobId = JobScheduler.schedule(
                vm = this,
                pluginId = pluginId,
                delayMs = delayMs,
                method = "",
                argsJson = entryArgsJson,
                fingerprint = netFingerprintOf(plugin),
                scriptEntry = entry,
            ) ?: return PluginHostBridge.error(
                "too many scheduled jobs (max ${JobScheduler.MAX_TIMERS_PER_PLUGIN})",
            )
            PluginHostBridge.ok(JSONObject().put("jobId", jobId))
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

private fun PaintViewModel.isActivePluginCallValid(expectedGen: Int, token: Long?, expectedAuth: Int = -1): Boolean =
    expectedGen == pluginDocGeneration &&
        (token == null || token == pluginScriptRunSeq) &&
        (expectedAuth < 0 || expectedAuth == PluginRunGuards.authEpoch)

/** 在引擎线程同步执行 (有界等待); notify=true 时 after 刷新脏标记; afterMain 在主线程执行镜像更新 */
internal fun <T> PaintViewModel.engineSync(
    notify: Boolean = false,
    timeoutMs: Long = 2500,
    afterMain: (() -> Unit)? = null,
    op: () -> T,
): T? {
    // 排队期间文档可能已切换或本次运行已被取代: 闭包内复核代际与运行令牌, 仍在排队的 op 不得落到新文档/新会话
    val wvCtx = webViewCallContext.get()
    val token = if (wvCtx != null) null else PluginRunContext.token.get()
    val gen = wvCtx?.docGen ?: if (token != null) pluginScriptDocGen else pluginDocGeneration
    val auth = PluginRunGuards.authEpoch
    if (!isActivePluginCallValid(gen, token, auth)) return null
    // 调用方等待的截止时刻: 调用方超时返回后, 引擎线程仍可能跑完 op 并迟到执行 after (主线程),
    // 那时既不能标脏文档 (notifyLayerChanged) 也不能再发镜像更新 (afterMain) —— 调用方已经按失败处理。
    val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
    var out: T? = null
    val latch = CountDownLatch(1)
    runCore(
        render = false,
        after = {
            if (android.os.SystemClock.uptimeMillis() <= deadline && isActivePluginCallValid(gen, token, auth)) {
                if (notify) notifyLayerChanged()
                afterMain?.invoke()
            }
            // countDown 必须无条件执行: 否则调用方永久阻塞在 await 上
            latch.countDown()
        },
    ) {
        if (!isActivePluginCallValid(gen, token, auth)) return@runCore
        out = op()
    }
    // 超时后不得读 out: 引擎线程可能仍在写 (latch 未 countDown 即无 happens-before)
    return if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) out else null
}

internal fun PaintViewModel.mainSync(timeoutMs: Long = 1500, op: () -> Unit): Boolean {
    val wvCtx = webViewCallContext.get()
    val token = if (wvCtx != null) null else PluginRunContext.token.get()
    val gen = wvCtx?.docGen ?: if (token != null) pluginScriptDocGen else pluginDocGeneration
    val auth = PluginRunGuards.authEpoch
    if (!isActivePluginCallValid(gen, token, auth)) return false
    var ran = false
    val latch = CountDownLatch(1)
    mainHandler.post {
        if (isActivePluginCallValid(gen, token, auth)) {
            op()
            ran = true
        }
        latch.countDown()
    }
    val inTime = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    return inTime && ran
}

/** 在主线程读镜像/协同状态 (Compose 快照状态只能在主线程读); 超时或已过期返回 null */
internal fun <T> PaintViewModel.mainRead(timeoutMs: Long = 1500, op: () -> T): T? {
    val wvCtx = webViewCallContext.get()
    val token = if (wvCtx != null) null else PluginRunContext.token.get()
    val gen = wvCtx?.docGen ?: if (token != null) pluginScriptDocGen else pluginDocGeneration
    val auth = PluginRunGuards.authEpoch
    if (!isActivePluginCallValid(gen, token, auth)) return null
    var out: T? = null
    var ran = false
    val latch = CountDownLatch(1)
    mainHandler.post {
        if (isActivePluginCallValid(gen, token, auth)) {
            out = op()
            ran = true
        }
        latch.countDown()
    }
    // 超时后不得读 out: 主线程可能仍在写 (latch 未 countDown 即无 happens-before)
    return if (latch.await(timeoutMs, TimeUnit.MILLISECONDS) && ran) out else null
}

/**
 * 单次 host.invoke 的主线程快照
 *
 * Compose 快照状态只能在主线程读写, 而分发层跑在 JS 工作线程: 所有镜像读取都走这份不可变副本,
 * 必须读活状态的协同门控再单独走 [mainRead]
 */
internal class PluginDispatchSnapshot(
    val plugins: List<InstalledPlugin>,
    val docWidth: Int,
    val docHeight: Int,
    val docName: String,
    val brushColor: String,
    val currentLayerIndex: Int,
    val layers: List<PaintViewModel.LayerUiState>,
    val userPalettes: List<PaintViewModel.ColorPaletteItem>,
    val collabActive: Boolean,
    val pluginFilterSessionActive: Boolean,
    val filterAdjustActive: Boolean,
    val transformPreviewActive: Boolean,
    val scriptOrConsoleBusy: Boolean = false,
)

/** 只能在主线程调用 */
internal fun PaintViewModel.capturePluginDispatchSnapshot(): PluginDispatchSnapshot =
    PluginDispatchSnapshot(
        plugins = installedPlugins.toList(),
        docWidth = docWidth,
        docHeight = docHeight,
        docName = docName,
        brushColor = brushColor,
        currentLayerIndex = currentLayerIndex,
        layers = layers.toList(),
        userPalettes = userPalettes.toList(),
        collabActive = collab.isActive,
        pluginFilterSessionActive = pluginFilterSession != null,
        filterAdjustActive = isFilterAdjustActive,
        transformPreviewActive = isHistoryBlockedByTransform,
        scriptOrConsoleBusy = pluginScriptBusy || pluginConsoleBusy,
    )

// ---------------------------------------------------------------- 插件视图态 / 私有 KV helpers

/**
 * 插件视图态写入 (zoom/rotation/绝对平移): 视口状态由 PaintingPage/CanvasTouchView 持有 (VM 只发命令 token),
 * 这里复用既有非手势入口 applyViewTransform, 门控与快捷动作视口步进完全一致
 * (视图锁定 / 绘画与多指手势进行中拒绝), 不触碰 pointerInput key 与手势采样 (AGENTS §4 铁律 5)。
 * 平移量按 CanvasViewportStep.apply 同一公式补偿, 保住视图中心内容不漂移。
 *
 * 传入 [panDocX] / [panDocY] (文档像素, 两者必须同时给) 时走**绝对平移**分支: 让该文档点落在视口中心,
 * 缩放/旋转保持当前值, 不再套 "ratio × 旋转矩阵" 保中心补偿 (两者同时给时绝对平移优先);
 * 两个参数都为 null 时行为与既有 zoom/rotation 写入完全一致。
 * 返回 null 表示已生效, 否则为错误原因。
 */
private fun PaintViewModel.applyPluginViewport(
    zoom: Float?,
    rotationDeg: Float?,
    panDocX: Double? = null,
    panDocY: Double? = null,
): String? {
    var reject: String? = null
    val done = mainSync {
        val view = canvasHost
        when {
            view == null -> reject = "canvas view unavailable"
            isViewTransformLocked -> reject = "view transform locked"
            view.isInteracting || view.isTransformActive -> reject = "view busy"
            else -> {
                val curZoom = view.canvasZoom
                val nextZoom = (zoom ?: curZoom).coerceIn(0.02f, 128f)
                val nextRotation = rotationDeg ?: view.canvasRotation
                if (panDocX != null && panDocY != null) {
                    val centered = view.panCenteringDocPoint(panDocX.toFloat(), panDocY.toFloat())
                    if (centered == null) {
                        reject = "invalid viewport transform"
                    } else {
                        // 既有入口内部取消复位/吸附动画并经 onTransform 回写 UI 视口状态
                        view.applyViewTransform(nextZoom, nextRotation, centered.first, centered.second)
                    }
                } else {
                    val ratio = if (curZoom > 0f) nextZoom / curZoom else 1f
                    val radians = Math.toRadians((nextRotation - view.canvasRotation).toDouble())
                    val c = cos(radians).toFloat()
                    val s = sin(radians).toFloat()
                    val panX = ratio * (view.canvasPanX * c - view.canvasPanY * s)
                    val panY = ratio * (view.canvasPanX * s + view.canvasPanY * c)
                    if (!panX.isFinite() || !panY.isFinite()) {
                        reject = "invalid viewport transform"
                    } else {
                        // 既有入口内部取消复位/吸附动画并经 onTransform 回写 UI 视口状态
                        view.applyViewTransform(nextZoom, nextRotation, panX, panY)
                    }
                }
            }
        }
    }
    if (!done) return "main thread timeout"
    return reject
}

/** 校验插件私有 KV 键名 (非空且不超过长度上限) */
private fun validatePluginStoreKey(args: JSONObject): String? {
    val key = args.optString("key", "")
    return if (key.isBlank() || key.length > PLUGIN_STORE_KEY_MAX) null else key
}

/** 读插件私有 KV (缺失/损坏回落空对象); 与写入同在主线程, 读-改-写串行 */
private fun readPluginStore(prefs: android.content.SharedPreferences, pluginId: String): JSONObject =
    try {
        JSONObject(prefs.getString(PLUGIN_STORE_KEY_PREFIX + pluginId, null) ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

/** 每个 ViewModel 独立持有，扩展属性只转发访问。 */
internal class PluginScriptState {
    var pluginScriptBusy: Boolean by mutableStateOf(false)
    var pluginScriptLastResult: String? by mutableStateOf(null)
    var pluginScriptEntry: String? by mutableStateOf(null)
    var pluginExportRequest: String? by mutableStateOf(null)
    var pluginExportRequestConsumed: Boolean by mutableStateOf(false)
    var activePluginToolId: String? by mutableStateOf(null)
    @Volatile var docGeneration: Int = 0
    @Volatile var scriptDocGen: Int = -1
    @Volatile var runSeq: Long = 0L
    @Volatile var eventFloor: Long = 0L
}
