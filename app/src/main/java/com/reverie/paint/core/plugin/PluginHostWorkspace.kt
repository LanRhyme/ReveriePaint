/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostWorkspace.kt - 插件私有应用级 blob 工作区 (workspace.*)
 *
 * 与既有能力的分工:
 * - asset.*    随 .revp 走的文档内嵌资产 (单条 4 MiB, 键落 reverie.anim.plugin.<id>.* 命名空间)
 * - store.*    插件私有小 KV (单值 8KB / 总量 64KB 字符串, 装不下二进制)
 * - workspace.*(本文件) 与文档无关的应用级 blob: 暂存 / 缓存 / 中间产物
 *
 * 宿主只提供通用原语 (put / get / list / delete), **不提供"暂存区 → 入库"工作流**:
 * 插件自己用工作区暂存、自己出预览 UI, 用户确认后自己去调领域写入接口。
 *
 * 落盘布局 (filesDir/plugin_workspace/<pluginId>/):
 *   <sha256(key)>.bin    字节本体 (体积永远以实测文件长度为准, 不信 meta)
 *   <sha256(key)>.json   key 回读校验 + createdAt
 *   owner.json           身份指纹 (version + installedAt); 覆盖升级/重装即整目录作废
 *   *.tmp                写入中的临时文件 (崩溃残留由 sweep 回收)
 *
 * 安全边界:
 * - key 只做白名单校验, 非法即报错, **绝不静默改写**; key 本身不参与落盘路径 ——
 *   文件名是宿主算的 sha256(key), 目录名是沙盒注入的 pluginId (再过 PluginPathGuard.isValidPluginId),
 *   因此落盘路径完全不受插件参数影响
 * - 插件只能看到自己的目录: 目录按 pluginId 隔离, 作业来源也按 pluginId 复核
 * - 配额: 单条 ≤ 64 MiB / 每插件总量 ≤ 256 MiB / 键数 ≤ 512, 超限一律报错不截断
 * - 写原子性: 临时文件 + fsync + rename; 先落 meta 再落 blob, 任何一步失败都不留半截条目
 * - 并发: 每插件一把可重入锁串行化全部写操作 (配额核算 + blob/meta 一致性); 读不加锁
 *   (rename 是原子替换, 读者永远看到完整文件)
 * - 主线程调用一律拒绝 (与 net.fetch 同口径)
 * - 作业来源 (net.* / model.*) 还要复核对应权限: 工作区不得成为"权限撤销后搬运旧产物"的后门
 *
 * 生命周期: 宿主在 停用 / 卸载 / 覆盖升级 处调 [PluginWorkspace.clearPlugin];
 * 另有身份指纹兜底 (owner.json 与当前安装记录不符即整目录作废) 与 [PluginWorkspace.sweep]
 * 清扫进程被杀后的残留 (孤儿 blob / 孤儿 meta / *.tmp / 已卸载插件目录)。
 * **文档切换不清工作区** —— 工作区与文档无关, resetPluginRuntimeState 不该挂它。
 */
package com.reverie.paint.core.plugin

import android.util.Base64
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 单条上限 (解码后字节): 中间产物够用, 又不会让一次 put 把进程内存打穿 */
private const val WORKSPACE_MAX_ITEM_BYTES = 64L * 1024 * 1024

/** 每插件总量上限 */
private const val WORKSPACE_MAX_TOTAL_BYTES = 256L * 1024 * 1024

/** 每插件键数上限 (list 输出与目录扫描都有界) */
private const val WORKSPACE_MAX_KEYS = 512

/** key 长度上限 */
private const val WORKSPACE_KEY_MAX = 128

/** workspace.get 单次读取: 默认 64 KiB, 上限 1 MiB (与 net.result 同口径) */
private const val WORKSPACE_GET_DEFAULT_BYTES = 64 * 1024
private const val WORKSPACE_GET_MAX_BYTES = 1024 * 1024

/** base64 字符数上限: 64 MiB 编码后约 89.5M 字符, 留 8 字符余量; 先于解码拦超大输入 */
private const val WORKSPACE_MAX_BASE64_CHARS = WORKSPACE_MAX_ITEM_BYTES / 3 * 4 + 8

