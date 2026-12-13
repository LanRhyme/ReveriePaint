/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostModel.kt - 插件 ONNX 模型管理 (model.*)
 *
 * v1 覆盖: 清单列举 + 运行时下载 + 校验 + 落盘 + 分块异步推理 + 结果分段读回 + 原子写回图层。
 *
 * 安全边界 (与 PluginHostFill 的图案来源同口径):
 *  - 模型**不进插件包** (包内单条目 32MiB / 整包 64MiB, 现成模型普遍 35MB+), 包内只放一份
 *    models.json 清单, 条目声明 name / url / sha256 / sizeBytes; 宿主按清单下载。
 *  - 插件**没有任何**"按路径 / URI 取模型"的入口: 只能按清单里的 name 取。
 *  - 下载必须过四道卡口: 声明大小 (流式超限即中止) / sha256 / ONNX protobuf magic + 必须含 graph /
 *    **不得引用 external data** (那类模型会让 ORT 解析器按模型内声明的相对路径读写宿主任意文件)。
 *  - 校验失败一律删除临时文件并报错, 不留半成品。
 *  - name 已由 PluginModelPack 限制为 [A-Za-z0-9._-] 且首字符字母数字, 落盘路径不可能穿越目录。
 *  - 推理一律 `createSession(byte[])`: 走路径加载会让 external-data 模型读写任意文件, 字节数组路径
 *    拿不到外部数据文件 ⇒ 天然拒绝。
 *  - 插件**不传张量**: 位图 ↔ 张量转换全在宿主; alpha 口径必须显式声明 (flatten_white / keep)。
 *  - 结果只落作业文件, 绝不直接写图层; 写回只走 model.apply 的滤镜三步协议 (单步撤销 + 失败回滚)。
 *
 * 线程: 下载与推理都跑在独立单线程执行器 (全局并发 1); model.list / model.fetch / model.infer /
 * model.result / model.apply 一律拒绝主线程调用 (同步等引擎 / 读盘 base64 / stat / 删文件都会卡 UI)。
 * 同一模型的下载在两条执行器之间串行 (ModelDownloads 闸门 + 带 jobId 的临时文件名)。
 */
package com.reverie.paint.core.plugin

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.isMemoryTight
import com.reverie.paint.core.pluginGeometryBlockReason
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.plugin.ModelHostGuard
import com.reverie.paint.model.plugin.OnnxModelProbe
import com.reverie.paint.model.plugin.PluginModelEntry
import com.reverie.paint.model.plugin.PluginModelIo
import com.reverie.paint.model.plugin.PluginModelPack
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.validatePluginPixelRegion
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private const val MODEL_DIR = "plugin_models"

/** 运行时硬上限: 校验要把整份模型读进内存, 再大必爆堆 (清单层上限是 128MiB) */
private const val MODEL_RUNTIME_MAX_BYTES = 64L * 1024 * 1024

/**
 * 单份模型 Java 拷贝的堆预算 = 堆上限 / 8 (256MB 堆 → 32MB, 384MB → 48MB, 512MB → 64MB)。
 *
 * 旧实现用 maxHeap/4, 256MB 堆上放行 64MB 模型: 校验读一份 + 推理再读一份 + ORT native 权重副本,
 * 峰值直接越过堆上限必 OOM。推理路径里同一时刻只保留**一份** Java 拷贝 (见 runInfer), 预算再压一档。
 */
private const val MODEL_HEAP_DIVISOR = 8L

private const val MODEL_CONNECT_TIMEOUT_MS = 30_000
private const val MODEL_READ_TIMEOUT_MS = 30_000
private const val MODEL_MAX_JOBS = 16
private const val MODEL_JOB_TTL_MS = 30 * 60_000L
private const val MODEL_MAX_ACTIVE_PER_PLUGIN = 2

/** 引擎往返超时 (与像素 API 同一口径) */
private const val MODEL_OP_TIMEOUT_MS = 8_000L

/** alpha 口径: 预乘源合成到白底 (与智能阴影辅助的既有合成方式一致) */
private const val MODEL_ALPHA_FLATTEN_WHITE = "flatten_white"

/** alpha 口径: 预乘 RGB 原样透传给模型 */
private const val MODEL_ALPHA_KEEP = "keep"

private const val MODEL_MIN_TILE = 32
private const val MODEL_MAX_TILE = 1024
private const val MODEL_DEFAULT_TILE = 512
private const val MODEL_DEFAULT_OVERLAP = 16
private const val MODEL_MAX_OVERLAP = 256

/** 动态形状模型 (含 -1 维) 的输入最长边硬上限 */
private const val MODEL_DYNAMIC_MAX_SIDE = 1024

/** 固定形状模型的输入单边硬上限 (再大必爆张量缓冲) */
private const val MODEL_MAX_FIXED_SIDE = 2048

/** 单次推理的瓦片数上限 */
private const val MODEL_MAX_TILES = 4096

/** 每多少块复核一次取消标志与会话有效性 (每次复核 = 一次主线程往返) */
private const val MODEL_LIVENESS_EVERY_TILES = 4

private const val MODEL_RESULT_DEFAULT_BYTES = 256 * 1024
private const val MODEL_RESULT_MAX_BYTES = 1024 * 1024

private const val MODEL_APPLY_LABEL = "plugin model.apply"

private class ModelJob(
    val id: String,
    val pluginId: String,
    val model: String,
    val startedAt: Long = System.currentTimeMillis(),
) {
    @Volatile var state: String = "pending"
    @Volatile var bytesDone: Long = 0L
    @Volatile var bytesTotal: Long = 0L
    @Volatile var error: String? = null
    @Volatile var cancelRequested: Boolean = false
    @Volatile var finishedAt: Long = 0L

    val isActive: Boolean get() = finishedAt == 0L
}

/**
 * 同一模型的下载串行闸门。
 *
 * model.fetch 与 model.infer 跑在**两条独立单线程执行器**上, 落盘目标却是同一个文件:
 * 旧实现共用 `<name>.part` 临时名, 两条路径并发写同一个临时文件, 叠加 `dest.isFile` 的 TOCTOU,
 * 结果是校验通过的是别人的半成品。现在临时文件名带 jobId, 并且同一个落盘目标同一时刻只允许
 * 一个下载者 (后来者明确报错, 插件轮询已有作业即可)。
 */
private object ModelDownloads {
    private val lock = Any()
    private val active = HashSet<String>()

    fun tryAcquire(path: String): Boolean = synchronized(lock) { active.add(path) }

    fun release(path: String) {
        synchronized(lock) { active.remove(path) }
    }
}

/** 单份模型 Java 拷贝的堆预算: 堆上限的 1/8, 再与清单层 / 运行时硬上限取小 */
private fun modelBytesCap(maxHeapBytes: Long): Long = minOf(
    PluginModelPack.MAX_MODEL_BYTES,
    MODEL_RUNTIME_MAX_BYTES,
    if (maxHeapBytes > 0L) maxHeapBytes / MODEL_HEAP_DIVISOR else MODEL_RUNTIME_MAX_BYTES,
)

/** 作业表 + 单线程执行器 (全局并发 1: 模型校验与后续推理都要整份读进内存, 并发只会抬高峰值) */
private object ModelJobs {

