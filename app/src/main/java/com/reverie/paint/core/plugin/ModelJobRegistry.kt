/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * ModelJobRegistry.kt - model.infer 在途推理作业表 (有界) 与结果落盘
 *
 * 设计:
 * - 结果一律落文件 (filesDir/plugin_model_jobs/<pluginId>/<jobId>.bin, 预乘 RGBA8 行优先),
 *   绝不直接写图层: 插件要先经 model.result 读回、再决定用不用, 真正的写回走 model.apply 的
 *   滤镜三步协议 (单步撤销 + 失败回滚)
 * - 独立单线程执行器: 全局并发 1 / 每插件在途 1。**不排进 JobScheduler 的 dispatch 线程**
 *   (那条单线程禁止阻塞方法, 而一次推理会占住线程秒级)
 * - ORT Java 绑定没有 per-run 取消 ⇒ 取消 = 置标志 + 丢弃结果, 只在**瓦片边界**生效;
 *   因此推理必须分块, 每块之间复核取消标志与会话有效性
 * - 收尾/写回前复核 "文档代际未变 + 授权纪元未变 + 插件仍安装启用未损坏 + MODEL_INFER 仍授权
 *   + 身份指纹未变"; 复核不过只清理不落事件
 * - 取消/清理路径 (停用/卸载/切文档/覆盖升级) 可能在主线程上跑: 删文件走 runIoCleanup
 * - 结果目录与 plugin_net 分开: NetJobRegistry 的落盘清扫只认自己的目录
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.currentPluginAuthEpoch
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** 单个异步推理作业的运行态 (跨线程读写, 故全部 @Volatile / 原子类型) */
internal class ModelInferJob(
    val jobId: String,
    val pluginId: String,
    val modelName: String,
    val docGen: Int,
    val authEpoch: Int,
    val createdAt: Long,
    val file: File,
    val fingerprint: NetPluginFingerprint?,
    val width: Int,
    val height: Int,
) {
    /** 取消标志: 只在瓦片边界与下载分块处被复核 (ORT 没有 per-run 取消) */
    val cancel = AtomicBoolean(false)

    @Volatile
    var future: Future<*>? = null

    /** running | done | error | cancelled */
    @Volatile
    var state: String = "running"

    @Volatile
    var progress: Double = 0.0

    @Volatile
    var tilesDone: Int = 0

    @Volatile
    var tilesTotal: Int = 0

    @Volatile
    var bytes: Long = 0L

    @Volatile
    var error: String? = null

    @Volatile
    var finishedAt: Long = 0L
}

internal object ModelJobRegistry {

    const val DIR = "plugin_model_jobs"

    const val STATE_RUNNING = "running"
    const val STATE_DONE = "done"
    const val STATE_ERROR = "error"
    const val STATE_CANCELLED = "cancelled"

    private const val MAX_INFLIGHT_TOTAL = 1
    private const val MAX_INFLIGHT_PER_PLUGIN = 1
    private const val MAX_RETAINED_PER_PLUGIN = 2

    /** 落盘残留清扫: 超过 1 小时未修改且不属于在册作业的文件/目录一律回收 */
    private const val DISK_STALE_MS = 60 * 60_000L
    private const val DISK_SWEEP_INTERVAL_MS = 5 * 60_000L