/** 分块解码块长 (必须是 4 的倍数, 否则会把一个 4 字符组劈开); 峰值 ≈ 4 MiB 字符串 + 3 MiB 字节 */
private const val WORKSPACE_DECODE_CHUNK_CHARS = 4 * 1024 * 1024

/** 作业文件流式拷贝缓冲 */
private const val WORKSPACE_COPY_BUFFER = 64 * 1024

/** meta / owner 文件大小上限 (宿主自己写的, 超限一律按损坏处理) */
private const val WORKSPACE_META_MAX_BYTES = 4096L

/** 残留清扫: 超过 1 小时未修改的孤儿文件/临时文件才回收 (保护在途写入) */
private const val WORKSPACE_STALE_MS = 60 * 60_000L
private const val WORKSPACE_SWEEP_INTERVAL_MS = 5 * 60_000L

private const val WORKSPACE_DIR = "plugin_workspace"
private const val WORKSPACE_OWNER_FILE = "owner.json"
private const val WORKSPACE_BLOB_SUFFIX = ".bin"
private const val WORKSPACE_META_SUFFIX = ".json"
private const val WORKSPACE_TMP_SUFFIX = ".tmp"

private val WORKSPACE_HEX = "0123456789abcdef".toCharArray()

/**
 * key 白名单校验; 返回 null 表示合法 (key **原样使用, 绝不改写**), 否则是拒绝原因。
 *
 * 允许 [A-Za-z0-9._/-]; 禁止: 空 / 超长 / 任何 ".." / 绝对路径 (首尾 '/') / 空段 /
 * "." 或 ".." 段 / 以 '.' 开头的段 (隐藏文件) / 以 '.' 结尾的段 (文件系统规范化歧义) /
 * 白名单外字符 (含反斜杠、控制字符、非 ASCII、Windows 盘符)。
 */
private fun workspaceKeyError(raw: String): String? {
    if (raw.isEmpty()) return "key required"
    if (raw.length > WORKSPACE_KEY_MAX) return "key too long (<= $WORKSPACE_KEY_MAX chars)"
    if (raw.contains("..")) return "key must not contain .."
    if (raw.startsWith("/") || raw.endsWith("/")) return "key must be relative without leading/trailing /"
    for (ch in raw) {
        val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
            ch == '.' || ch == '_' || ch == '-' || ch == '/'
        if (!ok) return "key contains an unsupported character"
    }
    for (seg in raw.split('/')) {
        if (seg.isEmpty()) return "key must not contain empty segments"
        if (seg == "." || seg == "..") return "key must not contain . or .. segments"
        if (seg.startsWith(".")) return "key must not contain hidden segments"
        if (seg.endsWith(".")) return "key segments must not end with ."
    }
    return null
}

/** 落盘文件名 = sha256(key) 的十六进制; key 本身永远不参与路径拼接 */
private fun workspaceStem(key: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
        val v = b.toInt() and 0xff
        sb.append(WORKSPACE_HEX[v ushr 4]).append(WORKSPACE_HEX[v and 0x0f])
    }
    return sb.toString()
}

private class WorkspaceMeta(val key: String, val createdAt: Long)

/** 读 meta; 缺失 / 超长 / 解析失败 / key 为空一律返回 null (调用方按"无此条目"处理) */
private fun readWorkspaceMeta(file: File): WorkspaceMeta? {
    return try {
        if (!file.isFile || file.length() > WORKSPACE_META_MAX_BYTES) return null
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val key = obj.optString("key", "")
        if (key.isEmpty()) return null
        WorkspaceMeta(key, obj.optLong("createdAt", 0L))
    } catch (_: Throwable) {
        null
    }
}

/** put 的字节来源: base64 文本 (分块解码) 或已落盘的作业文件 (流式拷贝, 不进内存) */
internal sealed class WorkspacePutSource {
    class Base64Text(val encoded: String) : WorkspacePutSource()
    class JobFile(val file: File, val size: Long, val label: String) : WorkspacePutSource()
}

/** 标准 base64 严格校验 (无换行/无 URL-safe 变体): 分块解码要求长度是 4 的倍数且 padding 只在末尾 */
private fun base64Error(encoded: String): String? {
    if (encoded.isEmpty()) return "data must be non-empty base64"
    if (encoded.length % 4 != 0) return "data must be padded base64 (length must be a multiple of 4)"
    var pad = 0
    for (i in encoded.indices) {
        val ch = encoded[i]
        val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '+' || ch == '/'
        if (ok) {
            if (pad > 0) return "data is not valid base64 (characters after padding)"
            continue
        }
        if (ch == '=') {
            if (i < encoded.length - 2) return "data is not valid base64 (padding in the middle)"
            pad++
            continue
        }
        return "data is not valid base64 (unexpected character)"
    }
    return null
}