    private val lock = Any()
    private val jobs = LinkedHashMap<String, ModelJob>()
    private val seq = AtomicInteger(0)

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reverie-plugin-model").apply { isDaemon = true }
    }

    fun activeFor(pluginId: String): Int = synchronized(lock) {
        jobs.values.count { it.pluginId == pluginId && it.isActive }
    }

    /** 返回 null 表示作业表已被在途作业占满 —— 明确拒绝, 绝不无界扩表 */
    fun create(pluginId: String, model: String): ModelJob? = synchronized(lock) {
        sweepLocked()
        while (jobs.size >= MODEL_MAX_JOBS) {
            val oldestFinished = jobs.entries.firstOrNull { !it.value.isActive } ?: return@synchronized null
            jobs.remove(oldestFinished.key)
        }
        val id = "model-${seq.incrementAndGet()}-${System.currentTimeMillis()}"
        ModelJob(id, pluginId, model).also { jobs[id] = it }
    }

    fun find(pluginId: String, id: String): ModelJob? = synchronized(lock) {
        jobs[id]?.takeIf { it.pluginId == pluginId }
    }

    fun cancelPlugin(pluginId: String) {
        synchronized(lock) {
            for (job in jobs.values) {
                if (job.pluginId == pluginId && job.isActive) {
                    job.cancelRequested = true
                }
            }
        }
    }

    /** 返回 false 表示执行器已拒绝 (作业从未启动) */
    fun submit(job: ModelJob, work: (ModelJob) -> Unit): Boolean = try {
        executor.execute { work(job) }
        true
    } catch (_: Throwable) {
        false
    }

    /** TTL 用墙钟: uptimeMillis 在设备休眠时不推进, 作业会"长生不老" */
    private fun sweepLocked() {
        val now = System.currentTimeMillis()
        val stale = jobs.entries.filter { !it.value.isActive && now - it.value.finishedAt > MODEL_JOB_TTL_MS }
        for (e in stale) jobs.remove(e.key)
    }
}

/**
 * 模型落盘路径: filesDir/plugin_models/<pluginId>/<name>; name 已由清单层保证不可能穿越目录。
 *
 * pluginId 口径与 [ModelJobRegistry.createJob] 的 [PluginPathGuard.isValidPluginId] 统一:
 * 各入口已拒绝非法 id, 这里只做兜底 (非法 id 落到一个真实插件 id 不可能取到的目录名)。
 */
private fun modelFile(vm: PaintViewModel, pluginId: String, name: String): File {
    val dirName = if (PluginPathGuard.isValidPluginId(pluginId)) pluginId else INVALID_PLUGIN_DIR
    return File(File(File(vm.appContext.filesDir, MODEL_DIR), dirName), name)
}

/** 非法插件 id 的兜底目录名: 以 '_' 开头, isValidPluginId 不可能接受, 故不会与真实插件撞名 */
private const val INVALID_PLUGIN_DIR = "_invalid_plugin"

/** 插件 id 非法时直接回错误信封 (与 ModelJobRegistry 同一口径, 不再各自清洗) */
private fun invalidPluginId(ctx: PluginHostContext): String? =
    if (PluginPathGuard.isValidPluginId(ctx.pluginId)) null
    else PluginHostBridge.error("invalid plugin id")

private class ModelEntries(val entries: List<PluginModelEntry>, val error: String?)

/** 读插件自己的 models.json 清单; 未声明 / 不可读 / 解析失败一律是错误信封 (不回落任何内置模型) */
private fun loadModelEntries(ctx: PluginHostContext): ModelEntries {
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return ModelEntries(emptyList(), "unknown plugin")
    val text = PluginRepository.readEntryText(plugin, PluginModelPack.MANIFEST_FILE_NAME)
        ?: return ModelEntries(emptyList(), "plugin declares no model manifest (models.json)")
    val entries = PluginModelPack.parse(text)
        ?: return ModelEntries(emptyList(), "model manifest is invalid")
    return ModelEntries(entries, null)
}

private fun ioJson(list: List<PluginModelIo>): JSONArray {
    val arr = JSONArray()
    for (io in list) {
        val shape = JSONArray()
        for (d in io.shape) shape.put(d)
        arr.put(JSONObject().put("name", io.name).put("dtype", io.dtype).put("shape", shape))
    }
    return arr
}

private val HEX = "0123456789abcdef".toCharArray()

private fun toHex(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
        val v = b.toInt() and 0xFF
        sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
    }
    return sb.toString()
}

/** 下载闸门的结果: 成功拿到最终响应, 或一条明确的拒绝原因 (绝不静默降级) */
private class ModelResponse(val response: Response?, val error: String?)

/**
 * 模型下载的 HTTP 闸门。
 *
 * 插件只凭 model_infer 一个权限就能让宿主去 GET 清单里声明的 URL, 而清单本身是插件自己写的 ⇒
 * 不加约束就是一个 SSRF 原语 (内网 / 回环 / 云元数据 169.254.169.254)。响应虽然还要过 sha256,
 * 但**请求已经发出去了** (内网服务被探测 / 被触发)。因此:
 *
 *  - 只放行 https (清单层 [PluginModelPack.isValidUrl]) —— 应用 manifest 开了 usesCleartextTraffic,
 *    明文下载等于把模型暴露给链路中间人;
 *  - **关掉 OkHttp 的自动跟随**, 自己逐跳跟随: 每一跳都重新过 URL 结构校验 + 地址复核
 *    (自动跟随不会对跳转目标重新复核, `https://公网/redirect → http://127.0.0.1/` 会直接穿过去);
 *  - 地址复核做在**解析结果**上而不是字面 host 上: [GuardedDns] 在 OkHttp 真正连接前解析域名,
 *    任何落在私网/回环/链路本地/组播/元数据段的地址都抛 UnknownHostException ⇒ DNS 重绑定
 *    (第一次解析返回公网 IP 骗过检查, 连接时再解析成内网) 也过不去;
 *  - 强制直连 (Proxy.NO_PROXY): 走系统 HTTP 代理时由代理解析目标主机, 我们的地址闸门会失效。
 */
private object ModelHttp {

    /** 重定向跳数上限 */
    const val MAX_REDIRECTS = 5

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(MODEL_CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(MODEL_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .dns(GuardedDns)
            .build()
    }

    /** 连接前解析 + 复核: OkHttp 对域名走 Dns, 对 IP 字面量直接 InetAddress.getByName (清单层已拒字面量) */
    private object GuardedDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            if (addresses.isEmpty()) throw UnknownHostException("cannot resolve $hostname")
            for (address in addresses) {
                if (!ModelHostGuard.isPublicAddress(address)) {
                    throw UnknownHostException("blocked non-public address for $hostname")
                }
            }
            return addresses
        }
    }

    /** 逐跳校验并拿到最终响应; 中间跳的响应一律关掉, 失败带明确原因 */
    fun open(url: String): ModelResponse {
        var current = url
        var hops = 0
        while (true) {
            ModelHostGuard.checkUrl(current)?.let { return ModelResponse(null, it) }
            val response = try {
                client.newCall(Request.Builder().url(current).get().build()).execute()
            } catch (t: Throwable) {
                return ModelResponse(null, "download failed: ${t.message ?: t.javaClass.simpleName}")
            }
            val code = response.code
            if (code !in 300..399) return ModelResponse(response, null)
            val location = response.header("Location")
            response.close()
            if (location.isNullOrEmpty()) return ModelResponse(null, "redirect without Location header")
            if (++hops > MAX_REDIRECTS) return ModelResponse(null, "too many redirects")
            // 用 OkHttp 解析相对跳转 (java.net.URL 的双参构造在 JDK 20+ 已废弃)
            val base = current.toHttpUrlOrNull()
                ?: return ModelResponse(null, "redirect target is invalid")
            current = base.resolve(location)?.toString()
                ?: return ModelResponse(null, "redirect target is invalid")
            // 下一轮循环的 checkUrl 会对跳转目标重新做 https + 公网地址复核
        }
    }
}

/**
 * 把响应体流式写进临时文件并同时算 sha256; 返回 null 表示成功, 否则是失败原因。
 *
 * 独立成函数是因为取消/超限要在**嵌套 use** 里提前返回: `return@use` 只会跳出最内层 lambda,
 * 取消标志会被吞掉 (旧实现这里是普通非局部 return, 语义正确)。
 */
