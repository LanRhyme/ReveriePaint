/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostNet.kt - 网络与后台任务 (net.* / jobs.*)
 *
 * 方法表在 PluginHostMethods 里汇总; 本文件只负责自己这一域的权限门控/参数校验/错误信封。
 *
 * 线程模型 (handler 跑在插件 JS 工作线程 / WebView 宿主线程, 全程不碰主线程阻塞):
 * - net.fetch: 在有界线程池里执行 HTTP, 调用线程 Future.get(超时+余量) 有界等待
 * - net.request / net.stream: 立即返回 jobId, 请求在后台线程池执行, 完成后写插件 KV 并发事件
 * - jobs.after: mainHandler.postDelayed 定时, 到点在主线程复核会话, 再由后台单线程重入分发层
 *
 * 主线程守卫: net.fetch / net.request / net.stream / net.result / net.cancel 一律拒绝主线程调用
 * (同步等网络 / 读盘 base64 / 取消时的 prefs 往返与删文件都会卡 UI);
 * 宿主侧的取消路径 (停用/卸载/切文档/覆盖升级) 走 NetJobRegistry/JobScheduler 自己的主线程安全分支。
 *
 * 取消时机: 作业收尾/流式分块/定时到点都复核 "插件仍安装启用 + 文档代际未变 + 身份指纹未变";
 * 另提供 NetJobRegistry.cancelPlugin/cancelAll 与 JobScheduler.cancelPlugin/cancelAll 供宿主显式挂接。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** net.fetch 同步超时上限: 超过宿主调用 deadline (脚本 10s / 控件树 5s) 的结果会被 C++ 丢弃 */
private const val NET_FETCH_MAX_TIMEOUT_MS = 5_000

/** net.fetch 等待上限 = 请求超时 + 余量 (连接/读超时各自独立, 余量覆盖排队与收尾) */
private const val NET_FETCH_SLACK_MS = 2_000L

internal val pluginNetMethods: Map<String, PluginHostHandler> = mapOf(
    "net.fetch" to ::netFetch,
    "net.request" to ::netRequest,
    "net.stream" to ::netStream,
    "net.result" to ::netResult,
    "net.cancel" to ::netCancel,
    "jobs.after" to ::jobsAfter,
    "jobs.cancel" to ::jobsCancel,
)

/** 只记 host: URL 里的 query 常带 token, 不进诊断日志 */
private fun hostOf(url: String): String = try {
    URL(url).host
} catch (_: Exception) {
    ""
}

/**
 * net.fetch — 同步有界请求。
 *
 * 参数: {url, method?, headers?, body?, bodyEncoding?, timeoutMs?, maxBytes?}
 * 返回: {status, headers, bytes, truncated, url, encoding("utf8"|"base64"), body}
 * 权限: network
 */
