/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostBrushImport.kt - 笔刷域的最小写入原语 (brush.resource.* / brush.preset.*)
 *
 * 宿主只提供"把字节安全装进 brushstore"的领域原语, **不做**暂存区 → 预览 → 确认入库的工作流:
 * 暂存与预览是插件自己的事 (插件用自己的 workspace.* 暂存、用自己的面板预览), 用户确认后调这里的原语。
 *
 * 三条硬约束 (违反即缺陷):
 *  1. 资源引用只能是内容寻址 ref (`<kind>:<md5>`, 由 brush.resource.register 经
 *     ResourceStore.register 产生)。这里**没有任何**接受"笔尖文件名 / 纹理名"字符串的入口,
 *     插件传字符串当笔尖名的路径不存在; brush.preset.import 只按 md5 在索引里解析 ref。
 *  2. 畸形 kpp 不会报错, 引擎 loadBrushPresetsFromDir 只按文件名枚举、不看内容, 缺资源只会
 *     静默退化成 1px 废笔。所以导入前过 isReadablePreset, materialize 之后**回读复核**
 *     (可读 + paintopid + 引用的笔尖/纹理真的在盘上), 不过的条目整体回滚进 failed。
 *  3. 批量只做**一次** reload、**一次** identity 扫描: 撞名集合由 BrushImportPipeline.commitPluginBatch
 *     整批共用一次 takenNames, 整批结束后在主线程重载一次预设表 (既有 brush.presets.create 每条
 *     reload 一次, 几百支笔是 O(N²))。
 *
 * 覆盖防护沿用既有那套 (takenNames + uniqueDisplayName 撞名加包名与序号, 从不覆盖已有文件与内置预设),
 * 写门控沿用既有那套 (存储只读 / 落笔中一律拒绝: 重载预设表会打断在途笔画)。
 *
 * 线程: handler 跑在插件工作线程, 磁盘 IO 直接在这里做; 需要读 Compose 镜像与重载预设表的部分走
 * guardedMainRead (主线程)。主线程调用一律拒绝 (会自锁)。
 */
package com.reverie.paint.core.plugin

import android.util.Base64
import com.reverie.paint.core.BrushExportSource
import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.core.brushstore.AtomicFiles
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushImportPipeline
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import com.reverie.paint.core.brushstore.ResourceDirs
import com.reverie.paint.core.brushstore.ResourceStore
import com.reverie.paint.core.reloadBrushPresets
import com.reverie.paint.core.saveBrushGroups
import com.reverie.paint.model.plugin.PluginPackageLimits
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/** 资源文件名上限 (超出部分截断, 落盘名由 ResourceStore 决定) */
private const val RESOURCE_NAME_MAX = 64

/** 预设显示名上限 (与 BrushImportPipeline 的硬门一致) */
private const val PRESET_NAME_MAX = 96

/** 分组名上限 */
private const val GROUP_NAME_MAX = 48

/** 单次 brush.preset.import 的条目数上限 */
private const val IMPORT_MAX_ITEMS = 64

/** 导出字节不超过该值时直接内联 base64, 超过则落盘成导出作业并返回 jobId 供分段读 */
private const val EXPORT_INLINE_MAX_BYTES = 1 * 1024 * 1024

/** 导出作业分段读的默认 / 最大单段字节 (与 net.result 的分段读范式同量级) */
private const val EXPORT_SEGMENT_DEFAULT_BYTES = 256 * 1024
private const val EXPORT_SEGMENT_MAX_BYTES = 1 * 1024 * 1024

/** 从作业文件分段读回时的单段字节 */
private const val JOB_READ_CHUNK_BYTES = 256 * 1024

/** 单条目字节上限: 沿用插件包解压预算 (32 MiB) */
private val MAX_ENTRY_BYTES = PluginPackageLimits.MAX_ENTRY_BYTES

/** 整批字节上限: 沿用插件包解压总预算 (64 MiB), 防止 N 条同时堆在内存 */
private val MAX_TOTAL_BYTES = PluginPackageLimits.MAX_TOTAL_BYTES

/** base64 字符数上限: 4 字符一组 -> 3 字节, 先于解码拦超大输入 */
private val MAX_BASE64_CHARS = MAX_ENTRY_BYTES / 3 * 4 + 8

private val REF_MD5 = Regex("^[0-9a-f]{32}$")

/** 内建分组名: 插件给的 group 不应把内置分组当成自定义分组再登记一遍 */
private val RESERVED_GROUPS = com.reverie.paint.core.BrushGroupIds.PINNED

