/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * NetJobRegistry.kt - net.request / net.stream 在途作业表 (有界) 与结果写回插件 KV
 *
 * 设计:
 * - 响应体一律落文件 (filesDir/plugin_net/<pluginId>/<jobId>.bin), 不在内存里堆积; 同步 net.fetch 才走内存
 * - 插件 KV 走与 store.set 同一把 prefs 键 (plugin_store_<pluginId>), 条目键 `net:<jobId>`;
 *   条目只放元数据 + 小响应体内联, 大响应体由 net.result 从文件分段读取
 * - 在途 job 数 (每插件/全局) 与保留 job 数都有硬上限, 超限直接拒绝而不是排队
 * - 写回前复核插件仍安装且启用、文档代际未变、插件身份指纹未变 (未被覆盖升级/改授权); 复核不过只清理不写回
 * - 取消/清理路径 (setPluginEnabled / onPluginUninstalled / 覆盖升级 cancelAll / resetPluginRuntimeState)
 *   全部可能在主线程上跑: 写 prefs 走 runOnMain (主线程直接同步执行, 不再 post 回自己自锁),
 *   删文件/删目录走 runIoCleanup (主线程时挪到后台单线程, 不做主线程 IO)
 * - 进程被杀后 .bin 会永久滞留: 注册新作业时顺带清扫 plugin_net 下超过 1 小时未修改的残留
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * 作业创建时的插件身份指纹。
 *
 * 后台线程读不到授权纪元 (private 于 PaintViewModelPluginScript, 且后台路径没有 run token),
 * 用"版本 + 安装时间 + 授权集"替代: 覆盖升级 (storedVersion/installedAt 变) 与授权集变更
 * 都能在 finish / 流式进度节点被复核出来, 不必依赖宿主显式取消。
 */
internal class NetPluginFingerprint(
    val version: String,
    val installedAt: Long,
    val granted: Set<PluginPermission>,
) {
    fun matches(plugin: InstalledPlugin): Boolean =
        plugin.storedVersion == version &&
            plugin.installedAt == installedAt &&
            plugin.granted == granted
}

internal fun netFingerprintOf(plugin: InstalledPlugin): NetPluginFingerprint =
    NetPluginFingerprint(plugin.storedVersion, plugin.installedAt, plugin.granted)

