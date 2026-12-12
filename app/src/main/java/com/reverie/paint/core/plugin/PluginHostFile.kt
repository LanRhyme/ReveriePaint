/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostFile.kt - 通用文件字节通道 (file.pick / file.read / file.save / file.cancel)
 *
 * 定位: 宿主只提供"字节进 / 字节出"的**通用原语**, 不关心格式 —— 解析什么、怎么转换全在插件侧。
 * 沙盒没有文件系统 (QuickJS 不链接 libc), SAF 授权只在宿主侧可信, 所以字节必须由宿主中转:
 * 插件**拿不到 URI、拿不到路径、拿不到任何持久权限**。
 *
 * 线程: 四个方法一律拒绝主线程调用 (net.* / model.* 同口径) —— 读盘 base64、写盘、注册选择器都要离开 UI 线程。
 * 选择器只能在主线程发起: 处理器把"注册 + launch"打包成一次 runOnMain 往返, 结果回调自然回到主线程。
 *
 * 异步: file.pick / file.save 返回 ok 只表示"已挂起、正在等用户确认"。之后的真实状态一律经 file.read 读取:
 * 未就绪时返回明确的 state 且 data = null —— **绝不返回空数据**, 免得插件把"还没选完"误判成空文件。
 *
 * 落盘: 字节一律落 filesDir/plugin_files/<pluginId>/<jobId>_<index>.bin, 不在内存堆积;
 * 路径的每一段都由宿主生成 (pluginId 过 PluginPathGuard, jobId/index 由宿主计数器生成),
 * 插件的任何参数都进不了落盘路径。
 *
 * 作废: 每个作业绑定 文档代际 + 授权纪元 + 插件身份指纹; 读写边界与清扫都会复核。
 */
package com.reverie.paint.core.plugin

import android.net.Uri
import android.util.Base64
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import com.reverie.paint.MainActivity
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.currentPluginAuthEpoch
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.core.queryFileName
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// ---------------------------------------------------------------- 上限

/** 落盘根目录 (与 plugin_net / plugin_model_jobs 分开, 各自只认自己的目录) */
private const val FILE_DIR = "plugin_files"

/** 每插件在途作业上限 (pending + running + cancelling) */
private const val MAX_INFLIGHT_PER_PLUGIN = 2

/** 全局在途作业上限 */
private const val MAX_INFLIGHT_TOTAL = 6

/** 每插件保留的已终止作业上限 (超出按最旧淘汰) */
private const val MAX_RETAINED_PER_PLUGIN = 4

/** 每插件已终止作业的落盘总量上限 (超出按最旧淘汰) */
private const val RETAINED_BUDGET_BYTES = 256L * 1024 * 1024

/** 单个作业的落盘总量上限 */
private const val MAX_JOB_BYTES = 128L * 1024 * 1024

/** file.save 内联 base64 解码后上限 (32 MiB) */
private const val MAX_INLINE_BYTES = 32L * 1024 * 1024

/** 内联 base64 字符数上限: 4 字符 -> 3 字节, 先于解码拦超大输入 */
private const val MAX_INLINE_BASE64_CHARS = MAX_INLINE_BYTES / 3 * 4 + 8

/** file.read 默认 / 最大读取字节 (1 MiB: base64 会再膨胀 4/3) */
private const val READ_DEFAULT_BYTES = 64 * 1024
private const val READ_MAX_BYTES = 1 * 1024 * 1024

/** 拷贝缓冲与内联 base64 分块 (都按 4 字符一组对齐) */
private const val COPY_BUFFER_BYTES = 64 * 1024
private const val INLINE_BLOCK_CHARS = 4 * 16 * 1024

/** 每多少块复核一次插件存活 (每次复核 = 一次主线程往返) */
private const val LIVENESS_EVERY_CHUNKS = 64

/** 等用户确认的上限: 超时后作业转 timeout, 不再等回调 */
private const val PENDING_TIMEOUT_MS = 10 * 60_000L

/** 拷贝作业的墙钟上限 */
private const val RUN_TIMEOUT_MS = 30 * 60_000L

/** 落盘残留清扫: 超过 1 小时未修改且不在册的文件/目录一律回收 */
private const val DISK_STALE_MS = 60 * 60_000L
private const val DISK_SWEEP_INTERVAL_MS = 5 * 60_000L

private const val MAX_MIME_TYPES = 16
private const val MAX_MIME_CHARS = 128
private const val MAX_NAME_CHARS = 128

/** 一次 pick 最多收多少个文件 (超出直接报错, 不静默截断) */
private const val MAX_FILES_PER_PICK = 16

private const val DEFAULT_MIME = "*/*"
private const val DEFAULT_SAVE_MIME = "application/octet-stream"

private const val SAF_KEY_PREFIX = "reverie.plugin.file."

private const val MIME_EXTRA_CHARS = "!#\$&^_.+-"

// ---------------------------------------------------------------- 执行器与闸门

/** 文件字节搬运专用有界线程池 (daemon; 与网络池隔离, 免得大文件把网络请求饿死) */
internal object PluginFileExecutors {
    val io: ExecutorService = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "reverie-plugin-file").apply { isDaemon = true }
    }
}

/** 全局只允许一个 SAF 选择器在途: 免得插件连弹多个文件选择器叠在一起 */
internal object PluginFileSafGate {
    private val held = AtomicBoolean(false)

    fun tryAcquire(job: PluginFileJob): Boolean {
        if (!held.compareAndSet(false, true)) return false
        job.gateHeld.set(true)
        return true
    }

    /** 只有真正持有闸门的作业能归还 (回调与超时清扫都幂等) */
    fun release(job: PluginFileJob) {
        if (job.gateHeld.compareAndSet(true, false)) held.set(false)
    }
}

// ---------------------------------------------------------------- 作业