// ---------------------------------------------------------------- 字节来源

private class BytesResult(val bytes: ByteArray?, val error: String?)

private class RefPlan(
    val tips: List<ResourceStore.Ref>,
    val patterns: List<ResourceStore.Ref>,
    val error: String?,
)

/**
 * 条目的字节来源: 内联 base64 (`data`) 或已有作业 (`jobId`, 本插件自己的导出作业或 net 作业)。
 * 大字节走 jobId —— 从作业文件分段读, 不再把几十 MB 的 base64 字符串塞进一次调用。
 */
private fun readEntryBytes(ctx: PluginHostContext, obj: JSONObject, what: String): BytesResult {
    val hasData = obj.has("data") && !obj.isNull("data")
    val jobId = obj.optString("jobId", "").trim()
    if (hasData && jobId.isNotEmpty()) {
        return BytesResult(null, "$what: pass either data or jobId, not both")
    }
    if (!hasData && jobId.isEmpty()) return BytesResult(null, "$what: data or jobId required")
    if (hasData) {
        val encoded = obj.optString("data", "")
        if (encoded.isEmpty()) return BytesResult(null, "$what: data is empty")
        if (encoded.length.toLong() > MAX_BASE64_CHARS) {
            return BytesResult(null, "$what: entry too large: over $MAX_ENTRY_BYTES bytes")
        }
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return BytesResult(null, "$what: data is not valid base64")
        }
        if (bytes.isEmpty()) return BytesResult(null, "$what: data is empty")
        if (bytes.size.toLong() > MAX_ENTRY_BYTES) {
            return BytesResult(null, "$what: entry too large: ${bytes.size} > $MAX_ENTRY_BYTES bytes")
        }
        return BytesResult(bytes, null)
    }
    return readJobBytes(ctx, jobId, what)
}

/** jobId 字节: 本插件自己的导出作业优先, 其次本插件自己的 net 作业 (复用 NetJobRegistry 分段读) */
private fun readJobBytes(ctx: PluginHostContext, jobId: String, what: String): BytesResult {
    val exported = BrushExportJobs.find(jobId, ctx.pluginId)
    if (exported != null) {
        if (exported.bytes > MAX_ENTRY_BYTES) {
            return BytesResult(null, "$what: entry too large: ${exported.bytes} > $MAX_ENTRY_BYTES bytes")
        }
        val bytes = BrushExportJobs.readAll(exported)
            ?: return BytesResult(null, "$what: export job file is no longer available")
        return BytesResult(bytes, null)
    }
    val net = NetJobRegistry.find(jobId, ctx.pluginId)
        ?: return BytesResult(null, "$what: unknown job")
    if (net.state != "done") return BytesResult(null, "$what: job is not finished (state=${net.state})")
    if (net.truncated) return BytesResult(null, "$what: job body is truncated")
    val err = net.error
    if (err != null) return BytesResult(null, "$what: job failed: $err")
    val file = net.file
    if (!file.isFile) return BytesResult(null, "$what: job body is no longer available")
    val size = file.length()
    if (size > MAX_ENTRY_BYTES) {
        return BytesResult(null, "$what: entry too large: $size > $MAX_ENTRY_BYTES bytes")
    }
    val out = ByteArray(size.toInt())
    var offset = 0L
    while (offset < size) {
        val want = minOf(JOB_READ_CHUNK_BYTES.toLong(), size - offset).toInt()
        val chunk = NetJobRegistry.readBody(net, offset, want)
            ?: return BytesResult(null, "$what: job body is no longer available")
        if (chunk.isEmpty()) break
        System.arraycopy(chunk, 0, out, offset.toInt(), chunk.size)
        offset += chunk.size
    }
    if (offset != size) return BytesResult(null, "$what: job body is shorter than reported")
    return BytesResult(out, null)
}

// ---------------------------------------------------------------- 引用与名字

/** ref 令牌: `<kind>:<md5>` (kind 取 ResourceStore.Kind.dirName); 只认索引里登记过的内容寻址 ref */
private fun parseRefToken(token: String, store: ResourceStore): ResourceStore.Ref? {
    val sep = token.indexOf(':')
    if (sep <= 0) return null
    val kind = when (token.substring(0, sep)) {
        "brushes" -> ResourceStore.Kind.TIP
        "patterns" -> ResourceStore.Kind.PATTERN
        else -> return null
    }
    val md5 = token.substring(sep + 1).trim().lowercase()
    if (!REF_MD5.matches(md5)) return null
    return store.resolve(md5, kind)
}