private fun streamToTemp(
    body: ResponseBody,
    entry: PluginModelEntry,
    tmp: File,
    isCancelled: () -> Boolean,
    onProgress: (Long) -> Unit,
    digest: MessageDigest,
): String? {
    var total = 0L
    body.byteStream().use { input ->
        tmp.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) return "cancelled"
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > entry.sizeBytes) return "download exceeds declared size"
                if (total > MODEL_RUNTIME_MAX_BYTES) return "model too large for on-device verification"
                digest.update(buf, 0, n)
                out.write(buf, 0, n)
                onProgress(total)
            }
        }
    }
    if (total != entry.sizeBytes) return "size mismatch: got $total, declared ${entry.sizeBytes}"
    if (toHex(digest.digest()) != entry.sha256) return "sha256 mismatch"
    return null
}

/**
 * 下载 + 四道卡口校验 + 落盘; 返回 null 表示成功, 否则是可直接回给脚本的失败原因。
 *
 * 任何失败 (含取消) 都删临时文件, 不留半成品。
 *
 * [token] 让临时文件名唯一 (`<name>.<token>.part`): fetch 与 infer 跑在两条独立单线程执行器上,
 * 旧实现共用 `<name>.part` 会让两条路径并发写同一个临时文件。
 *
 * [onVerifiedBytes] 在四道卡口全过、落盘完成之后把**刚读过的那一份**字节交给调用方 ——
 * 推理路径直接拿它建会话, 不再二次读盘, 保证同一时刻只有一份整份 Java 拷贝。
 */
private fun downloadAndVerify(
    entry: PluginModelEntry,
    dest: File,
    token: String,
    isCancelled: () -> Boolean,
    onProgress: (Long) -> Unit,
    onVerifiedBytes: ((ByteArray) -> Unit)? = null,
): String? {
    val parent = dest.parentFile ?: return "model directory unavailable"
    if (!parent.isDirectory && !parent.mkdirs()) return "cannot create model directory"
    val tmp = File(parent, dest.name + "." + token + ".part")
    try {
        val opened = ModelHttp.open(entry.url)
        val response = opened.response ?: return opened.error ?: "download failed"
        return response.use { res ->
            val code = res.code
            if (code !in 200..299) return@use "download failed with HTTP $code"
            val body = res.body ?: return@use "download response has no body"
            if (body.contentLength() > entry.sizeBytes) return@use "download exceeds declared size"
            val digest = MessageDigest.getInstance("SHA-256")
            streamToTemp(body, entry, tmp, isCancelled, onProgress, digest)?.let { return@use it }
            // 整份读一次做 protobuf 嗅探 (OnnxModelProbe 只吃 ByteArray); 这一份同时交给调用方复用
            val bytes = try {
                tmp.readBytes()
            } catch (_: Throwable) {
                return@use "cannot read downloaded model"
            }
            val reason = OnnxModelProbe.inspect(bytes)
            if (reason != null) return@use reason
            if (isCancelled()) return@use "cancelled"
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            onVerifiedBytes?.invoke(bytes)
            null
        }
    } catch (t: Throwable) {
        return t.message ?: t.javaClass.simpleName
    } finally {
        try {
            if (tmp.exists()) tmp.delete()
        } catch (_: Throwable) {
        }
    }
}

/** model.fetch 的下载作业体 (状态与进度写回 ModelJob; 结束必释放下载闸门) */
private fun runFetch(job: ModelJob, entry: PluginModelEntry, dest: File) {
    job.state = "downloading"
    job.bytesTotal = entry.sizeBytes
    val err = try {
        downloadAndVerify(
            entry = entry,
            dest = dest,
            token = job.id,
            isCancelled = { job.cancelRequested },
            onProgress = { done -> job.bytesDone = done },
        )
    } finally {
        ModelDownloads.release(dest.absolutePath)
    }
    when {
        err == null -> job.state = "done"
        job.cancelRequested -> {
            job.state = "cancelled"
            job.error = err
        }
        else -> {
            job.state = "failed"
            job.error = err
        }
    }
    job.finishedAt = System.currentTimeMillis()
}

private fun modelList(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.MODEL_INFER)) return ctx.denied(PluginPermission.MODEL_INFER)
    invalidPluginId(ctx)?.let { return it }
    // 读清单 + 每条目一次 isFile() stat, 与其余 5 个方法同口径: 一律不上主线程
    if (isMainThread()) {
        return PluginHostBridge.error("model.list must be called off the main thread")
    }
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    ModelJobRegistry.sweepDiskIfDue(ctx.vm)
    val loaded = loadModelEntries(ctx)
    loaded.error?.let { return PluginHostBridge.error(it) }
    val arr = JSONArray()
    for (e in loaded.entries) {
        arr.put(
            JSONObject()
                .put("name", e.name)
                .put("url", e.url)
                .put("sha256", e.sha256)
                .put("sizeBytes", e.sizeBytes)
                .put("inputs", ioJson(e.inputs))
                .put("outputs", ioJson(e.outputs))
                .put("outputMode", e.outputMode)
                .put("cached", modelFile(ctx.vm, ctx.pluginId, e.name).isFile),
        )
    }
    return PluginHostBridge.ok(JSONObject().put("items", arr))
}

private fun modelFetch(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.MODEL_INFER)) return ctx.denied(PluginPermission.MODEL_INFER)
    invalidPluginId(ctx)?.let { return it }
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        return PluginHostBridge.error("model.fetch must not be called on the main thread")
    }
    val vm = ctx.vm
    if (!vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    // 与 model.infer 同一道低内存门: 校验要把整份模型读进堆, 低内存设备上直接吃掉堆上限
    if (modelLowRam(vm.appContext)) {
        return PluginHostBridge.error("model download is unavailable on low-memory devices")
    }
    if (vm.isMemoryTight()) return PluginHostBridge.error("memory is tight; retry later")
    ModelJobRegistry.sweepDiskIfDue(vm)
    val name = ctx.args.optString("model", "").trim()
    if (name.isEmpty()) return PluginHostBridge.error("model required")
    val loaded = loadModelEntries(ctx)
    loaded.error?.let { return PluginHostBridge.error(it) }
    val entry = loaded.entries.firstOrNull { it.name == name }
        ?: return PluginHostBridge.error("unknown model: $name")
    val bytesCap = modelBytesCap(Runtime.getRuntime().maxMemory())
    if (entry.sizeBytes > bytesCap) {
        return PluginHostBridge.error("model too large for this device (max $bytesCap bytes)")
    }
    val dest = modelFile(vm, ctx.pluginId, entry.name)
    val cached = {
        PluginHostBridge.ok(JSONObject().put("jobId", JSONObject.NULL).put("state", "done").put("cached", true))
    }
    if (dest.isFile) return cached()
    // 同一落盘目标同一时刻只允许一个下载者 (fetch 与 infer 两条执行器共用同一个 dest)
    val key = dest.absolutePath
    if (!ModelDownloads.tryAcquire(key)) {
        return PluginHostBridge.error("model download already in progress")
    }
    var started = false
    try {
        // 拿到闸门后复核: 上一位下载者可能刚好落盘 (TOCTOU)
        if (dest.isFile) return cached()
        if (ModelJobs.activeFor(ctx.pluginId) >= MODEL_MAX_ACTIVE_PER_PLUGIN) {
            return PluginHostBridge.error("too many model jobs in flight")
        }
        val job = ModelJobs.create(ctx.pluginId, entry.name)
            ?: return PluginHostBridge.error("too many model jobs (job table is full)")
        started = ModelJobs.submit(job) { runFetch(job, entry, dest) }
        if (!started) {
            job.state = "failed"
            job.error = "cannot start download"
            job.finishedAt = System.currentTimeMillis()
            return PluginHostBridge.error("cannot start model download")
        }
        return PluginHostBridge.ok(JSONObject().put("jobId", job.id).put("state", job.state).put("cached", false))
    } finally {
        if (!started) ModelDownloads.release(key)
    }
}