private fun netFetch(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.NETWORK)) return ctx.denied(PluginPermission.NETWORK)
    // WebView JavaBridge 走主线程: 同步等待最长可达超时上限, 会直接 ANR
    if (isMainThread()) {
        return PluginHostBridge.error("net.fetch blocks the calling thread; use net.request from UI bridges")
    }
    val (req, err) = NetRequestParser.parse(ctx.args, NetLimits.DEFAULT_MAX_BYTES)
    if (req == null) return PluginHostBridge.error(err ?: "invalid request")
    // 同步调用受宿主调用超时 (脚本 10s / 控件树 5s) 约束, 超时后结果会被 C++ deadline 丢弃
    if (req.timeoutMs > NET_FETCH_MAX_TIMEOUT_MS) {
        return PluginHostBridge.error("net.fetch timeout must be <= ${NET_FETCH_MAX_TIMEOUT_MS}ms; use net.request")
    }
    if (!NetGate.tryAcquire()) return PluginHostBridge.error("network busy")

    val cancel = AtomicBoolean(false)
    val slot = AtomicReference<HttpURLConnection?>(null)
    var future: Future<NetOutcome>? = null
    var gateHandedOff = false
    try {
        val f = NetExecutors.http.submit(Callable {
            try {
                NetHttpClient.execute(req, cancel, slot, null, null)
            } finally {
                // 闸门必须由真正干完活的线程归还: 调用方超时返回时任务还在跑, 在外面归还会突破并发上限
                NetGate.release()
            }
        })
        gateHandedOff = true
        future = f
        val outcome = try {
            f.get(req.timeoutMs.toLong() + NET_FETCH_SLACK_MS, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            cancel.set(true)
            try {
                slot.get()?.disconnect()
            } catch (_: Throwable) {
            }
            PluginDiagnostics.log("net.fetchTimeout", "plugin" to ctx.pluginId, "host" to hostOf(req.url))
            return PluginHostBridge.error("request timed out")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            cancel.set(true)
            try {
                slot.get()?.disconnect()
            } catch (_: Throwable) {
            }
            return PluginHostBridge.error("request interrupted")
        } catch (t: Throwable) {
            return PluginHostBridge.error("network error: ${t.javaClass.simpleName}")
        }

        if (outcome.cancelled) return PluginHostBridge.error("request cancelled")
        val outcomeError = outcome.error
        if (outcomeError != null) return PluginHostBridge.error(outcomeError)

        val bytes = outcome.bodyBytes ?: ByteArray(0)
        val textual = NetHttpClient.isTextual(outcome.headers.optString("content-type", ""))
        val (encoding, body) = NetHttpClient.bodyField(bytes, textual)
        PluginDiagnostics.log(
            "net.fetch",
            "plugin" to ctx.pluginId,
            "host" to hostOf(req.url),
            "method" to req.method,
            "status" to outcome.status,
            "bytes" to outcome.bytes,
            "truncated" to outcome.truncated,
        )
        return PluginHostBridge.ok(
            JSONObject()
                .put("status", outcome.status)
                .put("headers", outcome.headers)
                .put("bytes", outcome.bytes)
                .put("truncated", outcome.truncated)
                .put("url", outcome.finalUrl)
                .put("encoding", encoding)
                .put("body", body),
        )
    } catch (t: Throwable) {
        // 工作线程未捕获异常会杀进程: 任何漏网异常都转成错误信封
        return PluginHostBridge.error("network error: ${t.javaClass.simpleName}")
    } finally {
        if (!gateHandedOff) NetGate.release()
        try {
            future?.cancel(true)
        } catch (_: Throwable) {
        }
    }
}

/**
 * net.request — 异步请求, 完成后写插件 KV (`net:<jobId>`) 并发 net.done 事件。
 *
 * 参数: {url, method?, headers?, body?, bodyEncoding?, timeoutMs?, maxBytes?}
 * 返回: {jobId}
 * 权限: network
 */
private fun netRequest(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.NETWORK)) return ctx.denied(PluginPermission.NETWORK)
    // 主线程调用会在写 KV 时 mainRead 自锁 (post 回主线程并阻塞等待)
    if (isMainThread()) {
        return PluginHostBridge.error("net.request must be called off the main thread")
    }
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val (req, err) = NetRequestParser.parse(ctx.args, NetLimits.DEFAULT_MAX_BYTES)
    if (req == null) return PluginHostBridge.error(err ?: "invalid request")
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    val fingerprint = netFingerprintOf(plugin)
    NetJobRegistry.sweep(ctx.vm)
    val job = NetJobRegistry.createJob(ctx.vm, ctx.pluginId, NetJobRegistry.KIND_REQUEST, fingerprint)
        ?: return PluginHostBridge.error("too many in-flight network jobs")
    if (!NetGate.tryAcquire()) {
        NetJobRegistry.cancelJob(ctx.vm, ctx.pluginId, job.jobId)
        return PluginHostBridge.error("network busy")
    }
    PluginDiagnostics.log("net.request", "plugin" to ctx.pluginId, "job" to job.jobId, "host" to hostOf(req.url))
    NetJobRegistry.startHttp(job, ctx.vm, req) { NetGate.release() }
    return PluginHostBridge.ok(JSONObject().put("jobId", job.jobId))
}