private fun refToken(kind: ResourceStore.Kind, md5: String): String = "${kind.dirName}:$md5"

private fun resolveRefs(arr: JSONArray?, store: ResourceStore): RefPlan {
    val tips = ArrayList<ResourceStore.Ref>()
    val patterns = ArrayList<ResourceStore.Ref>()
    if (arr == null) return RefPlan(tips, patterns, null)
    for (i in 0 until arr.length()) {
        val token = arr.optString(i, "").trim()
        if (token.isEmpty()) return RefPlan(tips, patterns, "resources[$i] must be a ref string")
        val ref = parseRefToken(token, store)
            ?: return RefPlan(
                tips,
                patterns,
                "unknown resource ref: $token (register it with brush.resource.register first)",
            )
        if (ref.kind == ResourceStore.Kind.TIP) tips += ref else patterns += ref
    }
    return RefPlan(tips, patterns, null)
}

/** 去掉路径分隔符与控制字符、限长、去尾点; 空则 null (落盘名最终仍由 ResourceStore 决定) */
private fun sanitizeName(raw: String, maxLen: Int): String? {
    val cleaned = raw.trim()
        .filter { it.code >= 0x20 && it.code != 0x7f && it != '/' && it != '\\' }
        .take(maxLen)
        .trim()
        .trimEnd('.')
        .trim()
    return cleaned.ifEmpty { null }
}

private fun kindOf(raw: String): ResourceStore.Kind? = when (raw.trim().lowercase()) {
    "brushes" -> ResourceStore.Kind.TIP
    "patterns" -> ResourceStore.Kind.PATTERN
    else -> null
}

private fun failureJson(index: Int, reason: String): JSONObject =
    JSONObject().put("index", index).put("reason", reason)

/** 写门控: 存储只读 / 存储未就绪 / 落笔进行中 (重载预设表会打断在途笔画) */
private fun importWriteGate(ctx: PluginHostContext): String? {
    if (BrushStoreBootstrap.readOnly) return PluginHostBridge.error("brush store is read-only")
    if (BrushStoreBootstrap.storeRootDir == null) return PluginHostBridge.error("brush store is not ready")
    if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
    var stroke = false
    ctx.guardedMainRead("brush.import.gate") {
        val vm = ctx.vm
        stroke = vm.isStrokeSessionActive || vm.activeStrokeToolOverride != null
    }?.let { return it }
    return if (stroke) PluginHostBridge.error("stroke in progress") else null
}

// ---------------------------------------------------------------- 导出作业表

/**
 * 导出字节的作业表 (大预设不内联 base64): 字节落 `filesDir/plugin_brush_export/<pluginId>/<jobId>.bin`,
 * 读回按 offset 分段 (与 NetJobRegistry / ModelJobRegistry 同一范式), 不在内存里堆积整份 base64。
 * 同一份 jobId 也可直接作为 brush.resource.register / brush.preset.import 的 `data: jobId` 字节来源。
 */
private object BrushExportJobs {

    private const val DIR = "plugin_brush_export"
    private const val MAX_PER_PLUGIN = 4
    private const val BUDGET_BYTES = 64L * 1024 * 1024
    private const val STALE_MS = 60 * 60_000L

    class Job(
        val jobId: String,
        val pluginId: String,
        val file: File,
        val ext: String,
        val bytes: Long,
        val createdAt: Long,
    )

    private val lock = Any()
    private val jobs = LinkedHashMap<String, Job>()
    private var counter = 0L

    /** 落盘并登记; 超限先淘汰本插件最旧的作业; 写盘失败返回 null */
    fun create(filesDir: File, pluginId: String, ext: String, bytes: ByteArray): Job? {
        if (!PluginPathGuard.isValidPluginId(pluginId)) return null
        val dir = File(File(filesDir, DIR), pluginId)
        val evicted = ArrayList<Job>()
        val created = synchronized(lock) {
            var mine = 0
            var retained = 0L
            for (j in jobs.values) {
                if (j.pluginId != pluginId) continue
                mine++
                retained += j.bytes
            }
            while (mine >= MAX_PER_PLUGIN || retained > BUDGET_BYTES) {
                val old = jobs.values.firstOrNull { it.pluginId == pluginId } ?: break
                jobs.remove(old.jobId)
                evicted += old
                mine--
                retained -= old.bytes
            }
            val id = "x" + java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + (++counter)
            val job = Job(id, pluginId, File(dir, "$id.bin"), ext, bytes.size.toLong(), System.currentTimeMillis())
            jobs[id] = job
            job
        }
        for (old in evicted) runCatching { old.file.delete() }
        return runCatching {
            AtomicFiles.write(created.file, bytes)
            created
        }.getOrElse {
            synchronized(lock) { jobs.remove(created.jobId) }
            runCatching { created.file.delete() }
            null
        }
    }