private fun modelResult(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.MODEL_INFER)) return ctx.denied(PluginPermission.MODEL_INFER)
    invalidPluginId(ctx)?.let { return it }
    val id = ctx.args.optString("jobId", "").trim()
    if (id.isEmpty()) return PluginHostBridge.error("jobId required")
    if (ctx.vm.isAppContextReady()) ModelJobRegistry.sweepDiskIfDue(ctx.vm)
    // 推理作业: 读盘 + base64 (1MiB → 1.4MB 字符串) 绝不能上主线程
    val inferJob = ModelJobRegistry.find(id, ctx.pluginId)
    if (inferJob != null) {
        if (isMainThread()) {
            return PluginHostBridge.error("model.result must be called off the main thread")
        }
        return inferResultJson(ctx, inferJob)
    }
    // 下载作业 (model.fetch)
    val job = ModelJobs.find(ctx.pluginId, id) ?: return PluginHostBridge.error("unknown job")
    val progress = if (job.bytesTotal > 0L) {
        (job.bytesDone.toDouble() / job.bytesTotal.toDouble()).coerceIn(0.0, 1.0)
    } else {
        0.0
    }
    return PluginHostBridge.ok(
        JSONObject()
            .put("state", job.state)
            .put("progress", progress)
            .put("bytesDone", job.bytesDone)
            .put("bytesTotal", job.bytesTotal)
            .put("error", job.error ?: JSONObject.NULL),
    )
}

/** 推理作业的分段读回 (只读本插件自己的作业) */
private fun inferResultJson(ctx: PluginHostContext, job: ModelInferJob): String {
    // 越界一律报错: 静默夹取会让插件拿到一个"看起来合法"的 offset/maxBytes 而读到错位数据
    val offset = ctx.args.optLong("offset", 0L)
    if (offset < 0L) return PluginHostBridge.error("offset must be >= 0")
    val rawMax = ctx.args.optLong("maxBytes", MODEL_RESULT_DEFAULT_BYTES.toLong())
    if (rawMax < 1L || rawMax > MODEL_RESULT_MAX_BYTES.toLong()) {
        return PluginHostBridge.error("maxBytes must be 1..$MODEL_RESULT_MAX_BYTES")
    }
    val maxBytes = rawMax.toInt()
    val out = JSONObject()
        .put("jobId", job.jobId)
        .put("model", job.modelName)
        .put("state", job.state)
        .put("progress", job.progress)
        .put("tilesDone", job.tilesDone)
        .put("tilesTotal", job.tilesTotal)
        .put("width", job.width)
        .put("height", job.height)
        .put("format", "rgba8_premul")
        .put("bytes", job.bytes)
        .put("offset", offset)
    val jobError = job.error
    if (jobError != null) out.put("error", jobError)
    if (job.state != ModelJobRegistry.STATE_DONE) {
        out.put("data", JSONObject.NULL)
            .put("nextOffset", offset)
            .put("eof", job.state != ModelJobRegistry.STATE_RUNNING)
        return PluginHostBridge.ok(out)
    }
    if (offset > job.bytes) {
        return PluginHostBridge.error("offset out of range (result has ${job.bytes} bytes)")
    }
    val data = ModelJobRegistry.readResult(job, offset, maxBytes)
    if (data == null) {
        // 文件没了 (被清理/取消回收) ≠ 读完了: 必须报错, 否则插件分不清 eof 与产物丢失
        return PluginHostBridge.error("inference result file is no longer available")
    }
    val next = offset + data.size
    out.put("data", Base64.encodeToString(data, Base64.NO_WRAP))
        .put("nextOffset", next)
        .put("eof", next >= job.bytes)
    return PluginHostBridge.ok(out)
}

private fun modelCancel(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.MODEL_INFER)) return ctx.denied(PluginPermission.MODEL_INFER)
    invalidPluginId(ctx)?.let { return it }
    val id = ctx.args.optString("jobId", "").trim()
    if (id.isEmpty()) return PluginHostBridge.error("jobId required")
    // 推理作业: 置取消标志 (瓦片边界生效) + 作业体终止后删结果文件; 主线程安全 (删文件走 runIoCleanup)
    if (ModelJobRegistry.find(id, ctx.pluginId) != null) {
        return PluginHostBridge.ok(ModelJobRegistry.cancelJob(ctx.vm, ctx.pluginId, id))
    }
    val job = ModelJobs.find(ctx.pluginId, id) ?: return PluginHostBridge.error("unknown job")
    if (!job.isActive) return PluginHostBridge.ok(false)
    job.cancelRequested = true
    return PluginHostBridge.ok(true)
}

// ---------------------------------------------------------------- 推理

/** 一次推理的全部已校验参数 (工作线程只读) */
private class InferPlan(
    val entry: PluginModelEntry,
    val index: Int,
    val regionX: Int,
    val regionY: Int,
    val regionW: Int,
    val regionH: Int,
    val docW: Int,
    val docH: Int,
    val tileSize: Int,
    val tileOverlap: Int,
    val maxSide: Int,
    val alphaMode: String,
)

/** 模型的输入签名 (v1: 单输入 NCHW float32, 1x3xHxW) */
private class ModelIoShape(val inputName: String, val fixedW: Int, val fixedH: Int)

/** 读会话真身的输入/输出签名; v1 只接受恰好 1 入 1 出 */
private fun inspectSessionShape(sess: OrtSession): Pair<ModelIoShape?, String?> {
    val inputs = try {
        sess.inputInfo
    } catch (t: Throwable) {
        return null to "cannot read model inputs: ${t.javaClass.simpleName}"
    }
    val outputs = try {
        sess.outputInfo
    } catch (t: Throwable) {
        return null to "cannot read model outputs: ${t.javaClass.simpleName}"
    }
    if (inputs.size != 1) return null to "v1 supports single-input models only (got ${inputs.size})"
    if (outputs.size != 1) return null to "v1 supports single-output models only (got ${outputs.size})"
    val name = inputs.keys.first()
    val info = inputs.values.first().info as? TensorInfo
        ?: return null to "model input is not a tensor"
    val shape = info.shape
    if (shape.size != 4) return null to "model input must be NCHW rank 4 (got rank ${shape.size})"
    if (shape[0] > 1L) return null to "model batch size must be 1 (got ${shape[0]})"
    if (shape[1] != 3L) return null to "model input must have 3 channels (got ${shape[1]})"
    val h = shape[2].toInt()
    val w = shape[3].toInt()
    if ((h > 0) != (w > 0)) return null to "model input must declare both H and W, or neither"
    if (h > MODEL_MAX_FIXED_SIDE || w > MODEL_MAX_FIXED_SIDE) {
        return null to "model input too large (max $MODEL_MAX_FIXED_SIDE per side)"
    }
    return ModelIoShape(name, w, h) to null
}

/** 在预乘 RGBA8 区域上做双线性采样; out[0..3] = 预乘 R/G/B/A (0..1) */
private fun samplePremul(
    region: ByteArray,
    regionW: Int,
    regionH: Int,
    fx: Float,
    fy: Float,
    out: FloatArray,
) {
    val x = fx.coerceIn(0f, (regionW - 1).toFloat())
    val y = fy.coerceIn(0f, (regionH - 1).toFloat())
    val x0 = floor(x).toInt()
    val y0 = floor(y).toInt()
    val x1 = min(x0 + 1, regionW - 1)
    val y1 = min(y0 + 1, regionH - 1)
    val tx = x - x0
    val ty = y - y0
    val i00 = (y0 * regionW + x0) * 4
    val i10 = (y0 * regionW + x1) * 4
    val i01 = (y1 * regionW + x0) * 4
    val i11 = (y1 * regionW + x1) * 4
    for (c in 0 until 4) {
        val v00 = (region[i00 + c].toInt() and 0xFF).toFloat()
        val v10 = (region[i10 + c].toInt() and 0xFF).toFloat()
        val v01 = (region[i01 + c].toInt() and 0xFF).toFloat()
        val v11 = (region[i11 + c].toInt() and 0xFF).toFloat()
        val top = v00 + (v10 - v00) * tx
        val bot = v01 + (v11 - v01) * tx
        out[c] = (top + (bot - top) * ty) / 255f
    }
}