/** 单个文件作业的运行态 (跨线程读写, 故全部 @Volatile / 原子类型) */
internal class PluginFileJob(
    val jobId: String,
    val pluginId: String,
    val kind: String,
    val docGen: Int,
    val authEpoch: Int,
    val createdAt: Long,
    val dir: File,
    val fingerprint: NetPluginFingerprint?,
    val multiple: Boolean,
    val mimeTypes: List<String>,
    val suggestedName: String,
    val mimeType: String,
    val sourceJobId: String?,
    val sourceIndex: Int,
) {
    val cancel = AtomicBoolean(false)
    val gateHeld = AtomicBoolean(false)

    /** 取消/超时请求发出时已经定好的终态 (worker 收尾时用它, 区分 cancelled 与 timeout) */
    @Volatile
    var abortState: String = PluginFileJobs.STATE_CANCELLED

    @Volatile
    var launcher: ActivityResultLauncher<*>? = null

    /** pending | running | cancelling | ready | done | cancelled | timeout | error */
    @Volatile
    var state: String = PluginFileJobs.STATE_PENDING

    @Volatile
    var startedAt: Long = 0L

    @Volatile
    var finishedAt: Long = 0L

    @Volatile
    var cancelRequestedAt: Long = 0L

    @Volatile
    var names: List<String> = emptyList()

    @Volatile
    var sizes: List<Long> = emptyList()

    /** 落盘总字节 (pick: 全部文件之和; save: 待写字节) */
    @Volatile
    var totalBytes: Long = 0L

    @Volatile
    var error: String? = null
}

/** 一次拷贝的结果: aborted = 被取消/超时/会话失效 (由 abortState 决定终态) */
private class CopyOutcome(val bytes: Long, val aborted: Boolean, val error: String?)

internal object PluginFileJobs {

    const val KIND_PICK = "pick"
    const val KIND_SAVE = "save"

    const val STATE_PENDING = "pending"
    const val STATE_RUNNING = "running"
    const val STATE_CANCELLING = "cancelling"
    const val STATE_READY = "ready"
    const val STATE_DONE = "done"
    const val STATE_CANCELLED = "cancelled"
    const val STATE_TIMEOUT = "timeout"
    const val STATE_ERROR = "error"

    private val lock = Any()
    private val jobs = LinkedHashMap<String, PluginFileJob>()
    private var counter = 0L
    private val lastDiskSweepAt = AtomicLong(0L)

    /** running 与 cancelling 都占在途名额 (cancelling 的 worker 仍在写, 不能当它不存在) */
    fun isInflight(job: PluginFileJob): Boolean =
        job.state == STATE_PENDING || job.state == STATE_RUNNING || job.state == STATE_CANCELLING

    // ------------------------------------------------------------ 生命周期

    /**
     * 申请一个作业槽位; 返回 null 表示超限或插件 id 非法 (调用方返回错误信封)。
     *
     * 落盘目录在这里生成并校验, 插件参数进不来。
     */
    fun createJob(
        vm: PaintViewModel,
        pluginId: String,
        kind: String,
        fingerprint: NetPluginFingerprint?,
        multiple: Boolean = false,
        mimeTypes: List<String> = emptyList(),
        suggestedName: String = "",
        mimeType: String = "",
        sourceJobId: String? = null,
        sourceIndex: Int = 0,
    ): PluginFileJob? {
        if (!PluginPathGuard.isValidPluginId(pluginId)) return null
        if (!vm.isAppContextReady()) return null
        val dir = try {
            File(File(vm.appContext.filesDir, FILE_DIR), pluginId)
        } catch (_: Throwable) {
            return null
        }
        val evicted = ArrayList<PluginFileJob>()
        val job = synchronized(lock) {
            var inflightPlugin = 0
            var inflightTotal = 0
            var retainedPlugin = 0
            var retainedBytes = 0L
            for (j in jobs.values) {
                if (isInflight(j)) {
                    inflightTotal++
                    if (j.pluginId == pluginId) inflightPlugin++
                }
                if (j.pluginId == pluginId) {
                    retainedPlugin++
                    if (!isInflight(j)) retainedBytes += j.totalBytes
                }
            }
            if (inflightPlugin >= MAX_INFLIGHT_PER_PLUGIN || inflightTotal >= MAX_INFLIGHT_TOTAL) {
                PluginDiagnostics.log("file.jobRejected", "plugin" to pluginId, "reason" to "inflight")
                return@synchronized null
            }
            // 保留数/落盘字节超限: 只淘汰本插件**已终止**的旧作业 (在途产物绝不能删)
            while (retainedPlugin >= MAX_RETAINED_PER_PLUGIN || retainedBytes > RETAINED_BUDGET_BYTES) {
                val old = jobs.values.firstOrNull { it.pluginId == pluginId && !isInflight(it) } ?: break
                jobs.remove(old.jobId)
                evicted.add(old)
                retainedPlugin--
                retainedBytes -= old.totalBytes
            }
            if (retainedPlugin >= MAX_RETAINED_PER_PLUGIN) {
                PluginDiagnostics.log("file.jobRejected", "plugin" to pluginId, "reason" to "retained")
                return@synchronized null
            }
            val jobId = "f" + java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + (++counter)
            val created = PluginFileJob(
                jobId = jobId,
                pluginId = pluginId,
                kind = kind,
                docGen = vm.pluginDocGeneration,
                authEpoch = currentPluginAuthEpoch(),
                createdAt = System.currentTimeMillis(),
                dir = dir,
                fingerprint = fingerprint,
                multiple = multiple,
                mimeTypes = mimeTypes,
                suggestedName = suggestedName,
                mimeType = mimeType,
                sourceJobId = sourceJobId,
                sourceIndex = sourceIndex,
            )
            jobs[jobId] = created
            created
        } ?: return null
        for (old in evicted) dropStaging(old)
        return job
    }

    /** 只能取本插件自己的作业 (跨插件读取一律按未知作业拒绝) */
    fun find(jobId: String, pluginId: String): PluginFileJob? {
        if (jobId.isEmpty()) return null
        val job = synchronized(lock) { jobs[jobId] } ?: return null
        return if (job.pluginId == pluginId) job else null
    }

    /** 落盘文件: 名字只由宿主生成的 jobId + index 决定, 再过一道前缀校验 */
    fun stagingFile(job: PluginFileJob, index: Int): File? {
        if (index < 0) return null
        val file = File(job.dir, "${job.jobId}_$index.bin")
        return try {
            if (PluginPathGuard.isWithinBase(job.dir.absolutePath, file.absolutePath)) file else null
        } catch (_: Throwable) {
            null
        }
    }