    /** 只能取本插件自己的作业 */
    fun find(jobId: String, pluginId: String): Job? {
        if (jobId.isEmpty()) return null
        val job = synchronized(lock) { jobs[jobId] } ?: return null
        return if (job.pluginId == pluginId) job else null
    }

    /** 从作业文件读一段 (offset 越界返回空数组; 文件不可用返回 null) */
    fun read(job: Job, offset: Long, maxBytes: Int): ByteArray? {
        val f = job.file
        if (!f.isFile) return null
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                if (offset >= len) return@use ByteArray(0)
                raf.seek(offset)
                val want = minOf(maxBytes.toLong(), len - offset).toInt()
                val buf = ByteArray(want)
                var done = 0
                while (done < want) {
                    val n = raf.read(buf, done, want - done)
                    if (n < 0) break
                    done += n
                }
                if (done == want) buf else buf.copyOf(done)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 分段读满整份 (文件短于登记长度返回 null, 不静默截断) */
    fun readAll(job: Job): ByteArray? {
        val out = ByteArray(job.bytes.toInt())
        var offset = 0L
        while (offset < job.bytes) {
            val want = minOf(JOB_READ_CHUNK_BYTES.toLong(), job.bytes - offset).toInt()
            val chunk = read(job, offset, want) ?: return null
            if (chunk.isEmpty()) break
            System.arraycopy(chunk, 0, out, offset.toInt(), chunk.size)
            offset += chunk.size
        }
        return if (offset == job.bytes) out else null
    }

    /** 进程被杀残留清扫: 超过 1 小时未修改且不在册的落盘文件回收 */
    fun sweep(filesDir: File) {
        val root = File(filesDir, DIR)
        if (!root.isDirectory) return
        val now = System.currentTimeMillis()
        val live = synchronized(lock) { jobs.values.mapTo(HashSet()) { it.file.absolutePath } }
        root.listFiles()?.forEach { pluginDir ->
            pluginDir.listFiles()?.forEach { f ->
                if (f.isFile && f.absolutePath !in live && now - f.lastModified() > STALE_MS) {
                    runCatching { f.delete() }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 方法表

internal val pluginBrushImportMethods: Map<String, PluginHostHandler> = mapOf(

    // 登记一份笔尖 / 纹理字节, 返回内容寻址 ref (后续 brush.preset.import 唯一可用的资源引用)
    "brush.resource.register" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        if (isMainThread()) {
            return@to PluginHostBridge.error("brush.resource.register must not be called on the main thread")
        }
        importWriteGate(ctx)?.let { return@to it }
        val kind = kindOf(ctx.args.optString("kind", ""))
            ?: return@to PluginHostBridge.error("kind must be brushes or patterns")
        val preferred = sanitizeName(ctx.args.optString("name", ""), RESOURCE_NAME_MAX)
            ?: return@to PluginHostBridge.error("name required")
        val source = readEntryBytes(ctx, ctx.args, "resource")
        source.error?.let { return@to PluginHostBridge.error(it) }
        val bytes = source.bytes ?: return@to PluginHostBridge.error("resource bytes are unavailable")
        val filesDir = ctx.vm.appContext.filesDir
        val store = BrushStoreBootstrap.resourceStore(filesDir)
        val ref = try {
            store.register(bytes, kind, preferred)
        } catch (t: Throwable) {
            return@to PluginHostBridge.error("cannot register resource: ${t.message ?: t.javaClass.simpleName}")
        }
        val file = store.fileFor(ref)
        if (!file.isFile || file.length() <= 0L) {
            return@to PluginHostBridge.error("resource was not written to disk")
        }
        PluginHostBridge.ok(
            JSONObject()
                .put("ref", refToken(kind, ref.md5))
                .put("name", ref.file)
                .put("md5", ref.md5)
                .put("sizeBytes", file.length())
                .put("renamed", ref.file != preferred),
        )
    },

    // 列已登记的笔尖 / 纹理 (只给名字 + md5 + 大小; ref 可由 kind + md5 复原)
    "brush.resource.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        if (!ctx.vm.isAppContextReady()) return@to PluginHostBridge.error("no active document session")
        val kind = kindOf(ctx.args.optString("kind", ""))
            ?: return@to PluginHostBridge.error("kind must be brushes or patterns")
        val store = BrushStoreBootstrap.resourceStore(ctx.vm.appContext.filesDir)
        val items = JSONArray()
        for (ref in store.all()) {
            if (ref.kind != kind) continue
            val file = store.fileFor(ref)
            if (!file.isFile) continue
            items.put(JSONObject().put("name", ref.file).put("md5", ref.md5).put("sizeBytes", file.length()))
        }
        PluginHostBridge.ok(JSONObject().put("items", items).put("count", items.length()))
    },

    // 批量入库预设: 一次 commit、一次 reload、一次 identity 扫描; 失败条目整体回滚并给 reason
    "brush.preset.import" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.BRUSH_WRITE)) return@to ctx.denied(PluginPermission.BRUSH_WRITE)
        if (isMainThread()) {
            return@to PluginHostBridge.error("brush.preset.import must not be called on the main thread")
        }
        importWriteGate(ctx)?.let { return@to it }
        val arr = ctx.args.optJSONArray("items")
            ?: return@to PluginHostBridge.error("items must be an array")
        if (arr.length() == 0) return@to PluginHostBridge.error("items must not be empty")
        if (arr.length() > IMPORT_MAX_ITEMS) {
            return@to PluginHostBridge.error("too many items: ${arr.length()} > $IMPORT_MAX_ITEMS")
        }
        val group = ctx.args.optString("group", "").trim().ifBlank { null }
        if (group != null && group.length > GROUP_NAME_MAX) {
            return@to PluginHostBridge.error("group too long (max $GROUP_NAME_MAX)")
        }
        val filesDir = ctx.vm.appContext.filesDir
        val store = BrushStoreBootstrap.resourceStore(filesDir)
        val presetDir = ResourceDirs.presets(filesDir)

        val failed = ArrayList<JSONObject>()
        val incoming = ArrayList<BrushImportPipeline.PluginIncoming>()
        val slotIndex = ArrayList<Int>()
        var total = 0L
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
            if (obj == null) {
                failed += failureJson(i, "item must be an object")
                continue
            }
            val name = sanitizeName(obj.optString("name", ""), PRESET_NAME_MAX)
            if (name == null) {
                failed += failureJson(i, "name required")
                continue
            }
            val ext = obj.optString("ext", "").trim().lowercase()
            if (ext.isEmpty()) {
                failed += failureJson(i, "ext required (kpp / myb)")
                continue
            }
            val source = readEntryBytes(ctx, obj, "items[$i]")
            source.error?.let { failed += failureJson(i, it) }
            val bytes = source.bytes
            if (bytes == null) continue
            total += bytes.size
            if (total > MAX_TOTAL_BYTES) {
                failed += failureJson(i, "batch too large: over $MAX_TOTAL_BYTES bytes in total")
                continue
            }
            val refs = resolveRefs(obj.optJSONArray("resources"), store)
            refs.error?.let { failed += failureJson(i, it) }
            if (refs.error != null) continue
            incoming += BrushImportPipeline.PluginIncoming(name, ext, bytes, ctx.pluginId, refs.tips, refs.patterns)
            slotIndex += i
        }

        val imported = JSONArray()
        val importedIds = ArrayList<String>()
        if (incoming.isNotEmpty()) {
            val outcomes = BrushImportPipeline.commitPluginBatch(incoming, presetDir, store)
            for ((pos, outcome) in outcomes.withIndex()) {
                val id = outcome.id
                if (id == null) {
                    failed += failureJson(slotIndex[pos], outcome.reason ?: "import rejected")
                    continue
                }
                importedIds += id
                imported.put(
                    JSONObject()
                        .put("index", slotIndex[pos])
                        .put("id", id)
                        .put("name", outcome.name ?: JSONObject.NULL)
                        .put("renamed", outcome.renamed),
                )
            }
        }

        if (importedIds.isNotEmpty()) {
            // 整批只重载一次 (selectName = null: 不得把新导入的笔设成活动笔, 也不写工具槽)
            ctx.guardedMainRead("brush.preset.import.reload") {
                val vm = ctx.vm
                if (group != null) {
                    var groups = vm.userBrushGroups
                    for (id in importedIds) groups = groups + (id to group)
                    vm.userBrushGroups = groups
                    if (group !in vm.customBrushGroups && group !in RESERVED_GROUPS) {
                        vm.customBrushGroups = vm.customBrushGroups + group
                    }
                    vm.saveBrushGroups()
                }
                vm.reloadBrushPresets()
            }?.let { return@to it }
        }

        val failedOut = JSONArray()
        for (f in failed.sortedBy { it.optInt("index") }) failedOut.put(f)
        PluginHostBridge.ok(
            JSONObject()
                .put("imported", imported)
                .put("failed", failedOut)
                .put("count", imported.length()),
        )
    },