/**
 * 把一块 (含 overlap 的) 区域填成 NCHW float32 输入张量。
 *
 * 固定尺寸模型: 等比缩放 + 居中留边 (绝不拉伸), 留边处用边缘像素复制填充;
 * 动态尺寸模型: 内容铺满整张输入 (调用方已保证最长边 ≤ maxSide)。
 */
private fun fillTileInput(
    fb: FloatBuffer,
    region: ByteArray,
    regionW: Int,
    regionH: Int,
    ex0: Int,
    ey0: Int,
    inW: Int,
    inH: Int,
    ox: Int,
    oy: Int,
    scaleX: Float,
    scaleY: Float,
    contentW: Int,
    contentH: Int,
    alphaMode: String,
    mean: List<Float>,
    std: List<Float>,
) {
    val plane = inW * inH
    val flatten = alphaMode == MODEL_ALPHA_FLATTEN_WHITE
    val px = FloatArray(4)
    for (iy in 0 until inH) {
        val cy = (iy - oy).coerceIn(0, contentH - 1)
        val fy = ey0 + (cy + 0.5f) / scaleY - 0.5f
        for (ix in 0 until inW) {
            val cx = (ix - ox).coerceIn(0, contentW - 1)
            val fx = ex0 + (cx + 0.5f) / scaleX - 0.5f
            samplePremul(region, regionW, regionH, fx, fy, px)
            val a = px[3]
            val r = if (flatten) px[0] + (1f - a) else px[0]
            val g = if (flatten) px[1] + (1f - a) else px[1]
            val b = if (flatten) px[2] + (1f - a) else px[2]
            val base = iy * inW + ix
            fb.put(base, (r - mean[0]) / std[0])
            fb.put(plane + base, (g - mean[1]) / std[1])
            fb.put(2 * plane + base, (b - mean[2]) / std[2])
        }
    }
}

/** 把模型输出双线性重采样回瓦片核心矩形 (核心矩形互不重叠, 不做融合) */
private fun resampleTileOutput(
    data: FloatArray,
    outC: Int,
    outW: Int,
    outH: Int,
    inW: Int,
    inH: Int,
    ox: Int,
    oy: Int,
    scaleX: Float,
    scaleY: Float,
    ex0: Int,
    ey0: Int,
    coreX0: Int,
    coreY0: Int,
    coreW: Int,
    coreH: Int,
    accum: FloatArray,
    regionW: Int,
) {
    val plane = outW * outH
    for (cy in 0 until coreH) {
        val ry = coreY0 + cy
        val iy = oy + (ry - ey0) * scaleY
        val v = ((iy + 0.5f) * outH / inH - 0.5f).coerceIn(0f, (outH - 1).toFloat())
        val v0 = floor(v).toInt()
        val v1 = min(v0 + 1, outH - 1)
        val ty = v - v0
        for (cx in 0 until coreW) {
            val rx = coreX0 + cx
            val ix = ox + (rx - ex0) * scaleX
            val u = ((ix + 0.5f) * outW / inW - 0.5f).coerceIn(0f, (outW - 1).toFloat())
            val u0 = floor(u).toInt()
            val u1 = min(u0 + 1, outW - 1)
            val tx = u - u0
            val dst = (ry * regionW + rx) * outC
            for (c in 0 until outC) {
                val a00 = data[c * plane + v0 * outW + u0]
                val a10 = data[c * plane + v0 * outW + u1]
                val a01 = data[c * plane + v1 * outW + u0]
                val a11 = data[c * plane + v1 * outW + u1]
                val top = a00 + (a10 - a00) * tx
                val bot = a01 + (a11 - a01) * tx
                accum[dst + c] = top + (bot - top) * ty
            }
        }
    }
}

/** 按清单声明的 outputMode 把累加值编码成预乘 RGBA8 */
private fun encodeResult(
    accum: FloatArray,
    outC: Int,
    region: ByteArray,
    plan: InferPlan,
): ByteArray {
    val n = plan.regionW * plan.regionH
    val mode = plan.entry.outputMode
    val keep = plan.alphaMode == MODEL_ALPHA_KEEP
    val mins = FloatArray(outC) { Float.MAX_VALUE }
    val maxs = FloatArray(outC) { -Float.MAX_VALUE }
    if (mode == "minmax") {
        for (i in 0 until n) {
            for (c in 0 until outC) {
                val v = accum[i * outC + c]
                if (v < mins[c]) mins[c] = v
                if (v > maxs[c]) maxs[c] = v
            }
        }
    }
    val out = ByteArray(n * 4)
    for (i in 0 until n) {
        val srcA = if (keep) region[i * 4 + 3].toInt() and 0xFF else 255
        for (c in 0 until 3) {
            val raw = accum[i * outC + min(c, outC - 1)]
            val v = when (mode) {
                "signed" -> (raw + 1f) * 0.5f
                "minmax" -> {
                    val span = maxs[c.coerceAtMost(outC - 1)] - mins[c.coerceAtMost(outC - 1)]
                    if (span > 1e-6f) (raw - mins[c.coerceAtMost(outC - 1)]) / span else 0f
                }
                else -> raw
            }
            var byte = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            // 预乘不变式: 颜色通道不得大于 alpha
            if (byte > srcA) byte = srcA
            out[i * 4 + c] = byte.toByte()
        }
        out[i * 4 + 3] = srcA.toByte()
    }
    return out
}

/**
 * 取模型会话租约。
 *
 * [preloaded] 是刚下载校验过的那一份字节 (避免二次读盘); 为 null 时才从 [dest] 读。
 * 整个函数自成帧: 返回后字节数组只剩调用方手里的引用, 调用方置空即可让 GC 立刻回收 ——
 * **同一时刻只存在一份整份 Java 拷贝** (旧实现是下载校验一份 + 推理再读一份)。
 *
 * 一律 `createSession(byte[])`: 走路径加载会让 external-data 模型读写任意文件,
 * 字节数组路径拿不到外部数据文件 ⇒ 天然拒绝。
 */
private fun acquireModelSession(
    dest: File,
    cacheKey: String,
    lowRam: Boolean,
    maxHeap: Long,
    preloaded: ByteArray?,
): ModelSessionLease {
    val bytes = preloaded ?: dest.readBytes()
    return ModelSessionCache.acquire(
        key = cacheKey,
        weightBytes = bytes.size.toLong(),
        lowRam = lowRam,
    ) {
        val reason = OnnxModelProbe.inspect(bytes)
        if (reason != null) throw IllegalStateException(reason)
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions()
        try {
            // 只用 CPU: 移动端 delegate 缺驱动/缺算子时直接 abort 进程
            opts.setIntraOpNumThreads(modelIntraOpThreads(lowRam, maxHeap))
            env.createSession(bytes, opts)
        } finally {
            try {
                opts.close()
            } catch (_: Throwable) {
            }
        }
    }
}

/**
 * 推理作业体 (跑在 ModelJobRegistry 的单线程执行器上)。
 *
 * 全程不抛未捕获异常 (工作线程的未捕获异常会杀进程); 任何失败都收敛成 job 终态。
 */
