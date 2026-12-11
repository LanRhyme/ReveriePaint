/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * NetJobRegistry.kt - net.request / net.stream 在途作业表 (有界) 与结果写回插件 KV
 *
 * 设计:
 * - 响应体一律落文件 (filesDir/plugin_net/<pluginId>/<jobId>.bin), 不在内存里堆积; 同步 net.fetch 才走内存
 * - 插件 KV 走与 store.set 同一把 prefs 键 (plugin_store_<pluginId>), 条目键 `net:<jobId>`;
 *   条目只放元数据 + 小响应体内联, 大响应体由 net.result 从文件分段读取
 * - 在途 job 数 (每插件/全局) 与保留 job 数都有硬上限, 超限直接拒绝而不是排队
 * - 写回前复核插件仍安装且启用、文档代际未变; 复核不过只清理不写回
 */
package com.reverie.paint.core.plugin

import android.os.Looper
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.model.plugin.PluginPathGuard
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 单个异步网络作业的运行态 (跨线程读写, 故全部 @Volatile / 原子类型) */
internal class NetJob(
    val jobId: String,
    val pluginId: String,
    val kind: String,
    val docGen: Int,
    val createdAt: Long,
    val file: File,
) {
    val cancel = AtomicBoolean(false)
    val connSlot = AtomicReference<HttpURLConnection?>(null)

    @Volatile
    var future: Future<*>? = null

    @Volatile
    var state: String = "running"

    @Volatile
    var status: Int = 0

    @Volatile
    var bytes: Long = 0L

    @Volatile
    var truncated: Boolean = false

    @Volatile
    var chunks: Int = 0

    @Volatile
    var error: String? = null

    @Volatile
    var headersJson: String = "{}"

    @Volatile
    var finishedAt: Long = 0L
}

internal object NetJobRegistry {

    const val KIND_REQUEST = "request"
    const val KIND_STREAM = "stream"

    /** 与 PluginHostMethods 的 store.* 同一把 prefs 键 (两处必须保持一致) */
    private const val STORE_KEY_PREFIX = "plugin_store_"
    private const val NET_KEY_PREFIX = "net:"
    private const val DIR = "plugin_net"

    private const val MAX_INFLIGHT_PER_PLUGIN = 4
    private const val MAX_INFLIGHT_TOTAL = 12
    private const val MAX_RETAINED_PER_PLUGIN = 6

    /** 每插件已完成的响应体落盘总量上限 (超出按最旧淘汰) */
    private const val BODY_BUDGET_BYTES = 64L * 1024 * 1024

    /** 单条 KV 条目上限 (远小于 store.set 的 8KB, 免得挤爆插件自己的 64KB 配额) */
    private const val STORE_ENTRY_MAX = 4 * 1024
    private const val STORE_QUOTA_BYTES = 64 * 1024
    private const val INLINE_BODY_MAX = 2 * 1024

    /** 流式作业: 每多少块复核一次插件存活 / 刷新一次 KV 进度 */
    private const val LIVENESS_EVERY_CHUNKS = 32
    private const val PROGRESS_EVERY_CHUNKS = 8

    private val lock = Any()
    private val jobs = LinkedHashMap<String, NetJob>()
    private var counter = 0L

    // ---------------------------------------------------------------- 作业生命周期

    /** 申请一个作业槽位; 返回 null 表示超限 (调用方返回错误信封) */
    fun createJob(vm: PaintViewModel, pluginId: String, kind: String): NetJob? {
        if (!PluginPathGuard.isValidPluginId(pluginId)) return null
        val dir = File(File(vm.appContext.filesDir, DIR), pluginId)
        val evicted = ArrayList<NetJob>()
        val job = synchronized(lock) {
            var inflightPlugin = 0
            var inflightTotal = 0
            var retainedPlugin = 0
            var retainedBytes = 0L
            for (j in jobs.values) {
                if (j.state == "running") {
                    inflightTotal++
                    if (j.pluginId == pluginId) inflightPlugin++
                }
                if (j.pluginId == pluginId) {
                    retainedPlugin++
                    if (j.state != "running") retainedBytes += j.bytes
                }
            }
            if (inflightPlugin >= MAX_INFLIGHT_PER_PLUGIN || inflightTotal >= MAX_INFLIGHT_TOTAL) {
                PluginDiagnostics.log("net.jobRejected", "plugin" to pluginId, "reason" to "inflight")
                return@synchronized null
            }
            // 保留数/落盘字节超限: 先淘汰本插件已完成的旧作业 (删文件 + 清 KV)
            while (retainedPlugin >= MAX_RETAINED_PER_PLUGIN || retainedBytes > BODY_BUDGET_BYTES) {
                val old = jobs.values.firstOrNull { it.pluginId == pluginId && it.state != "running" }
                if (old == null) break
                jobs.remove(old.jobId)
                evicted.add(old)
                retainedPlugin--
                retainedBytes -= old.bytes
            }
            if (retainedPlugin >= MAX_RETAINED_PER_PLUGIN) {
                PluginDiagnostics.log("net.jobRejected", "plugin" to pluginId, "reason" to "retained")
                return@synchronized null
            }
            val jobId = "n" + java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + (++counter)
            val created = NetJob(
                jobId = jobId,
                pluginId = pluginId,
                kind = kind,
                docGen = vm.pluginDocGeneration,
                createdAt = System.currentTimeMillis(),
                file = File(dir, "$jobId.bin"),
            )
            jobs[jobId] = created
            created
        } ?: return null
        for (old in evicted) dropJob(vm, old)
        return job
    }