    // 导出用户预设的有效字节 (内置出厂预设一律拒绝, 避免内置资产外流); 大字节落盘成作业按 offset 分段读
    "brush.preset.export" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        if (isMainThread()) {
            return@to PluginHostBridge.error("brush.preset.export must not be called on the main thread")
        }
        if (!ctx.vm.isAppContextReady()) return@to PluginHostBridge.error("no active document session")
        val jobId = ctx.args.optString("jobId", "").trim()
        if (jobId.isNotEmpty()) return@to exportSegment(ctx, jobId)
        val id = ctx.args.optString("id", "").trim()
        if (id.isEmpty()) return@to PluginHostBridge.error("id required")
        val entry = BrushStoreVm.resolveEntry(id) ?: return@to PluginHostBridge.error("preset not found")
        if (entry.kind == BrushIdentity.Kind.BUILTIN || BrushIdentity.isBuiltin(id)) {
            return@to PluginHostBridge.error("built-in presets cannot be exported")
        }
        val filesDir = ctx.vm.appContext.filesDir
        val presetDir = ResourceDirs.presets(filesDir)
        val exported = BrushExportSource.effective(id, presetDir, BrushExportSource.assetReader(ctx.vm.appContext))
            ?: return@to PluginHostBridge.error("preset bytes are not available")
        val bytes = exported.bytes
        if (bytes.isEmpty()) return@to PluginHostBridge.error("preset bytes are empty")
        if (bytes.size.toLong() > MAX_ENTRY_BYTES) {
            return@to PluginHostBridge.error("preset too large: ${bytes.size} > $MAX_ENTRY_BYTES bytes")
        }
        if (bytes.size <= EXPORT_INLINE_MAX_BYTES) {
            return@to PluginHostBridge.ok(
                JSONObject()
                    .put("id", id)
                    .put("ext", exported.ext)
                    .put("sizeBytes", bytes.size)
                    .put("jobId", JSONObject.NULL)
                    .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)),
            )
        }
        BrushExportJobs.sweep(filesDir)
        val job = BrushExportJobs.create(filesDir, ctx.pluginId, exported.ext, bytes)
            ?: return@to PluginHostBridge.error("cannot create export job (too many in flight)")
        PluginHostBridge.ok(
            JSONObject()
                .put("id", id)
                .put("ext", exported.ext)
                .put("sizeBytes", bytes.size)
                .put("jobId", job.jobId)
                .put("data", JSONObject.NULL),
        )
    },
)