    /** 删掉本作业的全部落盘产物 (永远走 runIoCleanup, 主线程不做 IO) */
    fun dropStaging(job: PluginFileJob) {
        val dir = job.dir
        val prefix = job.jobId + "_"
        runIoCleanup {
            try {
                val files = dir.listFiles() ?: return@runIoCleanup
                for (f in files) {
                    if (f.name.startsWith(prefix)) f.delete()
                }
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * 置终态 + 删/留落盘产物 + 会话仍有效时发事件。
     *
     * keepStaging = true 只用于 pick 的 ready 态 (插件还要分段读它); 其余终态一律回收。
     */
    fun settle(vm: PaintViewModel, job: PluginFileJob, state: String, error: String?, keepStaging: Boolean) {
        job.error = error
        job.finishedAt = System.currentTimeMillis()
        job.state = state
        if (!keepStaging) dropStaging(job)
        if (!pluginFileSessionAlive(vm, job.pluginId, job.docGen, job.authEpoch, job.fingerprint)) return
        val ok = state == STATE_READY || state == STATE_DONE
        PluginEvents.post(if (ok) "file.done" else "file.failed", job.jobId)
        PluginDiagnostics.log(
            "file.settle",
            "plugin" to job.pluginId,
            "job" to job.jobId,
            "kind" to job.kind,
            "state" to state,
            "bytes" to job.totalBytes,
            "err" to error,
        )
    }

    /**
     * 请求取消/作废: 返回 true 表示这次调用真的改变了作业。
     *
     * - pending (选择器还开着): 立刻转终态并回收落盘产物; 选择器回调迟到时按"已终态"丢弃
     * - running: 只置标志 + 转 cancelling, 由 worker 在下一个读写边界收尾 (不打断正在写的流)
     * - ready / done: 插件主动放弃已就绪的产物, 转 cancelled 并回收
     * - 已是 cancelled / timeout / error: 无事可做, 返回 false
     */
    fun abort(vm: PaintViewModel, job: PluginFileJob, terminal: String, reason: String): Boolean {
        val current = job.state
        if (current == STATE_CANCELLED || current == STATE_TIMEOUT || current == STATE_ERROR) return false
        job.cancel.set(true)
        job.abortState = terminal
        job.cancelRequestedAt = System.currentTimeMillis()
        when (current) {
            STATE_RUNNING, STATE_CANCELLING -> {
                job.state = STATE_CANCELLING
                job.error = reason
                PluginDiagnostics.log("file.abort", "plugin" to job.pluginId, "job" to job.jobId, "reason" to reason)
            }
            else -> {
                settle(vm, job, terminal, reason, keepStaging = false)
                PluginDiagnostics.log("file.abort", "plugin" to job.pluginId, "job" to job.jobId, "reason" to reason)
            }
        }
        return true
    }

    fun cancelJob(vm: PaintViewModel, pluginId: String, jobId: String): Boolean {
        val job = find(jobId, pluginId) ?: return false
        return abort(vm, job, STATE_CANCELLED, "cancelled by plugin")
    }

    /** 插件停用/卸载: 取消在途作业并清掉它的全部落盘产物 (可在主线程调用) */
    fun cancelPlugin(vm: PaintViewModel, pluginId: String, reason: String) {
        val mine = synchronized(lock) { jobs.values.filter { it.pluginId == pluginId }.toList() }
        for (j in mine) abort(vm, j, STATE_CANCELLED, reason)
        // 还有 worker 在写 (cancelling) 时不能整目录删: 等它自己收尾 (settle 会删自己的产物)
        val stillWriting = synchronized(lock) { jobs.values.any { it.pluginId == pluginId && isInflight(it) } }
        val dir = try {
            if (!stillWriting && vm.isAppContextReady()) {
                File(File(vm.appContext.filesDir, FILE_DIR), pluginId)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        if (dir != null) runIoCleanup { dir.deleteRecursively() }
        if (mine.isNotEmpty()) {
            PluginDiagnostics.log("file.cancelPlugin", "plugin" to pluginId, "reason" to reason, "jobs" to mine.size)
        }
    }

    /** 文档切换/退出: 取消全部作业 (可在主线程调用) */
    fun cancelAll(vm: PaintViewModel, reason: String) {
        val all = synchronized(lock) { jobs.values.toList() }
        for (j in all) abort(vm, j, STATE_CANCELLED, reason)
        if (all.isNotEmpty()) PluginDiagnostics.log("file.cancelAll", "reason" to reason, "jobs" to all.size)
    }

    /**
     * 惰性清扫 (每个 file.* 入口都跑一次):
     * - 超时: pending 超过 PENDING_TIMEOUT_MS / running 超过 RUN_TIMEOUT_MS
     * - 作废: 文档代际 / 授权纪元 / 插件启停 / 身份指纹任一变化
     * - 残留: 进程被杀后滞留的落盘文件
     */
    fun sweep(vm: PaintViewModel) {
        val snapshot = synchronized(lock) { jobs.values.toList() }
        val now = System.currentTimeMillis()
        for (j in snapshot) {
            if (j.state == STATE_PENDING && now - j.createdAt > PENDING_TIMEOUT_MS) {
                abort(vm, j, STATE_TIMEOUT, "no user confirmation within ${PENDING_TIMEOUT_MS}ms")
                continue
            }
            if (j.state == STATE_RUNNING && j.startedAt > 0L && now - j.startedAt > RUN_TIMEOUT_MS) {
                abort(vm, j, STATE_TIMEOUT, "transfer exceeded ${RUN_TIMEOUT_MS}ms")
                continue
            }
        }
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
                        abort(vm, j, STATE_CANCELLED, "sweep: plugin session ended")
                    }
                }
            }
        }
        // 选择器回调迟迟不来 (Activity 重建 / 进程被杀) 时归还全局闸门, 免得后续请求永久被拒
        for (j in snapshot) {
            if (j.gateHeld.get() && now - j.createdAt > PENDING_TIMEOUT_MS) PluginFileSafGate.release(j)
        }
        sweepDiskIfDue(vm)
    }

    /** 落盘残留清扫 (永远异步): 超过 1 小时未修改且不在册的文件/目录一律回收 */
    private fun sweepDiskIfDue(vm: PaintViewModel) {
        val now = System.currentTimeMillis()
        val last = lastDiskSweepAt.get()
        if (now - last < DISK_SWEEP_INTERVAL_MS) return
        if (!lastDiskSweepAt.compareAndSet(last, now)) return
        if (!vm.isAppContextReady()) return
        val root = try {
            File(vm.appContext.filesDir, FILE_DIR)
        } catch (_: Throwable) {
            return
        }
        val live = synchronized(lock) { jobs.values.mapTo(HashSet()) { it.jobId + "_" } }
        val task = Runnable {
            try {
                val children = root.listFiles() ?: emptyArray<File>()
                var removed = 0
                for (child in children) {
                    if (!child.isDirectory) {
                        if (now - child.lastModified() > DISK_STALE_MS && child.delete()) removed++
                        continue
                    }
                    val files = child.listFiles() ?: emptyArray<File>()
                    var remaining = 0
                    for (f in files) {
                        if (live.any { f.name.startsWith(it) }) {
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
                if (removed > 0) PluginDiagnostics.log("file.diskSweep", "removed" to removed)
            } catch (_: Throwable) {
            }
        }
        try {
            NetExecutors.cleanup.execute(task)
        } catch (_: Throwable) {
        }
    }
}

/**
 * 文件作业的会话复核: 文档代际未变 + 授权纪元未变 + 插件仍安装启用未损坏
 * + FILE_IO 仍授权 + 身份指纹未变。
 *
 * 后台路径没有 run token, 授权纪元在 mainRead 里恒真; 这里用纪元 + 指纹 + 授权集复核替代。
 */
internal fun pluginFileSessionAlive(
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
    if (PluginPermission.FILE_IO !in plugin.granted) return false
    return fingerprint == null || fingerprint.matches(plugin)
}

// ---------------------------------------------------------------- SAF 选择器

/** 显式实现回调接口 (不依赖 SAM 转换), 回调里的异常一律吞掉 —— 它跑在主线程 Looper 上 */
private class BlockResultCallback<O>(private val block: (O) -> Unit) : ActivityResultCallback<O> {
    override fun onActivityResult(result: O) {
        try {
            block(result)
        } catch (t: Throwable) {
            PluginDiagnostics.log("file.safCallbackFail", "msg" to t.javaClass.simpleName)
        }
    }
}

/** 归还闸门 + 延后注销 launcher (doDispatch 在回调返回后才收尾, 立刻 unregister 会留下悬空 rc 绑定) */
private fun releaseSaf(vm: PaintViewModel, job: PluginFileJob) {
    PluginFileSafGate.release(job)
    val launcher = job.launcher
    job.launcher = null
    if (launcher == null) return
    try {
        vm.mainHandler.post {
            try {
                launcher.unregister()
            } catch (_: Throwable) {
            }
        }
    } catch (_: Throwable) {
    }
}

/**
 * 在主线程注册并拉起一个 SAF 契约。
 *
 * 结果类型 O 交给 Kotlin 从契约推断: OpenDocument / CreateDocument 的结果可空、OpenMultipleDocuments
 * 的结果不可空, 这里不写死注解, 免得与契约声明的型变对不上。
 */
private fun <I, O> registerAndLaunch(
    vm: PaintViewModel,
    job: PluginFileJob,
    contract: ActivityResultContract<I, O>,
    input: I,
    onResult: (O) -> Unit,
): String? {
    var failure: String? = null
    val ran = runOnMain(vm) {
        try {
            val activity = MainActivity.activityInstance
            if (activity == null) {
                failure = "no foreground activity"
            } else {
                val launcher = activity.activityResultRegistry.register(
                    SAF_KEY_PREFIX + job.jobId,
                    contract,
                    BlockResultCallback(onResult),
                )
                job.launcher = launcher
                launcher.launch(input)
            }
        } catch (t: Throwable) {
            failure = "cannot open the file picker: ${t.javaClass.simpleName}"
        }
    }
    if (failure == null && ran == null) failure = "main thread timeout"
    return failure
}

/** 拉起 OpenDocument / OpenMultipleDocuments; 返回 null 表示已成功挂起 */
private fun launchPickOnMain(vm: PaintViewModel, job: PluginFileJob): String? {
    val mimes = job.mimeTypes.toTypedArray()
    return if (job.multiple) {
        registerAndLaunch(vm, job, ActivityResultContracts.OpenMultipleDocuments(), mimes) { uris ->
            onPickResult(vm, job, uris)
        }
    } else {
        registerAndLaunch(vm, job, ActivityResultContracts.OpenDocument(), mimes) { uri ->
            onPickResult(vm, job, listOfNotNull(uri))
        }
    }
}

/** 拉起 CreateDocument(mime); 返回 null 表示已成功挂起 */
private fun launchSaveOnMain(vm: PaintViewModel, job: PluginFileJob): String? {
    return registerAndLaunch(vm, job, ActivityResultContracts.CreateDocument(job.mimeType), job.suggestedName) { uri ->
        onSaveResult(vm, job, uri)
    }
}

/** 选择器回调 (主线程): 空结果 = 用户取消, 绝不当成空文件 */
private fun onPickResult(vm: PaintViewModel, job: PluginFileJob, uris: List<Uri>) {
    releaseSaf(vm, job)
    if (uris.isEmpty()) {
        PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_CANCELLED, "user cancelled")
        return
    }
    if (job.cancel.get() || job.state != PluginFileJobs.STATE_PENDING) {
        // 作业已被取消/超时: 迟到的结果一律丢弃 (SAF 授权只在宿主侧, 插件拿不到也不需要)
        PluginFileJobs.dropStaging(job)
        return
    }
    if (uris.size > MAX_FILES_PER_PICK) {
        PluginFileJobs.settle(
            vm,
            job,
            PluginFileJobs.STATE_ERROR,
            "too many files selected (max $MAX_FILES_PER_PICK)",
            keepStaging = false,
        )
        return
    }
    job.state = PluginFileJobs.STATE_RUNNING
    job.startedAt = System.currentTimeMillis()
    submitIo {
        runPickCopy(vm, job, uris)
    }
}

/** 保存位置回调 (主线程): null = 用户取消 */
private fun onSaveResult(vm: PaintViewModel, job: PluginFileJob, uri: Uri?) {
    releaseSaf(vm, job)
    if (uri == null) {
        PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_CANCELLED, "user cancelled")
        return
    }
    if (job.cancel.get() || job.state != PluginFileJobs.STATE_PENDING) {
        PluginFileJobs.dropStaging(job)
        return
    }
    job.state = PluginFileJobs.STATE_RUNNING
    job.startedAt = System.currentTimeMillis()
    submitIo {
        runSaveWrite(vm, job, uri)
    }
}

private fun submitIo(body: Runnable) {
    try {
        PluginFileExecutors.io.execute(body)
    } catch (t: Throwable) {
        PluginDiagnostics.log("file.execFail", "msg" to t.javaClass.simpleName)
    }
}

// ---------------------------------------------------------------- 搬运 worker

/** 把用户选中的每个 Uri 流式落盘 (不整份进内存); 取消/超时/会话失效在读写边界生效 */
private fun runPickCopy(vm: PaintViewModel, job: PluginFileJob, uris: List<Uri>) {
    val names = ArrayList<String>(uris.size)
    val sizes = ArrayList<Long>(uris.size)
    var total = 0L
    var failure: String? = null
    var aborted = false
    try {
        if (!job.dir.isDirectory && !job.dir.mkdirs()) {
            failure = "cannot create the staging directory"
        } else {
            for (index in uris.indices) {
                if (job.cancel.get()) {
                    aborted = true
                    break
                }
                val target = PluginFileJobs.stagingFile(job, index)
                if (target == null) {
                    failure = "staging path rejected"
                    break
                }
                val name = queryFileName(vm.appContext, uris[index]) ?: "file_$index"
                val outcome = copyUriToFile(vm, job, uris[index], target, total)
                if (outcome.aborted) {
                    aborted = true
                    failure = outcome.error
                    break
                }
                if (outcome.error != null) {
                    failure = outcome.error
                    break
                }
                names.add(name)
                sizes.add(outcome.bytes)
                total += outcome.bytes
            }
        }
    } catch (t: Throwable) {
        failure = "file read failed: ${t.javaClass.simpleName}"
    }
    job.names = names.toList()
    job.sizes = sizes.toList()
    job.totalBytes = total
    if (aborted) {
        PluginFileJobs.settle(vm, job, job.abortState, failure ?: "cancelled", keepStaging = false)
        return
    }
    if (failure != null) {
        PluginFileJobs.settle(vm, job, PluginFileJobs.STATE_ERROR, failure, keepStaging = false)
        return
    }
    PluginFileJobs.settle(vm, job, PluginFileJobs.STATE_READY, null, keepStaging = true)
}

/** 把本作业的落盘源 (内联数据暂存 / 另一个 pick 作业的产物) 流式写进用户选定的目标 Uri */
private fun runSaveWrite(vm: PaintViewModel, job: PluginFileJob, target: Uri) {
    val source = resolveSaveSource(job)
    if (source == null) {
        PluginFileJobs.settle(vm, job, PluginFileJobs.STATE_ERROR, "save source is no longer available", false)
        return
    }
    val outcome = copyFileToUri(vm, job, source, target)
    if (outcome.aborted) {
        PluginFileJobs.settle(vm, job, job.abortState, outcome.error ?: "cancelled", keepStaging = false)
        return
    }
    if (outcome.error != null) {
        PluginFileJobs.settle(vm, job, PluginFileJobs.STATE_ERROR, outcome.error, keepStaging = false)
        return
    }
    job.totalBytes = outcome.bytes
    PluginFileJobs.settle(vm, job, PluginFileJobs.STATE_DONE, null, keepStaging = false)
}

/** save 的字节来源: 内联数据 = 本作业自己的暂存文件; jobId = 另一个 pick 作业的产物 (绝不删别人的) */
private fun resolveSaveSource(job: PluginFileJob): File? {
    val sourceJobId = job.sourceJobId
    if (sourceJobId == null) return PluginFileJobs.stagingFile(job, 0)
    val source = PluginFileJobs.find(sourceJobId, job.pluginId) ?: return null
    if (source.state != PluginFileJobs.STATE_READY) return null
    if (job.sourceIndex !in source.sizes.indices) return null
    return PluginFileJobs.stagingFile(source, job.sourceIndex)
}

private fun copyUriToFile(
    vm: PaintViewModel,
    job: PluginFileJob,
    uri: Uri,
    target: File,
    alreadyTotal: Long,
): CopyOutcome {
    val resolver = vm.appContext.contentResolver
    val input = try {
        resolver.openInputStream(uri)
    } catch (t: Throwable) {
        return CopyOutcome(0L, false, "cannot open the selected file: ${t.javaClass.simpleName}")
    } ?: return CopyOutcome(0L, false, "cannot open the selected file")
    return input.use inputUse@ { ins ->
        target.outputStream().use outputUse@ { out ->
            val buf = ByteArray(COPY_BUFFER_BYTES)
            var written = 0L
            var chunks = 0
            while (true) {
                if (job.cancel.get()) return@outputUse CopyOutcome(written, true, null)
                if (job.startedAt > 0L && System.currentTimeMillis() - job.startedAt > RUN_TIMEOUT_MS) {
                    job.abortState = PluginFileJobs.STATE_TIMEOUT
                    return@outputUse CopyOutcome(written, true, "transfer exceeded ${RUN_TIMEOUT_MS}ms")
                }
                val read = try {
                    ins.read(buf)
                } catch (t: Throwable) {
                    return@outputUse CopyOutcome(written, false, "read failed: ${t.javaClass.simpleName}")
                }
                if (read < 0) break
                if (alreadyTotal + written + read > MAX_JOB_BYTES) {
                    val tooBig = "selected file is too large (max $MAX_JOB_BYTES bytes)"
                    return@outputUse CopyOutcome(written, false, tooBig)
                }
                out.write(buf, 0, read)
                written += read
                chunks++
                if (chunks % LIVENESS_EVERY_CHUNKS == 0 &&
                    !pluginFileSessionAlive(vm, job.pluginId, job.docGen, job.authEpoch, job.fingerprint)
                ) {
                    job.abortState = PluginFileJobs.STATE_CANCELLED
                    return@outputUse CopyOutcome(written, true, "plugin session ended")
                }
            }
            out.flush()
            CopyOutcome(written, false, null)
        }
    }
}

private fun copyFileToUri(vm: PaintViewModel, job: PluginFileJob, source: File, target: Uri): CopyOutcome {
    if (!source.isFile) return CopyOutcome(0L, false, "save source is no longer available")
    val resolver = vm.appContext.contentResolver
    val output = try {
        resolver.openOutputStream(target)
    } catch (t: Throwable) {
        return CopyOutcome(0L, false, "cannot open the selected target: ${t.javaClass.simpleName}")
    } ?: return CopyOutcome(0L, false, "cannot open the selected target")
    return output.use outputUse@ { out ->
        source.inputStream().use inputUse@ { ins ->
            val buf = ByteArray(COPY_BUFFER_BYTES)
            var written = 0L
            var chunks = 0
            while (true) {
                if (job.cancel.get()) return@inputUse CopyOutcome(written, true, null)
                if (job.startedAt > 0L && System.currentTimeMillis() - job.startedAt > RUN_TIMEOUT_MS) {
                    job.abortState = PluginFileJobs.STATE_TIMEOUT
                    return@inputUse CopyOutcome(written, true, "transfer exceeded ${RUN_TIMEOUT_MS}ms")
                }
                val read = try {
                    ins.read(buf)
                } catch (t: Throwable) {
                    return@inputUse CopyOutcome(written, false, "read failed: ${t.javaClass.simpleName}")
                }
                if (read < 0) break
                out.write(buf, 0, read)
                written += read
                chunks++
                if (chunks % LIVENESS_EVERY_CHUNKS == 0 &&
                    !pluginFileSessionAlive(vm, job.pluginId, job.docGen, job.authEpoch, job.fingerprint)
                ) {
                    job.abortState = PluginFileJobs.STATE_CANCELLED
                    return@inputUse CopyOutcome(written, true, "plugin session ended")
                }
            }
            out.flush()
            CopyOutcome(written, false, null)
        }
    }
}

/**
 * 内联 base64 -> 落盘 (按 4 字符一组分块解码, 不整份解码进内存)。
 *
 * 非法 base64 抛 IllegalArgumentException, 由调用方转错误信封。
 */
private fun writeBase64ToFile(encoded: String, target: File): Long {
    var total = 0L
    target.outputStream().use { out ->
        val block = StringBuilder(INLINE_BLOCK_CHARS)
        for (ch in encoded) {
            if (ch == '\n' || ch == '\r' || ch == ' ' || ch == '\t') continue
            block.append(ch)
            if (block.length == INLINE_BLOCK_CHARS) {
                val bytes = Base64.decode(block.toString(), Base64.DEFAULT)
                out.write(bytes)
                total += bytes.size
                block.setLength(0)
            }
        }
        if (block.isNotEmpty()) {
            val bytes = Base64.decode(block.toString(), Base64.DEFAULT)
            out.write(bytes)
            total += bytes.size
        }
        out.flush()
    }
    return total
}

/** 从落盘文件读一段 (offset 越界返回空数组; 文件不可用返回 null) */
private fun readStaged(file: File, offset: Long, maxBytes: Int): ByteArray? {
    if (!file.isFile) return null
    return try {
        RandomAccessFile(file, "r").use { raf ->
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

// ---------------------------------------------------------------- 参数校验

private fun isValidMime(value: String, allowWildcard: Boolean): Boolean {
    if (value.isEmpty() || value.length > MAX_MIME_CHARS) return false
    val parts = value.split('/')
    if (parts.size != 2) return false
    for (part in parts) {
        if (part == "*") {
            if (!allowWildcard) return false
            continue
        }
        if (part.isEmpty()) return false
        val ok = part.all {
            it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in MIME_EXTRA_CHARS
        }
        if (!ok) return false
    }
    return true
}

/** SAF 建议文件名: 只做展示用 (真正落点是用户选的 Uri), 但仍然挡掉分隔符与控制字符 */
private fun sanitizeSuggestedName(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_NAME_CHARS) return null
    if (trimmed == "." || trimmed == "..") return null
    if (trimmed.any { it == '/' || it == '\\' || it.code < 0x20 || it.code == 0x7f }) return null
    return trimmed
}

private fun parseMimeTypes(args: JSONObject): Pair<List<String>, String?> {
    val raw = args.opt("mimeTypes")
    if (raw == null || raw === JSONObject.NULL) return listOf(DEFAULT_MIME) to null
    val arr = raw as? org.json.JSONArray ?: return emptyList<String>() to "mimeTypes must be an array of strings"
    if (arr.length() == 0) return emptyList<String>() to "mimeTypes must not be empty"
    if (arr.length() > MAX_MIME_TYPES) return emptyList<String>() to "mimeTypes accepts at most $MAX_MIME_TYPES entries"
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) {
        val value = arr.opt(i) as? String ?: return emptyList<String>() to "mimeTypes[$i] must be a string"
        val mime = value.trim()
        if (!isValidMime(mime, allowWildcard = true)) {
            return emptyList<String>() to "mimeTypes[$i] is not a valid mime type: $value"
        }
        if (mime !in out) out.add(mime)
    }
    return out to null
}

// ---------------------------------------------------------------- 方法实现

/**
 * file.pick — 让用户用系统选择器选文件, 字节由宿主落盘后交给插件分段读。
 *
 * 参数: {mimeTypes?: [String], multiple?: Boolean}
 * 返回: {jobId, kind, state, names: [String], sizes: [Long]}
 *       ok 只表示"已挂起、正在等用户确认"; 真正的 names/sizes/state 经 file.read 读取
 * 权限: file_io
 */
private fun filePick(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.FILE_IO)) return ctx.denied(PluginPermission.FILE_IO)
    // 注册选择器要回主线程, 落盘与清扫要读写磁盘: 一律拒绝主线程调用
    if (isMainThread()) {
        return PluginHostBridge.error("file.pick must be called off the main thread")
    }
    val vm = ctx.vm
    if (!vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val (mimeTypes, mimeError) = parseMimeTypes(ctx.args)
    if (mimeError != null) return PluginHostBridge.error(mimeError)
    val multiple = ctx.args.optBoolean("multiple", false)
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    PluginFileJobs.sweep(vm)
    val job = PluginFileJobs.createJob(
        vm = vm,
        pluginId = ctx.pluginId,
        kind = PluginFileJobs.KIND_PICK,
        fingerprint = netFingerprintOf(plugin),
        multiple = multiple,
        mimeTypes = mimeTypes,
    ) ?: return PluginHostBridge.error("too many file jobs in flight (or invalid plugin id)")
    if (!PluginFileSafGate.tryAcquire(job)) {
        PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_CANCELLED, "another file request awaits the user")
        return PluginHostBridge.error("another file request is already awaiting user confirmation")
    }
    val failure = launchPickOnMain(vm, job)
    if (failure != null) {
        PluginFileSafGate.release(job)
        PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_ERROR, failure)
        return PluginHostBridge.error(failure)
    }
    PluginDiagnostics.log(
        "file.pick",
        "plugin" to ctx.pluginId,
        "job" to job.jobId,
        "multiple" to multiple,
        "mimes" to mimeTypes.size,
    )
    return PluginHostBridge.ok(
        JSONObject()
            .put("jobId", job.jobId)
            .put("kind", job.kind)
            .put("state", job.state)
            .put("names", JSONArray())
            .put("sizes", JSONArray()),
    )
}