private fun runInfer(vm: PaintViewModel, job: ModelInferJob, plan: InferPlan) {
    var failure: String? = null
    var cancelled = false
    try {
        if (!pluginModelSessionAlive(vm, job.pluginId, job.docGen, job.authEpoch, job.fingerprint)) {
            ModelJobRegistry.finish(job, "plugin session ended", cancelled = true)
            return
        }
        // 1) 模型就位: 未下载则内部下载 + 四道卡口校验 (与 model.fetch 共用同一个落盘目标 ⇒ 必须串行)
        val dest = modelFile(vm, job.pluginId, plan.entry.name)
        val destKey = dest.absolutePath
        var verifiedBytes: ByteArray? = null
        if (!dest.isFile) {
            job.tilesTotal = 0
            if (!ModelDownloads.tryAcquire(destKey)) {
                ModelJobRegistry.finish(job, "model download already in progress", cancelled = false)
                return
            }
            val err = try {
                // 拿到闸门后复核: model.fetch 可能刚好落盘 (TOCTOU)
                if (dest.isFile) {
                    null
                } else {
                    downloadAndVerify(
                        plan.entry,
                        dest,
                        job.jobId,
                        { job.cancel.get() },
                        { done ->
                            job.progress = (done.toDouble() / plan.entry.sizeBytes.toDouble()).coerceIn(0.0, 1.0)
                        },
                        { bytes -> verifiedBytes = bytes },
                    )
                }
            } finally {
                ModelDownloads.release(destKey)
            }
            if (err != null) {
                if (job.cancel.get()) {
                    ModelJobRegistry.finish(job, err, cancelled = true)
                } else {
                    ModelJobRegistry.finish(job, err, cancelled = false)
                }
                return
            }
        }
        if (dest.length() != plan.entry.sizeBytes) {
            runIoCleanup { dest.delete() }
            ModelJobRegistry.finish(job, "model file size changed since verification", cancelled = false)
            return
        }
        // 2) 取会话 (走字节数组创建会话 ⇒ external-data 模型天然加载失败; 同一时刻只有一份 Java 拷贝)
        val maxHeap = Runtime.getRuntime().maxMemory()
        val lowRam = modelLowRam(vm.appContext)
        val lease = try {
            acquireModelSession(
                dest = dest,
                cacheKey = "model:${job.pluginId}:${plan.entry.name}:${dest.lastModified()}:${dest.length()}",
                lowRam = lowRam,
                maxHeap = maxHeap,
                preloaded = verifiedBytes,
            )
        } catch (t: Throwable) {
            ModelJobRegistry.finish(job, "cannot load model: ${t.message ?: t.javaClass.simpleName}", cancelled = false)
            return
        }
        // ORT 已在 native 侧持有权重副本: 尽早放掉 Java 侧那一份
        verifiedBytes = null

        lease.use outer@{ sess ->
            val shapeResult = inspectSessionShape(sess.session)
            val shape = shapeResult.first
            if (shape == null) {
                failure = shapeResult.second ?: "invalid model io"
                return@outer
            }

            // 3) 读区域像素 (预乘 RGBA8, 原点左上)
            var full: Bitmap? = null
            var recycle = true
            var region: ByteArray? = null
            try {
                val src = Bitmap.createBitmap(plan.docW, plan.docH, Bitmap.Config.ARGB_8888)
                full = src
                val read = vm.engineSync(timeoutMs = MODEL_OP_TIMEOUT_MS) {
                    ReverieCoreBridge.pluginShaderReadSource(plan.index, src)
                }
                if (read == null) {
                    // 引擎超时后仍在读该位图: 放弃 recycle, 交由 GC
                    recycle = false
                    failure = "engine timeout"
                    return@outer
                }
                if (!read) {
                    failure = "cannot read layer pixels"
                    return@outer
                }
                val buf = ByteBuffer.allocate(plan.docW * plan.docH * 4)
                src.copyPixelsToBuffer(buf)
                val pixels = buf.array()
                val out = ByteArray(plan.regionW * plan.regionH * 4)
                val rowBytes = plan.regionW * 4
                for (row in 0 until plan.regionH) {
                    System.arraycopy(
                        pixels,
                        ((plan.regionY + row) * plan.docW + plan.regionX) * 4,
                        out,
                        row * rowBytes,
                        rowBytes,
                    )
                }
                region = out
            } catch (_: OutOfMemoryError) {
                failure = "out of memory"
                return@outer
            } finally {
                if (recycle) full?.recycle()
            }
            val regionBytes = region ?: run {
                failure = "cannot read layer pixels"
                return@outer
            }

            // 4) 瓦片规划 (核心矩形互不重叠, 四周各扩 overlap 作上下文)
            val core = plan.tileSize - 2 * plan.tileOverlap
            val nx = (plan.regionW + core - 1) / core
            val ny = (plan.regionH + core - 1) / core
            if (nx.toLong() * ny.toLong() > MODEL_MAX_TILES.toLong()) {
                failure = "too many tiles (max $MODEL_MAX_TILES); use a larger tile.size"
                return@outer
            }
            job.tilesTotal = nx * ny
            val dynamic = shape.fixedW <= 0 || shape.fixedH <= 0

            val env = OrtEnvironment.getEnvironment()
            var accum: FloatArray? = null
            var accumChannels = 0
            var tileIndex = 0
            for (ty in 0 until ny) {
                for (tx in 0 until nx) {
                    if (job.cancel.get()) {
                        cancelled = true
                        return@outer
                    }
                    if (tileIndex % MODEL_LIVENESS_EVERY_TILES == 0 &&
                        !pluginModelSessionAlive(vm, job.pluginId, job.docGen, job.authEpoch, job.fingerprint)
                    ) {
                        cancelled = true
                        return@outer
                    }
                    val coreX0 = tx * core
                    val coreY0 = ty * core
                    val coreW = min(core, plan.regionW - coreX0)
                    val coreH = min(core, plan.regionH - coreY0)
                    val ex0 = max(0, coreX0 - plan.tileOverlap)
                    val ey0 = max(0, coreY0 - plan.tileOverlap)
                    val ex1 = min(plan.regionW, coreX0 + coreW + plan.tileOverlap)
                    val ey1 = min(plan.regionH, coreY0 + coreH + plan.tileOverlap)
                    val ew = ex1 - ex0
                    val eh = ey1 - ey0

                    val inW: Int
                    val inH: Int
                    val ox: Int
                    val oy: Int
                    val scaleX: Float
                    val scaleY: Float
                    val contentW: Int
                    val contentH: Int
                    if (dynamic) {
                        val s = min(plan.maxSide.toFloat() / ew, plan.maxSide.toFloat() / eh).coerceAtMost(1f)
                        inW = max(1, (ew * s).toInt())
                        inH = max(1, (eh * s).toInt())
                        ox = 0
                        oy = 0
                        scaleX = inW.toFloat() / ew
                        scaleY = inH.toFloat() / eh
                        contentW = inW
                        contentH = inH
                    } else {
                        inW = shape.fixedW
                        inH = shape.fixedH
                        val s = min(inW.toFloat() / ew, inH.toFloat() / eh)
                        scaleX = s
                        scaleY = s
                        contentW = max(1, (ew * s).toInt())
                        contentH = max(1, (eh * s).toInt())
                        ox = (inW - contentW) / 2
                        oy = (inH - contentH) / 2
                    }

                    val floatBuf = FloatBuffer.allocate(3 * inW * inH)
                    fillTileInput(
                        floatBuf, regionBytes, plan.regionW, plan.regionH, ex0, ey0,
                        inW, inH, ox, oy, scaleX, scaleY, contentW, contentH,
                        plan.alphaMode, plan.entry.mean, plan.entry.std,
                    )

                    var outData: FloatArray? = null
                    var outW = 0
                    var outH = 0
                    var outC = 0
                    try {
                        val tensor = OnnxTensor.createTensor(
                            env,
                            floatBuf,
                            longArrayOf(1, 3, inH.toLong(), inW.toLong()),
                        )
                        try {
                            sess.session.run(mapOf(shape.inputName to tensor)).use inner@{ res ->
                                if (res.size() == 0) return@inner
                                val ot = res.get(0) as? OnnxTensor ?: return@inner
                                val os = ot.info.shape
                                val c: Int
                                val h: Int
                                val w: Int
                                when {
                                    os.size >= 4 -> {
                                        c = os[1].toInt(); h = os[2].toInt(); w = os[3].toInt()
                                    }
                                    os.size == 3 -> {
                                        c = 1; h = os[1].toInt(); w = os[2].toInt()
                                    }
                                    os.size == 2 -> {
                                        c = 1; h = os[0].toInt(); w = os[1].toInt()
                                    }
                                    else -> return@inner
                                }
                                if (c != 1 && c != 3) {
                                    failure = "unsupported output channels: $c"
                                    return@inner
                                }
                                if (w <= 0 || h <= 0) {
                                    failure = "invalid output shape"
                                    return@inner
                                }
                                val fb = ot.floatBuffer
                                val plane = w * h
                                val arr = FloatArray(plane * c)
                                for (ch in 0 until c) {
                                    for (k in 0 until plane) arr[ch * plane + k] = fb.get(ch * plane + k)
                                }
                                outData = arr
                                outW = w
                                outH = h
                                outC = c
                            }
                        } finally {
                            try {
                                tensor.close()
                            } catch (_: Throwable) {
                            }
                        }
                    } catch (t: Throwable) {
                        failure = "inference failed: ${t.javaClass.simpleName}"
                        return@outer
                    }
                    val tileOut = outData
                    if (tileOut == null) {
                        if (failure == null) failure = "model returned no usable output"
                        return@outer
                    }
                    if (accum == null) {
                        accumChannels = outC
                        accum = FloatArray(plan.regionW * plan.regionH * outC)
                    } else if (outC != accumChannels) {
                        failure = "model output channels changed between tiles"
                        return@outer
                    }
                    resampleTileOutput(
                        tileOut, outC, outW, outH, inW, inH, ox, oy, scaleX, scaleY,
                        ex0, ey0, coreX0, coreY0, coreW, coreH, accum!!, plan.regionW,
                    )
                    tileIndex++
                    job.tilesDone = tileIndex
                    job.progress = tileIndex.toDouble() / job.tilesTotal.toDouble()
                }
            }

            val acc = accum ?: run {
                failure = "no tiles produced"
                return@outer
            }
            val encoded = encodeResult(acc, accumChannels, regionBytes, plan)
            val parent = job.file.parentFile
            if (parent == null || (!parent.isDirectory && !parent.mkdirs())) {
                failure = "cannot create result directory"
                return@outer
            }
            val tmp = File(parent, job.file.name + ".part")
            try {
                tmp.writeBytes(encoded)
                if (!tmp.renameTo(job.file)) {
                    tmp.copyTo(job.file, overwrite = true)
                    tmp.delete()
                }
            } catch (t: Throwable) {
                try {
                    tmp.delete()
                } catch (_: Throwable) {
                }
                failure = "cannot write result: ${t.javaClass.simpleName}"
                return@outer
            }
            job.bytes = encoded.size.toLong()
        }
    } catch (t: Throwable) {
        if (failure == null) failure = "inference crashed: ${t.javaClass.simpleName}"
    }

    if (failure != null) {
        ModelJobRegistry.finish(job, failure, cancelled = false)
        return
    }
    if (cancelled || job.cancel.get()) {
        ModelJobRegistry.finish(job, "cancelled", cancelled = true)
        return
    }
    if (!pluginModelSessionAlive(vm, job.pluginId, job.docGen, job.authEpoch, job.fingerprint)) {
        ModelJobRegistry.finish(job, "plugin session ended", cancelled = true)
        return
    }
    ModelJobRegistry.finish(job, null, cancelled = false)
}