/** 单个异步网络作业的运行态 (跨线程读写, 故全部 @Volatile / 原子类型) */
internal class NetJob(
    val jobId: String,
    val pluginId: String,
    val kind: String,
    val docGen: Int,
    val createdAt: Long,
    val file: File,
    val fingerprint: NetPluginFingerprint?,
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

    /** 上次写回进度 (事件 + KV) 的时间戳; 进度写回按块数与时间双重节流 */
    @Volatile
    var lastProgressAt: Long = 0L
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

    /** 流式作业: 每多少块复核一次插件存活 (每次复核 = 一次主线程往返) */
    private const val LIVENESS_EVERY_CHUNKS = 32

    /**
     * 流式进度 (事件 + KV 写回) 节点: 每 32 块, 且距上次写回 ≥ 1 秒。
     * 旧实现每 8 块写一次, 32MiB 流 = 64 次主线程 JSON 读-改-写; 现在最多 16 次且被时间闸门再压一档。
     */
    private const val PROGRESS_EVERY_CHUNKS = 32
    private const val PROGRESS_MIN_INTERVAL_MS = 1_000L

    /** 落盘残留清扫: 超过 1 小时未修改且不属于在册作业的文件/目录一律回收 */
    private const val DISK_STALE_MS = 60 * 60_000L
    private const val DISK_SWEEP_INTERVAL_MS = 5 * 60_000L

    private val lock = Any()
    private val jobs = LinkedHashMap<String, NetJob>()
    private var counter = 0L
    private val lastDiskSweepAt = AtomicLong(0L)

    // ---------------------------------------------------------------- 作业生命周期

    /**
     * 申请一个作业槽位; 返回 null 表示超限 (调用方返回错误信封)。
     *
     * [fingerprint] 由调用方从分发快照里取 (主线程已捕获, 不需要额外往返)。
     */
    fun createJob(
        vm: PaintViewModel,
        pluginId: String,
        kind: String,
        fingerprint: NetPluginFingerprint,
    ): NetJob? {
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
                fingerprint = fingerprint,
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
                        !pluginNetSessionAlive(vm, job.pluginId, job.docGen, job.fingerprint)
                    ) {
                        abortJob(job, "plugin session ended")
                    } else if (job.chunks % PROGRESS_EVERY_CHUNKS == 0) {
                        val now = System.currentTimeMillis()
                        if (now - job.lastProgressAt >= PROGRESS_MIN_INTERVAL_MS) {
                            job.lastProgressAt = now
                            // 事件环只有 256 条: 32MiB 流式会发 512 条 chunk 事件把环冲掉,
                            // 故只在进度节点发事件, 脚本以 net.done + net.result(offset) 为准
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
        val alive = pluginNetSessionAlive(vm, job.pluginId, job.docGen, job.fingerprint)
        if (outcome.cancelled || job.cancel.get() || !alive) {
            // 被取消 / 插件已停用卸载 / 已覆盖升级 / 文档已切换: 只清理, 绝不写回结果也不发事件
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

    /** 插件停用/卸载: 取消在途作业并清掉它的全部落盘产物 (可在主线程调用) */
    fun cancelPlugin(vm: PaintViewModel, pluginId: String, reason: String) {
        val mine = synchronized(lock) { jobs.values.filter { it.pluginId == pluginId }.toList() }
        for (j in mine) {
            abortJob(j, reason)
            synchronized(lock) { jobs.remove(j.jobId) }
            dropJob(vm, j)
        }
        if (vm.isAppContextReady()) {
            val dir = File(File(vm.appContext.filesDir, DIR), pluginId)
            // File.delete() 删不掉非空目录: 必须 deleteRecursively, 否则响应体永久滞留
            runIoCleanup { dir.deleteRecursively() }
        }
        if (mine.isNotEmpty()) {
            PluginDiagnostics.log("net.cancelPlugin", "plugin" to pluginId, "reason" to reason, "jobs" to mine.size)
        }
    }

    /** 文档切换/退出: 取消全部在途作业 (可在主线程调用) */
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

    /**
     * 惰性清扫: 插件已停用/卸载、文档代际已变或插件身份指纹已变 (覆盖升级/改授权) → 取消并回收
     * (注册新作业时顺带跑一次); 另异步清扫进程被杀后残留的落盘文件。
     */
    fun sweep(vm: PaintViewModel) {
        val snapshot = synchronized(lock) { jobs.values.toList() }
        if (snapshot.isNotEmpty()) {
            val docGen = vm.pluginDocGeneration
            // 读不到主线程状态时本次不清扫 (finish 里还有逐作业的严格复核兜底)
            val alive = enabledPluginMap(vm)
            if (alive != null) {
                for (j in snapshot) {
                    val plugin = alive[j.pluginId]
                    if (j.docGen != docGen ||
                        plugin == null ||
                        (j.fingerprint != null && !j.fingerprint.matches(plugin))
                    ) {
                        abortJob(j, "sweep: plugin session ended")
                        synchronized(lock) { jobs.remove(j.jobId) }
                        dropJob(vm, j)
                    }
                }
            }
        }
        sweepDisk(vm)
    }

    /** 落盘残留清扫 (永远异步, 不阻塞调用线程): 超过 1 小时未修改且不在册的文件/目录一律回收 */
    private fun sweepDisk(vm: PaintViewModel) {
        val now = System.currentTimeMillis()
        val last = lastDiskSweepAt.get()
        if (now - last < DISK_SWEEP_INTERVAL_MS) return
        if (!lastDiskSweepAt.compareAndSet(last, now)) return
        if (!vm.isAppContextReady()) return
        val root = try {
            File(vm.appContext.filesDir, DIR)
        } catch (_: Throwable) {
            return
        }
        val live = synchronized(lock) { jobs.values.mapTo(HashSet()) { it.file.absolutePath } }
        val task = Runnable {
            try {
                val children = root.listFiles() ?: emptyArray<File>()
                var removed = 0
                for (child in children) {
                    if (!child.isDirectory) {
                        if (now - child.lastModified() > DISK_STALE_MS && child.delete()) removed++
                        continue
                    }
                    val files = child.listFiles() ?: continue
                    var remaining = 0
                    for (f in files) {
                        if (f.absolutePath in live) {
                            remaining++
                            continue
                        }
                        if (now - f.lastModified() > DISK_STALE_MS) {
                            if (f.delete()) removed++ else remaining++
                        } else {
                            remaining++
                        }
                    }
                    if (remaining == 0 && child.deleteRecursively()) removed++
                }
                if (removed > 0) PluginDiagnostics.log("net.diskSweep", "removed" to removed)
            } catch (_: Throwable) {
            }
        }
        try {
            NetExecutors.cleanup.execute(task)
        } catch (_: Throwable) {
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
        val file = job.file
        runIoCleanup { file.delete() }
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

    /**
     * 读-改-写统一在主线程串行 (与 store.set 同一路径), 避免并发脚本互相覆盖。
     *
     * 走 [runOnMain]: 主线程上的取消/收尾路径直接同步执行, 不再 post 回自己自锁。
     */
    private fun writeStoreEntry(vm: PaintViewModel, job: NetJob, value: JSONObject): Boolean {
        val text = value.toString()
        val ok = runOnMain(vm) {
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
                if (serialized.toByteArray(Charsets.UTF_8).size > STORE_QUOTA_BYTES) return@runOnMain false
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

    /**
     * 清掉本插件 KV 里的 net 条目。
     *
     * 取消路径 (停用/卸载/切文档/覆盖升级) 全在主线程上跑, 必须走 [runOnMain] ——
     * 直接用 mainRead 会在主线程自锁, 12 个在途作业 ≈ 18 秒冻结。
     */
    private fun removeStoreKeys(vm: PaintViewModel, pluginId: String, keys: List<String>): Boolean {
        if (keys.isEmpty()) return true
        val ok = runOnMain(vm) {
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
}

/** 主线程上取本插件的安装记录 (读不到/超时返回 null, 调用方按失效处理) */
internal fun findInstalledPluginOnMain(vm: PaintViewModel, pluginId: String): InstalledPlugin? =
    runOnMain(vm) { vm.installedPlugins.find { it.id == pluginId } }

/**
 * 插件会话是否仍有效: 文档代际未变 + 插件仍安装且启用 (+ 可选指纹未变)。
 *
 * 主线程直接读镜像; 后台线程走 [runOnMain] (读不到主线程状态按已失效处理, fail-closed)。
 * 注意 mainRead/mainSync 内部会 post 到主线程并阻塞等待, 绝不能在主线程上直接调用 ——
 * 本函数已由 [runOnMain] 兜住主线程自锁。
 */
internal fun pluginSessionAlive(
    vm: PaintViewModel,
    pluginId: String,
    docGen: Int,
    fingerprint: NetPluginFingerprint? = null,
): Boolean {
    if (vm.pluginDocGeneration != docGen) return false
    val plugin = findInstalledPluginOnMain(vm, pluginId) ?: return false
    if (!plugin.enabled || plugin.isBroken) return false
    return fingerprint == null || fingerprint.matches(plugin)
}

/**
 * 网络作业的会话复核: 文档代际未变 + 插件仍安装启用未损坏 + NETWORK 仍授权 + 身份指纹未变。
 *
 * 后台路径没有 run token, 授权纪元在 mainRead 里恒真; 这里用指纹 + 授权集复核替代。
 */
internal fun pluginNetSessionAlive(
    vm: PaintViewModel,
    pluginId: String,
    docGen: Int,
    fingerprint: NetPluginFingerprint?,
): Boolean {
    if (vm.pluginDocGeneration != docGen) return false
    val plugin = findInstalledPluginOnMain(vm, pluginId) ?: return false
    if (!plugin.enabled || plugin.isBroken) return false
    if (PluginPermission.NETWORK !in plugin.granted) return false
    return fingerprint == null || fingerprint.matches(plugin)
}

/** 当前启用且未损坏的插件表 (批量读, 清扫用); 后台线程读不到主线程状态时返回 null */
internal fun enabledPluginMap(vm: PaintViewModel): Map<String, InstalledPlugin>? =
    runOnMain(vm) { vm.installedPlugins.filter { it.enabled && !it.isBroken }.associateBy { it.id } }

/** 当前启用且未损坏的插件 id 集合; 读不到主线程状态时返回 null */
internal fun enabledPluginIds(vm: PaintViewModel): Set<String>? = enabledPluginMap(vm)?.keys