/**
 * net.stream — 异步流式请求, 每块 (≤64 KiB) 追加落盘并发 net.chunk, 结束发 net.done。
 *
 * 参数: {url, method?, headers?, body?, bodyEncoding?, timeoutMs?, maxBytes?(默认 32 MiB)}
 * 返回: {jobId}
 * 权限: network
 */
private fun netStream(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.NETWORK)) return ctx.denied(PluginPermission.NETWORK)
    // 主线程调用会在写 KV 时 mainRead 自锁 (post 回主线程并阻塞等待)
    if (isMainThread()) {
        return PluginHostBridge.error("net.stream must be called off the main thread")
    }
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val (req, err) = NetRequestParser.parse(ctx.args, NetLimits.MAX_MAX_BYTES)
    if (req == null) return PluginHostBridge.error(err ?: "invalid request")
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    val fingerprint = netFingerprintOf(plugin)
    NetJobRegistry.sweep(ctx.vm)
    val job = NetJobRegistry.createJob(ctx.vm, ctx.pluginId, NetJobRegistry.KIND_STREAM, fingerprint)
        ?: return PluginHostBridge.error("too many in-flight network jobs")
    if (!NetGate.tryAcquire()) {
        NetJobRegistry.cancelJob(ctx.vm, ctx.pluginId, job.jobId)
        return PluginHostBridge.error("network busy")
    }
    PluginDiagnostics.log("net.stream", "plugin" to ctx.pluginId, "job" to job.jobId, "host" to hostOf(req.url))
    NetJobRegistry.startHttp(job, ctx.vm, req) { NetGate.release() }
    return PluginHostBridge.ok(JSONObject().put("jobId", job.jobId))
}

/**
 * net.result — 分段读取异步作业的响应体 (大响应体不进 prefs, 从作业文件按 offset 读)。
 *
 * 参数: {jobId, offset?, maxBytes?(默认 64 KiB, 上限 1 MiB)}
 * 返回: {jobId, kind, state, status, headers, bytes, truncated, chunks, offset, nextOffset, eof, encoding, body, error?}
 * 权限: network; 只能读本插件自己的作业
 */
private fun netResult(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.NETWORK)) return ctx.denied(PluginPermission.NETWORK)
    // 读文件 + base64 (1MiB → 1.4MB 字符串) 绝不能上主线程
    if (isMainThread()) {
        return PluginHostBridge.error("net.result must be called off the main thread")
    }
    val jobId = ctx.args.optString("jobId", "")
    if (jobId.isEmpty()) return PluginHostBridge.error("jobId required")
    val job = NetJobRegistry.find(jobId, ctx.pluginId) ?: return PluginHostBridge.error("unknown job")
    val offset = ctx.args.optLong("offset", 0L).coerceAtLeast(0L)
    val maxBytes = ctx.args.optLong("maxBytes", NetLimits.CHUNK_BYTES.toLong())
        .coerceIn(1L, NetLimits.MAX_RESULT_BYTES)

    val out = JSONObject()
        .put("jobId", job.jobId)
        .put("kind", job.kind)
        .put("state", job.state)
        .put("status", job.status)
        .put("bytes", job.bytes)
        .put("truncated", job.truncated)
        .put("chunks", job.chunks)
        .put("offset", offset)
    val jobError = job.error
    if (jobError != null) out.put("error", jobError)
    try {
        out.put("headers", JSONObject(job.headersJson))
    } catch (_: Exception) {
        out.put("headers", JSONObject())
    }

    val data = NetJobRegistry.readBody(job, offset, maxBytes.toInt())
    if (data == null) {
        out.put("encoding", "none")
            .put("body", JSONObject.NULL)
            .put("eof", job.state != "running")
        return PluginHostBridge.ok(out)
    }
    val textual = NetHttpClient.isTextual(NetJobRegistry.contentTypeOf(job))
    val (encoding, body) = NetHttpClient.bodyField(data, textual)
    val next = offset + data.size
    out.put("encoding", encoding)
        .put("body", body)
        .put("nextOffset", next)
        .put("eof", job.state != "running" && next >= job.bytes)
    return PluginHostBridge.ok(out)
}