/**
 * file.read — 分段读回本插件自己某个作业的字节 (大文件不进内存, 从落盘文件按 offset 读)。
 *
 * 参数: {jobId, index?: Int, offset?: Long, maxBytes?: Int(默认 64 KiB, 上限 1 MiB)}
 * 返回: {jobId, kind, state, names, sizes, index, offset, nextOffset, eof, totalBytes, data, error?}
 *       未就绪时 data = null 且 eof = false (绝不返回空数据); 用户取消返回 state = "cancelled"
 * 权限: file_io; 只能读本插件自己的作业
 */
private fun fileRead(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.FILE_IO)) return ctx.denied(PluginPermission.FILE_IO)
    // 读盘 + base64 (1MiB -> 1.4MB 字符串) 绝不能上主线程
    if (isMainThread()) {
        return PluginHostBridge.error("file.read must be called off the main thread")
    }
    val vm = ctx.vm
    if (!vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val jobId = ctx.args.optString("jobId", "").trim()
    if (jobId.isEmpty()) return PluginHostBridge.error("jobId required")
    // 越界一律报错: 静默夹取会让插件拿到一个"看起来合法"的 offset/maxBytes 而读到错位数据
    val offset = ctx.args.optLong("offset", 0L)
    if (offset < 0L) return PluginHostBridge.error("offset must be >= 0")
    val rawMax = ctx.args.optLong("maxBytes", READ_DEFAULT_BYTES.toLong())
    if (rawMax < 1L || rawMax > READ_MAX_BYTES.toLong()) {
        return PluginHostBridge.error("maxBytes must be 1..$READ_MAX_BYTES")
    }
    val index = ctx.args.optInt("index", 0)
    if (index < 0) return PluginHostBridge.error("index must be >= 0")
    PluginFileJobs.sweep(vm)
    val job = PluginFileJobs.find(jobId, ctx.pluginId) ?: return PluginHostBridge.error("unknown job")

    val out = JSONObject()
        .put("jobId", job.jobId)
        .put("kind", job.kind)
        .put("state", job.state)
        .put("names", JSONArray(job.names))
        .put("sizes", JSONArray(job.sizes))
        .put("index", index)
        .put("offset", offset)
        .put("nextOffset", offset)
        .put("eof", false)
        .put("totalBytes", job.totalBytes)
        .put("data", JSONObject.NULL)
    val jobError = job.error
    if (jobError != null) out.put("error", jobError)

    // 保存作业没有可读字节: 只报状态 (目标位置是用户选定的 Uri, 插件拿不到也不该读)
    if (job.kind == PluginFileJobs.KIND_SAVE) return PluginHostBridge.ok(out)
    if (job.state != PluginFileJobs.STATE_READY) return PluginHostBridge.ok(out)

    if (index >= job.sizes.size) {
        return PluginHostBridge.error("index out of range (job has ${job.sizes.size} file(s))")
    }
    val total = job.sizes[index]
    out.put("totalBytes", total)
    if (offset > total) return PluginHostBridge.error("offset out of range (file has $total bytes)")
    val file = PluginFileJobs.stagingFile(job, index)
        ?: return PluginHostBridge.error("staging path rejected")
    val data = readStaged(file, offset, rawMax.toInt())
        ?: return PluginHostBridge.error("staged file is no longer available")
    val next = offset + data.size
    out.put("data", Base64.encodeToString(data, Base64.NO_WRAP))
        .put("nextOffset", next)
        .put("eof", next >= total)
    return PluginHostBridge.ok(out)
}