    /**
     * 推理专用单线程执行器 (daemon)。
     *
     * 与 NetExecutors.dispatch 刻意分开: 后者跑定时任务重入, 禁排长时间阻塞方法。
     */
    val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reverie-plugin-model-infer").apply { isDaemon = true }
    }

    private val lock = Any()
    private val jobs = LinkedHashMap<String, ModelInferJob>()
    private var counter = 0L
    private val lastDiskSweepAt = AtomicLong(0L)

    // ---------------------------------------------------------------- 作业生命周期

    /** 申请一个作业槽位; 返回 null 表示超限 (调用方返回错误信封) */
    fun createJob(
        vm: PaintViewModel,
        pluginId: String,
        modelName: String,
        fingerprint: NetPluginFingerprint?,
        width: Int,
        height: Int,
    ): ModelInferJob? {
        if (!PluginPathGuard.isValidPluginId(pluginId)) return null
        if (width <= 0 || height <= 0) return null
        val dir = File(File(vm.appContext.filesDir, DIR), pluginId)
        val evicted = ArrayList<ModelInferJob>()
        val job = synchronized(lock) {
            var inflightPlugin = 0
            var inflightTotal = 0
            var retainedPlugin = 0
            for (j in jobs.values) {
                if (j.state == STATE_RUNNING) {
                    inflightTotal++
                    if (j.pluginId == pluginId) inflightPlugin++
                }
                if (j.pluginId == pluginId) retainedPlugin++
            }
            if (inflightPlugin >= MAX_INFLIGHT_PER_PLUGIN || inflightTotal >= MAX_INFLIGHT_TOTAL) {
                PluginDiagnostics.log("model.jobRejected", "plugin" to pluginId, "reason" to "inflight")
                return@synchronized null
            }
            // 保留数超限: 先淘汰本插件已完成的旧作业 (删文件)
            while (retainedPlugin >= MAX_RETAINED_PER_PLUGIN) {
                val old = jobs.values.firstOrNull { it.pluginId == pluginId && it.state != STATE_RUNNING }
                    ?: break
                jobs.remove(old.jobId)
                evicted.add(old)
                retainedPlugin--
            }
            if (retainedPlugin >= MAX_RETAINED_PER_PLUGIN) {
                PluginDiagnostics.log("model.jobRejected", "plugin" to pluginId, "reason" to "retained")
                return@synchronized null
            }
            val jobId = "m" + java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + (++counter)
            val created = ModelInferJob(
                jobId = jobId,
                pluginId = pluginId,
                modelName = modelName,
                docGen = vm.pluginDocGeneration,
                authEpoch = currentPluginAuthEpoch(),
                createdAt = System.currentTimeMillis(),
                file = File(dir, "$jobId.bin"),
                fingerprint = fingerprint,
                width = width,
                height = height,
            )
            jobs[jobId] = created
            created
        } ?: return null
        for (old in evicted) dropJob(old)
        return job
    }

    /** 在推理执行器上启动作业体; 启动失败直接标记 error */
    fun submit(job: ModelInferJob, body: Runnable) {
        job.future = try {
            executor.submit(body)
        } catch (t: Throwable) {
            finish(job, "cannot start inference: ${t.javaClass.simpleName}", cancelled = false)
            null
        }
    }

    /**
     * 作业收尾: 置终态 + 记录错误 + 发事件。
     *
     * 调用方 (工作线程) 已经复核过会话有效性; 被取消的作业只清理不发事件。
     * 失败作业**保留在表里** (不删条目), 否则插件再也读不到失败原因; 保留数由 createJob 的
     * MAX_RETAINED_PER_PLUGIN 淘汰兜底。失败作业的结果文件立即删除。
     */
    fun finish(job: ModelInferJob, error: String?, cancelled: Boolean) {
        val wasCancelled = cancelled || job.cancel.get()
        job.error = error
        job.finishedAt = System.currentTimeMillis()
        if (wasCancelled) {
            job.state = STATE_CANCELLED
            synchronized(lock) { jobs.remove(job.jobId) }
            dropJob(job)
            PluginDiagnostics.log("model.cancelled", "plugin" to job.pluginId, "job" to job.jobId)
            return
        }
        if (error != null) {
            job.state = STATE_ERROR
            dropJob(job)
            PluginEvents.post("model.error", job.jobId)
            PluginDiagnostics.log(
                "model.failed",
                "plugin" to job.pluginId,
                "job" to job.jobId,
                "reason" to error,
            )
            return
        }
        job.state = STATE_DONE
        job.progress = 1.0
        PluginEvents.post("model.done", job.jobId)
        PluginDiagnostics.log(
            "model.done",
            "plugin" to job.pluginId,
            "job" to job.jobId,
            "model" to job.modelName,
            "w" to job.width,
            "h" to job.height,
            "bytes" to job.bytes,
        )
    }

    // ---------------------------------------------------------------- 查询 / 取消

    /** 只能取本插件自己的作业 (跨插件读取一律按未知作业拒绝) */
    fun find(jobId: String, pluginId: String): ModelInferJob? {
        if (jobId.isEmpty()) return null
        val job = synchronized(lock) { jobs[jobId] } ?: return null
        return if (job.pluginId == pluginId) job else null
    }

    fun cancelJob(vm: PaintViewModel, pluginId: String, jobId: String): Boolean {
        val job = find(jobId, pluginId) ?: return false
        abortJob(job, "cancelled by plugin")
        synchronized(lock) { jobs.remove(jobId) }
        dropJob(job)
        return true
    }

    /** 插件停用/卸载: 取消在途作业并清掉它的全部落盘产物 (可在主线程调用) */
    fun cancelPlugin(vm: PaintViewModel, pluginId: String, reason: String) {
        val mine = synchronized(lock) { jobs.values.filter { it.pluginId == pluginId }.toList() }
        for (j in mine) {
            abortJob(j, reason)
            synchronized(lock) { jobs.remove(j.jobId) }
            dropJob(j)
        }
        if (vm.isAppContextReady()) {
            val dir = File(File(vm.appContext.filesDir, DIR), pluginId)
            runIoCleanup { dir.deleteRecursively() }
        }
        if (mine.isNotEmpty()) {
            PluginDiagnostics.log("model.cancelPlugin", "plugin" to pluginId, "reason" to reason, "jobs" to mine.size)
        }
    }

    /** 文档切换/退出: 取消全部在途作业 (可在主线程调用) */
    fun cancelAll(vm: PaintViewModel, reason: String) {
        val all = synchronized(lock) { jobs.values.toList() }
        for (j in all) {
            abortJob(j, reason)
            synchronized(lock) { jobs.remove(j.jobId) }
            dropJob(j)
        }
        if (all.isNotEmpty()) {
            PluginDiagnostics.log("model.cancelAll", "reason" to reason, "jobs" to all.size)
        }
    }

    /**
     * 惰性清扫: 文档代际/授权纪元已变、插件已停用卸载或身份指纹已变 → 取消并回收
     * (注册新作业时顺带跑一次); 另异步清扫进程被杀后残留的落盘文件。
     */
    fun sweep(vm: PaintViewModel) {
        val snapshot = synchronized(lock) { jobs.values.toList() }
        if (snapshot.isNotEmpty()) {
            val docGen = vm.pluginDocGeneration
            val epoch = currentPluginAuthEpoch()
            val alive = enabledPluginMap(vm)
            if (alive != null) {
                for (j in snapshot) {
                    val plugin = alive[j.pluginId]
                    if (j.docGen != docGen ||
                        j.authEpoch != epoch ||
                        plugin == null ||
                        (j.fingerprint != null && !j.fingerprint.matches(plugin))
                    ) {
                        abortJob(j, "sweep: plugin session ended")
                        synchronized(lock) { jobs.remove(j.jobId) }
                        dropJob(j)
                    }
                }
            }
        }
        sweepDisk(vm)
    }

    /** 落盘残留清扫 (永远异步): 超过 1 小时未修改且不在册的文件/目录一律回收 */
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
                if (removed > 0) PluginDiagnostics.log("model.diskSweep", "removed" to removed)
            } catch (_: Throwable) {
            }
        }
        try {
            NetExecutors.cleanup.execute(task)
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------- 结果读取

    /** 从作业文件读一段 (offset 越界返回空数组; 文件不可用返回 null) */
    fun readResult(job: ModelInferJob, offset: Long, maxBytes: Int): ByteArray? {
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

    // ---------------------------------------------------------------- 内部

    private fun abortJob(job: ModelInferJob, reason: String) {
        if (!job.cancel.compareAndSet(false, true)) return
        // 不打断线程 (cancel(true)): ORT 的 JNI 调用被中断后状态不可预期, 只靠瓦片边界复核标志
        try {
            job.future?.cancel(false)
        } catch (_: Throwable) {
        }
        PluginDiagnostics.log("model.abort", "plugin" to job.pluginId, "job" to job.jobId, "reason" to reason)
    }

    private fun dropJob(job: ModelInferJob) {
        val file = job.file
        runIoCleanup { file.delete() }
    }
}

/**
 * 推理作业的会话复核: 文档代际未变 + 授权纪元未变 + 插件仍安装启用未损坏
 * + MODEL_INFER 仍授权 + 身份指纹未变。
 *
 * 后台路径没有 run token, 授权纪元在 mainRead 里恒真; 这里用纪元 + 指纹 + 授权集复核替代。
 */
internal fun pluginModelSessionAlive(
    vm: PaintViewModel,
    pluginId: String,
    docGen: Int,
    authEpoch: Int,
    fingerprint: NetPluginFingerprint?,
): Boolean {
    if (vm.pluginDocGeneration != docGen) return false
    if (currentPluginAuthEpoch() != authEpoch) return false
    val plugin = findInstalledPluginOnMain(vm, pluginId) ?: return false
    if (!plugin.enabled || plugin.isBroken) return false
    if (PluginPermission.MODEL_INFER !in plugin.granted) return false
    return fingerprint == null || fingerprint.matches(plugin)
}