    /** 写初始 KV 条目并在后台线程池启动请求; onFinished 在作业彻底收尾后调用一次 (用于归还并发闸门) */
    fun startHttp(job: NetJob, vm: PaintViewModel, req: NetRequest, onFinished: () -> Unit = {}) {
        writeStoreEntry(vm, job, entryJson(job))
        var onChunk: ((Long) -> Unit)? = null
        if (job.kind == KIND_STREAM) {
            onChunk = { total: Long ->
                job.bytes = total
                job.chunks++
                if (!job.cancel.get()) {
                    if (job.chunks % LIVENESS_EVERY_CHUNKS == 0 &&
                        !pluginSessionAlive(vm, job.pluginId, job.docGen)
                    ) {
                        abortJob(job, "plugin session ended")
                    } else {
                        // 事件环只有 256 条: 32MiB 流式会发 512 条 chunk 事件把环冲掉,
                        // 故只在进度节点发事件, 脚本以 net.done + net.result(offset) 为准
                        if (job.chunks % PROGRESS_EVERY_CHUNKS == 0) {
                            PluginEvents.post("net.chunk", job.jobId)
                            writeStoreEntry(vm, job, entryJson(job))
                        }
                    }
                }
            }
        }
        job.future = try {
            NetExecutors.http.submit(
                Runnable {
                    try {
                        val outcome = try {
                            NetHttpClient.execute(req, job.cancel, job.connSlot, job.file, onChunk)
                        } catch (t: Throwable) {
                            NetOutcome.failure("network error: ${t.javaClass.simpleName}")
                        }
                        finish(job, vm, outcome)
                    } finally {
                        onFinished()
                    }
                },
            )
        } catch (t: Throwable) {
            finish(job, vm, NetOutcome.failure("cannot start request: ${t.javaClass.simpleName}"))
            onFinished()
            null
        }
    }

    private fun finish(job: NetJob, vm: PaintViewModel, outcome: NetOutcome) {
        val alive = pluginAlive(vm, job.pluginId, job.docGen)
        if (outcome.cancelled || job.cancel.get() || !alive) {
            // 被取消 / 插件已停用卸载 / 文档已切换: 只清理, 绝不写回结果也不发事件
            job.state = "cancelled"
            job.error = outcome.error ?: "cancelled"
            synchronized(lock) { jobs.remove(job.jobId) }
            dropJob(vm, job)
            PluginDiagnostics.log(
                "net.cancelled",
                "plugin" to job.pluginId,
                "job" to job.jobId,
                "reason" to job.error,
            )
            return
        }
        job.status = outcome.status
        job.bytes = outcome.bytes
        job.truncated = outcome.truncated
        job.headersJson = outcome.headers.toString()
        job.error = outcome.error
        job.finishedAt = System.currentTimeMillis()
        job.state = if (outcome.error != null) "error" else "done"
        writeStoreEntry(vm, job, entryJson(job))
        PluginEvents.post("net.done", job.jobId)
        PluginDiagnostics.log(
            "net.done",
            "plugin" to job.pluginId,
            "job" to job.jobId,
            "kind" to job.kind,
            "status" to job.status,
            "bytes" to job.bytes,
            "err" to job.error,
        )
    }

    // ---------------------------------------------------------------- 查询 / 取消

    /** 只能取本插件自己的作业 (跨插件读取一律按未知作业拒绝) */
    fun find(jobId: String, pluginId: String): NetJob? {
        if (jobId.isEmpty()) return null
        val job = synchronized(lock) { jobs[jobId] } ?: return null
        return if (job.pluginId == pluginId) job else null
    }