/**
 * model.infer — 异步分块推理, 立即返回 jobId。
 *
 * 参数: {model, index?, region?:{x,y,width,height}, tile?:{size,overlap}, alpha, maxSide?}
 * 返回: {jobId}
 */
private fun modelInfer(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.MODEL_INFER)) return ctx.denied(PluginPermission.MODEL_INFER)
    invalidPluginId(ctx)?.let { return it }
    if (isMainThread()) {
        return PluginHostBridge.error("model.infer must be called off the main thread")
    }
    val vm = ctx.vm
    if (!vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
        ?: return PluginHostBridge.error("unknown plugin")
    // 设备/内存门: 低内存设备与内存吃紧时直接拒绝, 不做分辨率降级 (降级只会产出半成品)
    if (modelLowRam(vm.appContext)) {
        return PluginHostBridge.error("model inference is unavailable on low-memory devices")
    }
    if (vm.isMemoryTight()) return PluginHostBridge.error("memory is tight; retry later")

    val name = ctx.args.optString("model", "").trim()
    if (name.isEmpty()) return PluginHostBridge.error("model required")
    val loaded = loadModelEntries(ctx)
    loaded.error?.let { return PluginHostBridge.error(it) }
    val entry = loaded.entries.firstOrNull { it.name == name }
        ?: return PluginHostBridge.error("unknown model: $name")

    // alpha 口径必须显式声明: 宿主不替插件猜
    val alphaMode = ctx.args.optString("alpha", "").trim()
    if (alphaMode != MODEL_ALPHA_FLATTEN_WHITE && alphaMode != MODEL_ALPHA_KEEP) {
        return PluginHostBridge.error("alpha must be \"$MODEL_ALPHA_FLATTEN_WHITE\" or \"$MODEL_ALPHA_KEEP\"")
    }

    val docW = ctx.snap.docWidth
    val docH = ctx.snap.docHeight
    val regionObj = ctx.args.optJSONObject("region")
    val rx = regionObj?.optInt("x", 0) ?: 0
    val ry = regionObj?.optInt("y", 0) ?: 0
    val rw = regionObj?.optInt("width", docW - rx) ?: (docW - rx)
    val rh = regionObj?.optInt("height", docH - ry) ?: (docH - ry)
    validatePluginPixelRegion(docW, docH, rx, ry, rw, rh)?.let { return PluginHostBridge.error(it) }

    val index = ctx.args.optInt("index", ctx.snap.currentLayerIndex)
    if (index < 0) return PluginHostBridge.error("index must be >= 0")
    val layerCount = vm.engineSync(timeoutMs = MODEL_OP_TIMEOUT_MS) { ReverieCoreBridge.layerCount() }
        ?: return vm.pluginSyncFailure("engine timeout")
    if (index >= layerCount) return PluginHostBridge.error("layer index out of range")

    val maxSide = ctx.args.optInt("maxSide", MODEL_DYNAMIC_MAX_SIDE)
    if (maxSide < 1 || maxSide > MODEL_DYNAMIC_MAX_SIDE) {
        return PluginHostBridge.error("maxSide must be 1..$MODEL_DYNAMIC_MAX_SIDE")
    }

    val tileObj = ctx.args.optJSONObject("tile")
    val tileSize = tileObj?.optInt("size", MODEL_DEFAULT_TILE) ?: MODEL_DEFAULT_TILE
    if (tileSize < MODEL_MIN_TILE || tileSize > MODEL_MAX_TILE) {
        return PluginHostBridge.error("tile.size must be $MODEL_MIN_TILE..$MODEL_MAX_TILE")
    }
    val overlap = tileObj?.optInt("overlap", MODEL_DEFAULT_OVERLAP) ?: MODEL_DEFAULT_OVERLAP
    val maxOverlap = min(MODEL_MAX_OVERLAP, (tileSize - 1) / 2)
    if (overlap < 0 || overlap > maxOverlap) {
        return PluginHostBridge.error("tile.overlap must be 0..$maxOverlap")
    }

    // 单份 Java 拷贝的堆预算 (堆上限/8): 256MB 堆上 64MB 的模型必 OOM, 直接拒绝
    val bytesCap = modelBytesCap(Runtime.getRuntime().maxMemory())
    if (entry.sizeBytes > bytesCap) {
        return PluginHostBridge.error("model too large for this device (max $bytesCap bytes)")
    }

    val fingerprint = netFingerprintOf(plugin)
    ModelJobRegistry.sweep(vm)
    val job = ModelJobRegistry.createJob(vm, ctx.pluginId, entry.name, fingerprint, rw, rh)
        ?: return PluginHostBridge.error("too many in-flight inference jobs")
    val plan = InferPlan(
        entry, index, rx, ry, rw, rh, docW, docH, tileSize, overlap, maxSide, alphaMode,
    )
    ModelJobRegistry.submit(job, Runnable { runInfer(vm, job, plan) })
    PluginDiagnostics.log(
        "model.infer",
        "plugin" to ctx.pluginId,
        "job" to job.jobId,
        "model" to entry.name,
        "w" to rw,
        "h" to rh,
    )
    return PluginHostBridge.ok(JSONObject().put("jobId", job.jobId))
}