/** 由编码长度推解码长度 (无需真解码, 供配额预检) */
private fun decodedSizeOf(encoded: String): Long {
    val pad = when {
        encoded.endsWith("==") -> 2
        encoded.endsWith("=") -> 1
        else -> 0
    }
    return (encoded.length / 4 * 3 - pad).toLong()
}

/** 数值参数: 缺省回落 [fallback]; 传了非数字一律返回 null (不做静默字符串转换) */
private fun workspaceNumber(ctx: PluginHostContext, name: String, fallback: Long): Long? {
    if (!ctx.args.has(name) || ctx.args.isNull(name)) return fallback
    return (ctx.args.opt(name) as? Number)?.toLong()
}

internal object PluginWorkspace {

    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    private val lastSweepAt = AtomicLong(0L)
    private val blobNameRegex = Regex("^[0-9a-f]{64}\\.bin$")
    private val metaNameRegex = Regex("^[0-9a-f]{64}\\.json$")

    private fun lockFor(pluginId: String): ReentrantLock {
        locks[pluginId]?.let { return it }
        val created = ReentrantLock()
        return locks.putIfAbsent(pluginId, created) ?: created
    }

    private fun pluginDir(vm: PaintViewModel, pluginId: String): File? {
        if (!PluginPathGuard.isValidPluginId(pluginId)) return null
        if (!vm.isAppContextReady()) return null
        return File(File(vm.appContext.filesDir, WORKSPACE_DIR), pluginId)
    }

    /** 本次调用对应的安装记录 (分发层已在主线程取好快照, 不必再往返) */
    fun pluginOf(ctx: PluginHostContext): InstalledPlugin? = ctx.snap.plugins.find { it.id == ctx.pluginId }

    /** 入口公共校验: 插件 id 合法 + 会话在 + 插件仍安装启用未损坏; 返回 null 表示放行 */
    fun guard(ctx: PluginHostContext): String? {
        if (!PluginPathGuard.isValidPluginId(ctx.pluginId)) return PluginHostBridge.error("invalid plugin id")
        if (!ctx.vm.isAppContextReady()) return PluginHostBridge.error("no active document session")
        val plugin = pluginOf(ctx) ?: return PluginHostBridge.error("unknown plugin")
        if (!plugin.enabled || plugin.isBroken) return PluginHostBridge.error("plugin disabled")
        sweep(ctx.vm)
        return null
    }

    /** 目录里的身份指纹是否与当前安装记录一致; 覆盖升级/重装后旧工作区一律视为不存在 */
    private fun ownerMatches(dir: File, plugin: InstalledPlugin): Boolean {
        val file = File(dir, WORKSPACE_OWNER_FILE)
        return try {
            if (!file.isFile || file.length() > WORKSPACE_META_MAX_BYTES) return false
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            obj.optString("version", "") == plugin.storedVersion &&
                obj.optLong("installedAt", -1L) == plugin.installedAt
        } catch (_: Throwable) {
            false
        }
    }