    fun cancelJob(vm: PaintViewModel, pluginId: String, jobId: String): Boolean {
        val job = find(jobId, pluginId) ?: return false
        abortJob(job, "cancelled by plugin")
        synchronized(lock) { jobs.remove(jobId) }
        dropJob(vm, job)
        return true
    }

    /** 插件停用/卸载: 取消在途作业并清掉它的全部落盘产物 */
    fun cancelPlugin(vm: PaintViewModel, pluginId: String, reason: String) {
        val mine = synchronized(lock) { jobs.values.filter { it.pluginId == pluginId }.toList() }
        for (j in mine) {
            abortJob(j, reason)
            synchronized(lock) { jobs.remove(j.jobId) }
            dropJob(vm, j)
        }
        try {
            File(File(vm.appContext.filesDir, DIR), pluginId).delete()
        } catch (_: Throwable) {
        }
        if (mine.isNotEmpty()) {
            PluginDiagnostics.log("net.cancelPlugin", "plugin" to pluginId, "reason" to reason, "jobs" to mine.size)
        }
    }

    /** 文档切换/退出: 取消全部在途作业 */
    fun cancelAll(vm: PaintViewModel, reason: String) {
        val all = synchronized(lock) { jobs.values.toList() }
        for (j in all) {
            abortJob(j, reason)
            synchronized(lock) { jobs.remove(j.jobId) }
            dropJob(vm, j)
        }
        if (all.isNotEmpty()) {
            PluginDiagnostics.log("net.cancelAll", "reason" to reason, "jobs" to all.size)
        }
    }

    /** 惰性清扫: 插件已停用/卸载或文档代际已变 → 取消并回收 (注册新作业时顺带跑一次) */
    fun sweep(vm: PaintViewModel) {
        val snapshot = synchronized(lock) { jobs.values.toList() }
        if (snapshot.isEmpty()) return
        val docGen = vm.pluginDocGeneration
        // 读不到主线程状态时本次不清扫 (finish 里还有逐作业的严格复核兜底)
        val alive = enabledPluginIds(vm) ?: return
        for (j in snapshot) {
            if (j.docGen != docGen || j.pluginId !in alive) {
                abortJob(j, "sweep: plugin session ended")
                synchronized(lock) { jobs.remove(j.jobId) }
                dropJob(vm, j)
            }
        }
    }

    private fun abortJob(job: NetJob, reason: String) {
        if (!job.cancel.compareAndSet(false, true)) return
        try {
            job.connSlot.get()?.disconnect()
        } catch (_: Throwable) {
        }
        try {
            job.future?.cancel(true)
        } catch (_: Throwable) {
        }
        PluginDiagnostics.log("net.abort", "plugin" to job.pluginId, "job" to job.jobId, "reason" to reason)
    }

    private fun dropJob(vm: PaintViewModel, job: NetJob) {
        try {
            job.file.delete()
        } catch (_: Throwable) {
        }
        removeStoreKeys(vm, job.pluginId, listOf(NET_KEY_PREFIX + job.jobId))
    }

    // ---------------------------------------------------------------- 响应体读取