/**
 * 把结果区域写回图层: 复用滤镜三步协议 (备份 → 写预览 → 提交单步撤销), 任何失败都回滚备份。
 */
private fun applyPatchToLayer(
    vm: PaintViewModel,
    index: Int,
    x: Int,
    y: Int,
    rw: Int,
    rh: Int,
    docW: Int,
    docH: Int,
    patch: ByteArray,
    label: String,
): String {
    var full: Bitmap? = null
    var recycle = true
    return try {
        val dst = Bitmap.createBitmap(docW, docH, Bitmap.Config.ARGB_8888)
        full = dst
        val buf = ByteBuffer.allocate(docW * docH * 4)
        var failure: String? = null
        var committed = false
        val done = vm.engineSync(notify = true, timeoutMs = MODEL_OP_TIMEOUT_MS) {
            val targets = intArrayOf(index)
            // 引擎真身复核: beginFilterPreviewMulti 第一行会 clear() 备份表, UI 滤镜会话在途时
            // 必须整条放弃, 否则用户无法撤销
            if (ReverieCoreBridge.filterPreviewActive()) {
                failure = "filter session active"
                return@engineSync false
            }
            ReverieCoreBridge.beginFilterPreviewMulti(targets)
            try {
                if (!ReverieCoreBridge.pluginShaderReadSource(index, dst)) {
                    failure = "cannot read layer pixels"
                    return@engineSync false
                }
                dst.copyPixelsToBuffer(buf)
                val pixels = buf.array()
                val rowBytes = rw * 4
                for (row in 0 until rh) {
                    System.arraycopy(patch, row * rowBytes, pixels, ((y + row) * docW + x) * 4, rowBytes)
                }
                buf.rewind()
                dst.copyPixelsFromBuffer(buf)
                if (!ReverieCoreBridge.pluginShaderWritePreview(targets, dst)) {
                    failure = "cannot write layer pixels"
                    return@engineSync false
                }
                ReverieCoreBridge.commitFilterMulti(targets, label)
                committed = true
                true
            } finally {
                if (!committed) ReverieCoreBridge.cancelFilterMulti(targets)
            }
        }
        if (done == null) {
            recycle = false
            return vm.pluginSyncFailure("engine timeout")
        }
        val err = failure
        if (err != null) return PluginHostBridge.error(err)
        if (!done) return PluginHostBridge.error("cannot write layer pixels")
        PluginHostBridge.ok(true)
    } catch (_: OutOfMemoryError) {
        PluginHostBridge.error("out of memory")
    } finally {
        if (recycle) full?.recycle()
    }
}

/**
 * model.apply — 把已完成作业的结果一次性原子写回图层 (单步撤销)。
 *
 * 参数: {jobId, index, x, y}
 * 返回: true
 */
private fun modelApply(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.MODEL_INFER)) return ctx.denied(PluginPermission.MODEL_INFER)
    invalidPluginId(ctx)?.let { return it }
    if (isMainThread()) {
        return PluginHostBridge.error("model.apply must be called off the main thread")
    }
    val vm = ctx.vm
    if (!vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    ModelJobRegistry.sweepDiskIfDue(vm)
    val jobId = ctx.args.optString("jobId", "").trim()
    if (jobId.isEmpty()) return PluginHostBridge.error("jobId required")
    val job = ModelJobRegistry.find(jobId, ctx.pluginId) ?: return PluginHostBridge.error("unknown job")
    if (job.state != ModelJobRegistry.STATE_DONE) {
        return PluginHostBridge.error("job is not finished (state=${job.state})")
    }
    if (!pluginModelSessionAlive(vm, ctx.pluginId, job.docGen, job.authEpoch, job.fingerprint)) {
        return PluginHostBridge.error("plugin session ended")
    }
    pluginGeometryBlockReason(ctx.snap)?.let { return PluginHostBridge.error(it) }

    val index = ctx.args.optInt("index", ctx.snap.currentLayerIndex)
    if (index < 0) return PluginHostBridge.error("index must be >= 0")
    // 越界必须自己报清楚: 落到引擎里只会得到一句误导性的 "cannot read layer pixels"
    val layerCount = vm.engineSync(timeoutMs = MODEL_OP_TIMEOUT_MS) { ReverieCoreBridge.layerCount() }
        ?: return vm.pluginSyncFailure("engine timeout")
    if (index >= layerCount) return PluginHostBridge.error("layer index out of range")
    if (!ctx.layerEditable(index)) return ctx.notEditable()

    val x = ctx.args.optInt("x", 0)
    val y = ctx.args.optInt("y", 0)
    val docW = ctx.snap.docWidth
    val docH = ctx.snap.docHeight
    validatePluginPixelRegion(docW, docH, x, y, job.width, job.height)
        ?.let { return PluginHostBridge.error(it) }

    val expected = job.width.toLong() * job.height.toLong() * 4L
    if (job.bytes != expected) return PluginHostBridge.error("result size mismatch")
    val patch = try {
        job.file.readBytes()
    } catch (_: Throwable) {
        return PluginHostBridge.error("cannot read inference result")
    }
    if (patch.size.toLong() != expected) return PluginHostBridge.error("result size mismatch")

    val out = applyPatchToLayer(vm, index, x, y, job.width, job.height, docW, docH, patch, MODEL_APPLY_LABEL)
    PluginDiagnostics.log("model.apply", "plugin" to ctx.pluginId, "job" to job.jobId, "index" to index)
    return out
}

internal object PluginHostModel {
    /**
     * 卸载清理: 取消该插件在途 model.fetch 下载作业并递归删除 `filesDir/plugin_models/<pluginId>`。
     * 主线程安全: 通过 [runIoCleanup] 投递到后台单线程清理, 不阻塞 UI。
     */
    fun clearPlugin(context: Context, pluginId: String) {
        if (!PluginPathGuard.isValidPluginId(pluginId)) return
        ModelJobs.cancelPlugin(pluginId)
        val dir = File(File(context.filesDir, MODEL_DIR), pluginId)
        runIoCleanup {
            try {
                dir.deleteRecursively()
            } catch (_: Throwable) {
            }
        }
        PluginDiagnostics.log("model.clearPlugin", "plugin" to pluginId)
    }
}

internal val pluginModelMethods: Map<String, PluginHostHandler> = mapOf(
    "model.list" to ::modelList,
    "model.fetch" to ::modelFetch,
    "model.infer" to ::modelInfer,
    "model.result" to ::modelResult,
    "model.cancel" to ::modelCancel,
    "model.apply" to ::modelApply,
)