/**
 * file.save — 让用户在 SAF 里确认保存位置, 再把字节写进去 (与 export.request 同口径: 插件拿不到路径)。
 *
 * 参数: {name, mimeType?, data: <base64> | jobId (+ index?)}
 * 返回: {jobId, kind, state, name}
 *       ok 只表示"已挂起、正在等用户确认"; 完成/取消/超时经 file.read 读取
 * 权限: file_io
 */
private fun fileSave(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.FILE_IO)) return ctx.denied(PluginPermission.FILE_IO)
    if (isMainThread()) {
        return PluginHostBridge.error("file.save must be called off the main thread")
    }
    val vm = ctx.vm
    if (!vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val name = sanitizeSuggestedName(ctx.args.optString("name", ""))
        ?: return PluginHostBridge.error("name required (no path separators, <= $MAX_NAME_CHARS chars)")
    val mimeRaw = ctx.args.optString("mimeType", "").trim()
    val mimeType = if (mimeRaw.isEmpty()) DEFAULT_SAVE_MIME else mimeRaw
    if (!isValidMime(mimeType, allowWildcard = false)) {
        return PluginHostBridge.error("mimeType must be a concrete type/subtype: $mimeRaw")
    }
    val hasData = ctx.args.has("data") && !ctx.args.isNull("data")
    val sourceJobId = ctx.args.optString("jobId", "").trim()
    if (hasData && sourceJobId.isNotEmpty()) {
        return PluginHostBridge.error("pass either data or jobId, not both")
    }
    if (!hasData && sourceJobId.isEmpty()) {
        return PluginHostBridge.error("data (base64) or jobId required")
    }
    val sourceIndex = ctx.args.optInt("index", 0)
    if (sourceIndex < 0) return PluginHostBridge.error("index must be >= 0")
    val encoded = if (hasData) {
        (ctx.args.opt("data") as? String)
            ?: return PluginHostBridge.error("data must be a base64 string")
    } else {
        null
    }
    if (encoded != null && encoded.length > MAX_INLINE_BASE64_CHARS) {
        return PluginHostBridge.error("data too large (max $MAX_INLINE_BYTES bytes decoded)")
    }
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    PluginFileJobs.sweep(vm)

    if (sourceJobId.isNotEmpty()) {
        val source = PluginFileJobs.find(sourceJobId, ctx.pluginId)
            ?: return PluginHostBridge.error("unknown job")
        if (source.kind != PluginFileJobs.KIND_PICK) {
            return PluginHostBridge.error("jobId must reference a file.pick job")
        }
        if (source.state != PluginFileJobs.STATE_READY) {
            return PluginHostBridge.error("source job is not ready (state=${source.state})")
        }
        if (sourceIndex >= source.sizes.size) {
            return PluginHostBridge.error("index out of range (source job has ${source.sizes.size} file(s))")
        }
    }

    val job = PluginFileJobs.createJob(
        vm = vm,
        pluginId = ctx.pluginId,
        kind = PluginFileJobs.KIND_SAVE,
        fingerprint = netFingerprintOf(plugin),
        suggestedName = name,
        mimeType = mimeType,
        sourceJobId = sourceJobId.ifEmpty { null },
        sourceIndex = sourceIndex,
    ) ?: return PluginHostBridge.error("too many file jobs in flight (or invalid plugin id)")

    // 内联字节先落盘再弹选择器: 之后内存里只留一个路径, 选择器挂起期间不再持有大字符串
    if (encoded != null) {
        val target = PluginFileJobs.stagingFile(job, 0)
        if (target == null) {
            PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_ERROR, "staging path rejected")
            return PluginHostBridge.error("staging path rejected")
        }
        val written = try {
            if (!job.dir.isDirectory && !job.dir.mkdirs()) {
                PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_ERROR, "cannot create the staging directory")
                return PluginHostBridge.error("cannot create the staging directory")
            }
            writeBase64ToFile(encoded, target)
        } catch (e: IllegalArgumentException) {
            PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_ERROR, "data is not valid base64")
            return PluginHostBridge.error("data is not valid base64")
        } catch (t: Throwable) {
            val msg = "cannot stage data: ${t.javaClass.simpleName}"
            PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_ERROR, msg)
            return PluginHostBridge.error(msg)
        }
        if (written > MAX_JOB_BYTES) {
            PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_ERROR, "data too large (max $MAX_JOB_BYTES bytes)")
            return PluginHostBridge.error("data too large (max $MAX_JOB_BYTES bytes)")
        }
        job.totalBytes = written
    } else {
        val source = PluginFileJobs.find(sourceJobId, ctx.pluginId)
        job.totalBytes = source?.sizes?.getOrNull(sourceIndex) ?: 0L
    }

    if (!PluginFileSafGate.tryAcquire(job)) {
        PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_CANCELLED, "another file request awaits the user")
        return PluginHostBridge.error("another file request is already awaiting user confirmation")
    }
    val failure = launchSaveOnMain(vm, job)
    if (failure != null) {
        PluginFileSafGate.release(job)
        PluginFileJobs.abort(vm, job, PluginFileJobs.STATE_ERROR, failure)
        return PluginHostBridge.error(failure)
    }
    PluginDiagnostics.log(
        "file.save",
        "plugin" to ctx.pluginId,
        "job" to job.jobId,
        "bytes" to job.totalBytes,
        "fromJob" to sourceJobId,
    )
    return PluginHostBridge.ok(
        JSONObject()
            .put("jobId", job.jobId)
            .put("kind", job.kind)
            .put("state", job.state)
            .put("name", name),
    )
}

/**
 * file.cancel — 取消本插件自己的作业并回收落盘产物。
 *
 * 参数: {jobId}; 返回 true/false (未知作业 / 已终止的作业返回 false)
 * 权限: file_io
 */
private fun fileCancel(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.FILE_IO)) return ctx.denied(PluginPermission.FILE_IO)
    // 取消要回收落盘文件, 主线程调用一律拒绝 (宿主自身的取消路径走 PluginFileJobs 的主线程安全分支)
    if (isMainThread()) {
        return PluginHostBridge.error("file.cancel must be called off the main thread")
    }
    val jobId = ctx.args.optString("jobId", "").trim()
    if (jobId.isEmpty()) return PluginHostBridge.error("jobId required")
    PluginFileJobs.sweep(ctx.vm)
    return PluginHostBridge.ok(PluginFileJobs.cancelJob(ctx.vm, ctx.pluginId, jobId))
}

internal val pluginFileMethods: Map<String, PluginHostHandler> = mapOf(
    "file.pick" to ::filePick,
    "file.read" to ::fileRead,
    "file.save" to ::fileSave,
    "file.cancel" to ::fileCancel,
)