    /** 从作业文件读一段 (offset 越界返回空数组; 文件不可用返回 null) */
    fun readBody(job: NetJob, offset: Long, maxBytes: Int): ByteArray? {
        val f = job.file
        if (!f.isFile) return null
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                if (offset >= len) return@use ByteArray(0)
                raf.seek(offset)
                val want = minOf(maxBytes.toLong(), len - offset).toInt()
                val buf = ByteArray(want)
                var read = 0
                while (read < want) {
                    val n = raf.read(buf, read, want - read)
                    if (n < 0) break
                    read += n
                }
                if (read == want) buf else buf.copyOf(read)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun contentTypeOf(job: NetJob): String = try {
        JSONObject(job.headersJson).optString("content-type", "")
    } catch (_: Exception) {
        ""
    }

    // ---------------------------------------------------------------- 插件 KV

    private fun entryJson(job: NetJob): JSONObject {
        val o = JSONObject()
            .put("state", job.state)
            .put("kind", job.kind)
            .put("status", job.status)
            .put("bytes", job.bytes)
            .put("truncated", job.truncated)
            .put("chunks", job.chunks)
            .put("ts", if (job.finishedAt > 0L) job.finishedAt else job.createdAt)
        val err = job.error
        if (err != null) o.put("error", err)
        if (job.state == "done" && job.bytes in 1L..INLINE_BODY_MAX.toLong()) {
            val data = readBody(job, 0L, INLINE_BODY_MAX)
            if (data != null) {
                val (encoding, body) = NetHttpClient.bodyField(data, NetHttpClient.isTextual(contentTypeOf(job)))
                o.put("encoding", encoding).put("body", body)
            }
        }
        if (o.toString().length > STORE_ENTRY_MAX) o.remove("body")
        return o
    }

    /** 读-改-写统一在主线程串行 (与 store.set 同一路径), 避免并发脚本互相覆盖 */
    private fun writeStoreEntry(vm: PaintViewModel, job: NetJob, value: JSONObject): Boolean {
        val text = value.toString()
        val ok = vm.mainRead {
            try {
                val prefs = vm.prefs
                val obj = try {
                    JSONObject(prefs.getString(STORE_KEY_PREFIX + job.pluginId, null) ?: "{}")
                } catch (_: Exception) {
                    JSONObject()
                }
                obj.put(NET_KEY_PREFIX + job.jobId, text)
                var serialized = obj.toString()
                if (serialized.toByteArray(Charsets.UTF_8).size > STORE_QUOTA_BYTES) {
                    // 先挤掉本插件自己的 net 条目 (保留当前这条), 再不行全部清掉; 绝不挤掉插件自有键
                    evictNetEntries(obj, NET_KEY_PREFIX + job.jobId)
                    serialized = obj.toString()
                    if (serialized.toByteArray(Charsets.UTF_8).size > STORE_QUOTA_BYTES) {
                        evictNetEntries(obj, null)
                        serialized = obj.toString()
                    }
                }
                if (serialized.toByteArray(Charsets.UTF_8).size > STORE_QUOTA_BYTES) return@mainRead false
                prefs.edit().putString(STORE_KEY_PREFIX + job.pluginId, serialized).apply()
                true
            } catch (_: Exception) {
                false
            }
        }
        if (ok != true) {
            PluginDiagnostics.log("net.storeFail", "plugin" to job.pluginId, "job" to job.jobId)
        }
        return ok == true
    }

    private fun removeStoreKeys(vm: PaintViewModel, pluginId: String, keys: List<String>): Boolean {
        if (keys.isEmpty()) return true
        val ok = vm.mainRead {
            try {
                val prefs = vm.prefs
                val obj = try {
                    JSONObject(prefs.getString(STORE_KEY_PREFIX + pluginId, null) ?: "{}")
                } catch (_: Exception) {
                    JSONObject()
                }
                var changed = false
                for (k in keys) {
                    if (obj.has(k)) {
                        obj.remove(k)
                        changed = true
                    }
                }
                // 插件已卸载时不要把键写回去 (只删不写)
                if (changed) {
                    prefs.edit().putString(STORE_KEY_PREFIX + pluginId, obj.toString()).apply()
                }
                true
            } catch (_: Exception) {
                false
            }
        }
        return ok == true
    }

    private fun evictNetEntries(obj: JSONObject, keep: String?) {
        val stale = ArrayList<String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.startsWith(NET_KEY_PREFIX) && k != keep) stale.add(k)
        }
        for (k in stale) obj.remove(k)
    }

    // ---------------------------------------------------------------- 存活复核

    private fun pluginAlive(vm: PaintViewModel, pluginId: String, docGen: Int): Boolean =
        pluginSessionAlive(vm, pluginId, docGen)
}

/**
 * 插件会话是否仍有效: 文档代际未变 + 插件仍安装且启用。
 *
 * 主线程直接读镜像; 后台线程走 [mainRead] (读不到主线程状态按已失效处理, fail-closed)。
 * 注意 mainRead/mainSync 内部会 post 到主线程并阻塞等待, 绝不能在主线程上调用。
 */
internal fun pluginSessionAlive(vm: PaintViewModel, pluginId: String, docGen: Int): Boolean {
    if (vm.pluginDocGeneration != docGen) return false
    val check = { vm.installedPlugins.any { it.id == pluginId && it.enabled && !it.isBroken } }
    return if (Looper.myLooper() == Looper.getMainLooper()) {
        check()
    } else {
        vm.mainRead { check() } ?: false
    }
}

/** 当前启用且未损坏的插件 id 集合 (批量读, 清扫用); 后台线程读不到主线程状态时返回 null */
internal fun enabledPluginIds(vm: PaintViewModel): Set<String>? {
    val read = { vm.installedPlugins.filter { it.enabled && !it.isBroken }.map { it.id }.toSet() }
    return if (Looper.myLooper() == Looper.getMainLooper()) read() else vm.mainRead { read() }
}