    /** 写路径: 指纹不符 (或读不到) 即整目录作废并重写指纹; 必须在命名空间锁内调用 */
    private fun resetIfOwnerChanged(dir: File, plugin: InstalledPlugin) {
        if (ownerMatches(dir, plugin)) return
        try {
            dir.listFiles()?.forEach { child ->
                if (child.name != WORKSPACE_OWNER_FILE) child.deleteRecursively()
            }
            val text = JSONObject()
                .put("version", plugin.storedVersion)
                .put("installedAt", plugin.installedAt)
                .toString()
            val tmp = File(dir, WORKSPACE_OWNER_FILE + WORKSPACE_TMP_SUFFIX)
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(File(dir, WORKSPACE_OWNER_FILE))) tmp.delete()
            PluginDiagnostics.log("workspace.ownerReset", "plugin" to plugin.id)
        } catch (_: Throwable) {
        }
    }

    /** 目录实际占用 (含尚无 meta 的孤儿 blob: 配额按真实落盘算, 不按插件视角算) */
    private fun usageOf(dir: File): Long {
        var total = 0L
        val files = dir.listFiles() ?: return 0L
        for (f in files) {
            if (f.isFile && blobNameRegex.matches(f.name)) total += f.length()
        }
        return total
    }

    private fun keyCountOf(dir: File): Int {
        var count = 0
        val files = dir.listFiles() ?: return 0
        for (f in files) {
            if (f.isFile && metaNameRegex.matches(f.name)) count++
        }
        return count
    }

    private fun sourceLabel(source: WorkspacePutSource): String = when (source) {
        is WorkspacePutSource.Base64Text -> "base64"
        is WorkspacePutSource.JobFile -> source.label
    }

    private fun writeMeta(meta: File, key: String, createdAt: Long): Boolean {
        val tmp = File(meta.parentFile, meta.name + WORKSPACE_TMP_SUFFIX)
        return try {
            val text = JSONObject().put("key", key).put("createdAt", createdAt).toString()
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (tmp.renameTo(meta)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (_: Throwable) {
            tmp.delete()
            false
        }
    }

    private fun writeBase64(out: FileOutputStream, encoded: String): Long {
        var written = 0L
        var i = 0
        while (i < encoded.length) {
            val end = minOf(i + WORKSPACE_DECODE_CHUNK_CHARS, encoded.length)
            val bytes = Base64.decode(encoded.substring(i, end), Base64.NO_WRAP)
            written += bytes.size
            if (written > WORKSPACE_MAX_ITEM_BYTES) throw IOException("workspace item too large")
            out.write(bytes)
            i = end
        }
        return written
    }

    /** 作业文件 → 临时文件 (64 KiB 缓冲流式拷贝, 字节不进内存) */
    private fun copyInto(out: FileOutputStream, src: File): Long {
        var written = 0L
        FileInputStream(src).use { input ->
            val buf = ByteArray(WORKSPACE_COPY_BUFFER)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                written += n
                if (written > WORKSPACE_MAX_ITEM_BYTES) throw IOException("workspace item too large")
                out.write(buf, 0, n)
            }
        }
        return written
    }

    private fun writeBlobTmp(tmp: File, source: WorkspacePutSource): Long =
        FileOutputStream(tmp).use { out ->
            val written = when (source) {
                is WorkspacePutSource.Base64Text -> writeBase64(out, source.encoded)
                is WorkspacePutSource.JobFile -> copyInto(out, source.file)
            }
            out.flush()
            out.fd.sync()
            written
        }

    /** 从 blob 读一段 (offset 越界返回空数组; 文件不可用返回 null) */
    private fun readRange(file: File, offset: Long, maxBytes: Int): ByteArray? {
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

    /**
     * 写入一个条目 (覆盖同 key)。配额先按推算字节数预检, 写入过程再硬卡一次; 任何失败都不留半截。
     *
     * 顺序: meta (临时文件 + rename) → blob (临时文件 + rename)。meta 只存 key + createdAt,
     * 体积永远取 blob 实测长度, 因此"先 meta 后 blob"不会产生不一致的读数。
     */
    fun put(vm: PaintViewModel, plugin: InstalledPlugin, key: String, source: WorkspacePutSource): String {
        val dir = pluginDir(vm, plugin.id) ?: return PluginHostBridge.error("no active document session")
        return lockFor(plugin.id).withLock {
            try {
                if (!dir.isDirectory && !dir.mkdirs()) {
                    return@withLock PluginHostBridge.error("workspace storage unavailable")
                }
                resetIfOwnerChanged(dir, plugin)
                val stem = workspaceStem(key)
                val blob = File(dir, stem + WORKSPACE_BLOB_SUFFIX)
                val meta = File(dir, stem + WORKSPACE_META_SUFFIX)
                val existing = readWorkspaceMeta(meta)
                if (existing != null && existing.key != key) {
                    return@withLock PluginHostBridge.error("workspace key collision")
                }
                val existingSize = if (blob.isFile) blob.length() else 0L
                val planned = when (source) {
                    is WorkspacePutSource.Base64Text -> decodedSizeOf(source.encoded)
                    is WorkspacePutSource.JobFile -> source.size
                }
                if (planned > WORKSPACE_MAX_ITEM_BYTES) {
                    return@withLock PluginHostBridge.error(
                        "workspace item too large: $planned > $WORKSPACE_MAX_ITEM_BYTES bytes",
                    )
                }
                val usage = usageOf(dir)
                if (usage - existingSize + planned > WORKSPACE_MAX_TOTAL_BYTES) {
                    PluginDiagnostics.log(
                        "workspace.quotaRejected",
                        "plugin" to plugin.id,
                        "planned" to planned,
                        "usage" to usage,
                    )
                    return@withLock PluginHostBridge.error(
                        "workspace quota exceeded: $usage + $planned > $WORKSPACE_MAX_TOTAL_BYTES bytes",
                    )
                }
                if (existing == null && keyCountOf(dir) >= WORKSPACE_MAX_KEYS) {
                    return@withLock PluginHostBridge.error(
                        "too many workspace keys (max $WORKSPACE_MAX_KEYS)",
                    )
                }
                val createdAt = existing?.createdAt ?: System.currentTimeMillis()
                if (!writeMeta(meta, key, createdAt)) {
                    return@withLock PluginHostBridge.error("workspace write failed (metadata)")
                }
                val tmp = File(dir, stem + WORKSPACE_BLOB_SUFFIX + WORKSPACE_TMP_SUFFIX)
                val written = try {
                    writeBlobTmp(tmp, source)
                } catch (t: Throwable) {
                    tmp.delete()
                    if (existing == null) meta.delete()
                    return@withLock PluginHostBridge.error("workspace write failed: ${t.javaClass.simpleName}")
                }
                if (written != planned) {
                    tmp.delete()
                    if (existing == null) meta.delete()
                    return@withLock PluginHostBridge.error("workspace write failed (size mismatch)")
                }
                if (!tmp.renameTo(blob)) {
                    tmp.delete()
                    if (existing == null) meta.delete()
                    return@withLock PluginHostBridge.error("workspace write failed (rename)")
                }
                PluginDiagnostics.log(
                    "workspace.put",
                    "plugin" to plugin.id,
                    "bytes" to written,
                    "src" to sourceLabel(source),
                )
                PluginHostBridge.ok(JSONObject().put("key", key).put("sizeBytes", written))
            } catch (t: Throwable) {
                PluginHostBridge.error("workspace error: ${t.javaClass.simpleName}")
            }
        }
    }

    /** 分段读取; offset 必须落在 [0, totalBytes] 内 (越界报错, 不静默回落) */
    fun get(
        vm: PaintViewModel,
        plugin: InstalledPlugin,
        key: String,
        offset: Long,
        maxBytes: Int,
    ): String {
        val dir = pluginDir(vm, plugin.id) ?: return PluginHostBridge.error("no active document session")
        if (!ownerMatches(dir, plugin)) return PluginHostBridge.error("workspace key not found")
        val stem = workspaceStem(key)
        val meta = readWorkspaceMeta(File(dir, stem + WORKSPACE_META_SUFFIX))
        if (meta == null || meta.key != key) return PluginHostBridge.error("workspace key not found")
        val blob = File(dir, stem + WORKSPACE_BLOB_SUFFIX)
        if (!blob.isFile) return PluginHostBridge.error("workspace key not found")
        val total = blob.length()
        if (offset < 0L || offset > total) {
            return PluginHostBridge.error("offset out of range (item has $total bytes)")
        }
        val data = readRange(blob, offset, maxBytes)
            ?: return PluginHostBridge.error("workspace read failed")
        val next = offset + data.size
        return PluginHostBridge.ok(
            JSONObject()
                .put("key", key)
                .put("data", Base64.encodeToString(data, Base64.NO_WRAP))
                .put("nextOffset", next)
                .put("eof", next >= total)
                .put("totalBytes", total),
        )
    }

    /** 列本插件自己的条目 + 当前用量与配额 (插件据此自己算还能放多少) */
    fun list(vm: PaintViewModel, plugin: InstalledPlugin): String {
        val dir = pluginDir(vm, plugin.id) ?: return PluginHostBridge.error("no active document session")
        val owned = ownerMatches(dir, plugin)
        val items = JSONArray()
        if (owned) {
            val rows = ArrayList<Triple<String, Long, Long>>()
            val files = dir.listFiles() ?: emptyArray<File>()
            for (f in files) {
                if (!f.isFile || !metaNameRegex.matches(f.name)) continue
                val meta = readWorkspaceMeta(f) ?: continue
                val blob = File(dir, f.name.removeSuffix(WORKSPACE_META_SUFFIX) + WORKSPACE_BLOB_SUFFIX)
                if (!blob.isFile) continue
                rows.add(Triple(meta.key, blob.length(), meta.createdAt))
            }
            rows.sortBy { it.first }
            for ((itemKey, size, createdAt) in rows) {
                items.put(
                    JSONObject()
                        .put("key", itemKey)
                        .put("sizeBytes", size)
                        .put("createdAt", createdAt),
                )
            }
        }
        val usage = if (owned) usageOf(dir) else 0L
        return PluginHostBridge.ok(
            JSONObject()
                .put("items", items)
                .put("totalBytes", usage)
                .put("quotaBytes", WORKSPACE_MAX_TOTAL_BYTES)
                .put("maxItemBytes", WORKSPACE_MAX_ITEM_BYTES),
        )
    }

    /** 删除一个条目; 不存在返回 removed=false (不是错误)。先删 meta 再删 blob, 崩溃后只剩孤儿 blob */
    fun delete(vm: PaintViewModel, plugin: InstalledPlugin, key: String): String {
        val dir = pluginDir(vm, plugin.id) ?: return PluginHostBridge.error("no active document session")
        return lockFor(plugin.id).withLock {
            try {
                if (!ownerMatches(dir, plugin)) {
                    return@withLock PluginHostBridge.ok(JSONObject().put("removed", false))
                }
                val stem = workspaceStem(key)
                val meta = File(dir, stem + WORKSPACE_META_SUFFIX)
                val blob = File(dir, stem + WORKSPACE_BLOB_SUFFIX)
                val parsed = readWorkspaceMeta(meta)
                if (parsed != null && parsed.key != key) {
                    return@withLock PluginHostBridge.ok(JSONObject().put("removed", false))
                }
                val existed = meta.isFile || blob.isFile
                meta.delete()
                blob.delete()
                if (existed) PluginDiagnostics.log("workspace.delete", "plugin" to plugin.id)
                PluginHostBridge.ok(JSONObject().put("removed", existed))
            } catch (t: Throwable) {
                PluginHostBridge.error("workspace error: ${t.javaClass.simpleName}")
            }
        }
    }

    /**
     * 宿主生命周期挂接点: 插件停用 / 卸载 / 覆盖升级时清空它的工作区。
     *
     * 主线程安全: 整段"取锁 + 删目录"挪到后台回收线程 (runIoCleanup), 取消路径不做主线程 IO,
     * 也不会和在途 put 抢锁把主线程卡住。
     */
    fun clearPlugin(vm: PaintViewModel, pluginId: String, reason: String) {
        if (!PluginPathGuard.isValidPluginId(pluginId)) return
        if (!vm.isAppContextReady()) return
        val dir = File(File(vm.appContext.filesDir, WORKSPACE_DIR), pluginId)
        runIoCleanup {
            lockFor(pluginId).withLock {
                try {
                    dir.deleteRecursively()
                } catch (_: Throwable) {
                }
            }
        }
        PluginDiagnostics.log("workspace.clearPlugin", "plugin" to pluginId, "reason" to reason)
    }

    /**
     * 惰性清扫 (5 分钟一次, 永远异步): 回收进程被杀后的残留 ——
     * 已卸载/非法插件目录、孤儿 blob、孤儿 meta、*.tmp 与其它足够旧的未知文件。
     *
     * 孤儿一律要求"超过 1 小时未修改"才回收: 在途 put 会短暂产生"有 meta 无 blob"。
     */
    fun sweep(vm: PaintViewModel) {
        val now = System.currentTimeMillis()
        val last = lastSweepAt.get()
        if (now - last < WORKSPACE_SWEEP_INTERVAL_MS) return
        if (!lastSweepAt.compareAndSet(last, now)) return
        if (!vm.isAppContextReady()) return
        val root = try {
            File(vm.appContext.filesDir, WORKSPACE_DIR)
        } catch (_: Throwable) {
            return
        }
        val installed = runOnMain(vm) { vm.installedPlugins.map { it.id }.toSet() } ?: return
        val task = Runnable {
            try {
                val children = root.listFiles() ?: emptyArray<File>()
                var removed = 0
                for (child in children) {
                    if (!child.isDirectory) {
                        if (now - child.lastModified() > WORKSPACE_STALE_MS && child.delete()) removed++
                        continue
                    }
                    val pluginId = child.name
                    if (!PluginPathGuard.isValidPluginId(pluginId) || pluginId !in installed) {
                        // 已卸载/非法目录: 与在途写入互斥后整目录回收
                        lockFor(pluginId).withLock { if (child.deleteRecursively()) removed++ }
                        continue
                    }
                    removed += lockFor(pluginId).withLock { sweepDir(child, now) }
                }
                if (removed > 0) PluginDiagnostics.log("workspace.diskSweep", "removed" to removed)
            } catch (_: Throwable) {
            }
        }
        try {
            NetExecutors.cleanup.execute(task)
        } catch (_: Throwable) {
        }
    }

    private fun sweepDir(dir: File, now: Long): Int {
        var removed = 0
        val files = dir.listFiles() ?: return 0
        for (f in files) {
            val name = f.name
            if (name == WORKSPACE_OWNER_FILE) continue
            val isTmp = name.endsWith(WORKSPACE_TMP_SUFFIX)
            val isBlob = blobNameRegex.matches(name)
            val isMeta = metaNameRegex.matches(name)
            if (!isTmp && !isBlob && !isMeta) {
                if (now - f.lastModified() > WORKSPACE_STALE_MS && f.deleteRecursively()) removed++
                continue
            }
            if (isTmp) {
                if (now - f.lastModified() > WORKSPACE_STALE_MS && f.delete()) removed++
                continue
            }
            val counterpart = if (isBlob) {
                File(dir, name.removeSuffix(WORKSPACE_BLOB_SUFFIX) + WORKSPACE_META_SUFFIX)
            } else {
                File(dir, name.removeSuffix(WORKSPACE_META_SUFFIX) + WORKSPACE_BLOB_SUFFIX)
            }
            if (!counterpart.isFile && now - f.lastModified() > WORKSPACE_STALE_MS && f.delete()) removed++
        }
        return removed
    }
}

/**
 * put 的作业来源解析: 只能取本插件自己的作业, 且必须已完成、未被截断, 源权限仍然在授权集里。
 *
 * 返回 (source, null) 或 (null, 拒绝原因)。
 */
private fun workspaceJobSource(ctx: PluginHostContext, jobId: String): Pair<WorkspacePutSource?, String?> {
    val net = NetJobRegistry.find(jobId, ctx.pluginId)
    if (net != null) {
        if (PluginPermission.NETWORK !in ctx.granted) {
            return null to "source job requires the network permission"
        }
        if (net.state != "done") return null to "job is not finished (state=${net.state})"
        // 响应体被 maxBytes 截断过: 静默存一份残缺产物比报错更糟
        if (net.truncated) return null to "job body was truncated at maxBytes; nothing was stored"
        val file = net.file
        if (!file.isFile) return null to "job body is no longer available"
        val size = file.length()
        if (size <= 0L) return null to "job body is empty"
        return WorkspacePutSource.JobFile(file, size, "net") to null
    }
    val model = ModelJobRegistry.find(jobId, ctx.pluginId)
    if (model != null) {
        if (PluginPermission.MODEL_INFER !in ctx.granted) {
            return null to "source job requires the model_infer permission"
        }
        if (model.state != ModelJobRegistry.STATE_DONE) {
            return null to "job is not finished (state=${model.state})"
        }
        val file = model.file
        if (!file.isFile) return null to "inference result is no longer available"
        val size = file.length()
        if (size <= 0L) return null to "inference result is empty"
        return WorkspacePutSource.JobFile(file, size, "model") to null
    }
    return null to "unknown job"
}

private fun workspacePut(ctx: PluginHostContext): String {
    PluginWorkspace.guard(ctx)?.let { return it }
    val plugin = PluginWorkspace.pluginOf(ctx) ?: return PluginHostBridge.error("unknown plugin")
    val key = ctx.args.opt("key") as? String ?: ""
    workspaceKeyError(key)?.let { return PluginHostBridge.error(it) }
    val hasData = ctx.args.has("data") && !ctx.args.isNull("data")
    val hasJob = ctx.args.has("jobId") && !ctx.args.isNull("jobId")
    if (hasData == hasJob) return PluginHostBridge.error("exactly one of data / jobId is required")
    if (hasData) {
        val encoded = ctx.args.opt("data") as? String
            ?: return PluginHostBridge.error("data must be a base64 string")
        base64Error(encoded)?.let { return PluginHostBridge.error(it) }
        if (encoded.length.toLong() > WORKSPACE_MAX_BASE64_CHARS) {
            return PluginHostBridge.error("workspace item too large (max $WORKSPACE_MAX_ITEM_BYTES bytes)")
        }
        return PluginWorkspace.put(ctx.vm, plugin, key, WorkspacePutSource.Base64Text(encoded))
    }
    val jobId = (ctx.args.opt("jobId") as? String)?.trim().orEmpty()
    if (jobId.isEmpty()) return PluginHostBridge.error("jobId required")
    val (source, reason) = workspaceJobSource(ctx, jobId)
    if (source == null) return PluginHostBridge.error(reason ?: "unknown job")
    return PluginWorkspace.put(ctx.vm, plugin, key, source)
}

private fun workspaceGet(ctx: PluginHostContext): String {
    PluginWorkspace.guard(ctx)?.let { return it }
    val plugin = PluginWorkspace.pluginOf(ctx) ?: return PluginHostBridge.error("unknown plugin")
    val key = ctx.args.opt("key") as? String ?: ""
    workspaceKeyError(key)?.let { return PluginHostBridge.error(it) }
    val offset = workspaceNumber(ctx, "offset", 0L)
        ?: return PluginHostBridge.error("offset must be a number")
    if (offset < 0L) return PluginHostBridge.error("offset must be >= 0")
    val maxBytes = workspaceNumber(ctx, "maxBytes", WORKSPACE_GET_DEFAULT_BYTES.toLong())
        ?: return PluginHostBridge.error("maxBytes must be a number")
    if (maxBytes < 1L || maxBytes > WORKSPACE_GET_MAX_BYTES.toLong()) {
        return PluginHostBridge.error("maxBytes must be 1..$WORKSPACE_GET_MAX_BYTES")
    }
    return PluginWorkspace.get(ctx.vm, plugin, key, offset, maxBytes.toInt())
}

private fun workspaceList(ctx: PluginHostContext): String {
    PluginWorkspace.guard(ctx)?.let { return it }
    val plugin = PluginWorkspace.pluginOf(ctx) ?: return PluginHostBridge.error("unknown plugin")
    return PluginWorkspace.list(ctx.vm, plugin)
}

private fun workspaceDelete(ctx: PluginHostContext): String {
    PluginWorkspace.guard(ctx)?.let { return it }
    val plugin = PluginWorkspace.pluginOf(ctx) ?: return PluginHostBridge.error("unknown plugin")
    val key = ctx.args.opt("key") as? String ?: ""
    workspaceKeyError(key)?.let { return PluginHostBridge.error(it) }
    return PluginWorkspace.delete(ctx.vm, plugin, key)
}

internal val pluginWorkspaceMethods: Map<String, PluginHostHandler> = mapOf(

    // 写一个条目 (覆盖同 key): data 走分块 base64 解码, jobId 走作业文件流式拷贝
    "workspace.put" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.WORKSPACE)) return@to ctx.denied(PluginPermission.WORKSPACE)
        if (isMainThread()) return@to PluginHostBridge.error("workspace.put must be called off the main thread")
        workspacePut(ctx)
    },

    // 分段读回 (单次 ≤ 1 MiB): 大块字节靠 offset 轮询, 不必一次塞进脚本堆
    "workspace.get" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.WORKSPACE)) return@to ctx.denied(PluginPermission.WORKSPACE)
        if (isMainThread()) return@to PluginHostBridge.error("workspace.get must be called off the main thread")
        workspaceGet(ctx)
    },

    // 列本插件自己的条目 + 当前用量与配额
    "workspace.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.WORKSPACE)) return@to ctx.denied(PluginPermission.WORKSPACE)
        if (isMainThread()) return@to PluginHostBridge.error("workspace.list must be called off the main thread")
        workspaceList(ctx)
    },

    // 删一个条目 (不存在返回 removed=false)
    "workspace.delete" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.WORKSPACE)) return@to ctx.denied(PluginPermission.WORKSPACE)
        if (isMainThread()) return@to PluginHostBridge.error("workspace.delete must be called off the main thread")
        workspaceDelete(ctx)
    },
)