/** 导出作业的分段读回 (只读本插件自己的作业; 越界一律报错, 不静默夹取) */
private fun exportSegment(ctx: PluginHostContext, jobId: String): String {
    val job = BrushExportJobs.find(jobId, ctx.pluginId) ?: return PluginHostBridge.error("unknown job")
    val offset = ctx.args.optLong("offset", 0L)
    if (offset < 0L) return PluginHostBridge.error("offset must be >= 0")
    val rawMax = ctx.args.optLong("maxBytes", EXPORT_SEGMENT_DEFAULT_BYTES.toLong())
    if (rawMax < 1L || rawMax > EXPORT_SEGMENT_MAX_BYTES) {
        return PluginHostBridge.error("maxBytes must be 1..$EXPORT_SEGMENT_MAX_BYTES")
    }
    if (offset > job.bytes) {
        return PluginHostBridge.error("offset out of range (preset has ${job.bytes} bytes)")
    }
    val data = BrushExportJobs.read(job, offset, rawMax.toInt())
        ?: return PluginHostBridge.error("export job file is no longer available")
    val next = offset + data.size
    return PluginHostBridge.ok(
        JSONObject()
            .put("jobId", job.jobId)
            .put("ext", job.ext)
            .put("sizeBytes", job.bytes)
            .put("offset", offset)
            .put("nextOffset", next)
            .put("eof", next >= job.bytes)
            .put("data", Base64.encodeToString(data, Base64.NO_WRAP)),
    )
}