/** net.cancel — 取消本插件自己的在途作业并清理落盘产物。参数 {jobId}; 权限: network */
private fun netCancel(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.NETWORK)) return ctx.denied(PluginPermission.NETWORK)
    // 取消要断连 + 删落盘文件 + 写 prefs, 主线程调用一律拒绝 (宿主自身的取消路径走 NetJobRegistry 主线程安全分支)
    if (isMainThread()) {
        return PluginHostBridge.error("net.cancel must be called off the main thread")
    }
    val jobId = ctx.args.optString("jobId", "")
    if (jobId.isEmpty()) return PluginHostBridge.error("jobId required")
    return PluginHostBridge.ok(NetJobRegistry.cancelJob(ctx.vm, ctx.pluginId, jobId))
}

/**
 * jobs.after — 延迟后由宿主重入一次 Host API。
 *
 * 参数: {delayMs(0..600000), method, args}
 * 返回: {jobId}
 * 权限: 不额外要求 (到点重入时仍按目标方法自身的权限与协同门控校验; 插件已停用/卸载则不派发)
 * 限制: 每插件最多 8 个定时任务; 不允许再排 jobs.* (防定时器放大)、宿主内部 __ 通道,
 *       以及会长时间阻塞调用线程的方法 (net.fetch 等: 到点派发全程持 webViewBridgeLock, 主线程 WebView 同步桥等同一把锁 → ANR)
 */
private fun jobsAfter(ctx: PluginHostContext): String {
    val vm = ctx.vm
    if (!vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val delayMs = ctx.args.optLong("delayMs", 0L)
    if (delayMs < 0L || delayMs > JobScheduler.MAX_DELAY_MS) {
        return PluginHostBridge.error("delayMs must be 0..${JobScheduler.MAX_DELAY_MS}")
    }
    val method = ctx.args.optString("method", "").trim()
    if (method.isEmpty() || method.length > JobScheduler.MAX_METHOD_CHARS) {
        return PluginHostBridge.error("method required (<= ${JobScheduler.MAX_METHOD_CHARS} chars)")
    }
    JobScheduler.rejectReason(method)?.let { return PluginHostBridge.error(it) }
    val argsObj = ctx.args.optJSONObject("args") ?: JSONObject()
    val argsJson = argsObj.toString()
    if (argsJson.length > JobScheduler.MAX_ARGS_CHARS) {
        return PluginHostBridge.error("args too large (<= ${JobScheduler.MAX_ARGS_CHARS} chars)")
    }
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    JobScheduler.sweep(vm)
    val jobId = JobScheduler.schedule(vm, ctx.pluginId, delayMs, method, argsJson, netFingerprintOf(plugin))
        ?: return PluginHostBridge.error("too many scheduled jobs (max ${JobScheduler.MAX_TIMERS_PER_PLUGIN})")
    return PluginHostBridge.ok(JSONObject().put("jobId", jobId))
}

/** jobs.cancel — 取消本插件自己的定时任务。参数 {jobId} */
private fun jobsCancel(ctx: PluginHostContext): String {
    val jobId = ctx.args.optString("jobId", "")
    if (jobId.isEmpty()) return PluginHostBridge.error("jobId required")
    return PluginHostBridge.ok(JobScheduler.cancelJob(ctx.pluginId, jobId))
}
