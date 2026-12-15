/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginRepository.kt - .revplugin 安装/安全解压/扫描/启停持久化/卸载
 *
 * 落盘布局: filesDir/plugins/<pluginId>/ (manifest.json + 包内文件)
 * 注册表: prefs "plugin_registry" JSON {id:{enabled,granted[],installedAt,version}}
 * 参数值: prefs "plugin_params_<id>" (PluginParamValueCodec 线格式)
 *
 * 安全边界: 条目数/单条目/总大小/压缩比四重预算 + PluginPathGuard 相对路径校验
 * + canonicalPath 前缀复核, 彻底杜绝 Zip Slip 与压缩炸弹; 全程不执行包内任何代码
 */
package com.reverie.paint.core.plugin

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.reverie.paint.model.plugin.PluginAuthSnapshot
import com.reverie.paint.model.plugin.PluginManifest
import com.reverie.paint.core.PLUGIN_SETTINGS_KEY_PREFIX
import com.reverie.paint.core.clearPersistedPanelIconsForPlugin
import com.reverie.paint.model.plugin.PluginManifestErrorCode
import com.reverie.paint.model.plugin.PluginManifestResult
import com.reverie.paint.model.plugin.PluginPackageLimits
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamSchemaResult
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginParamValueCodec
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.resolvePluginUpgradeAuth
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 已安装插件记录 (manifest 解析失败时 manifest=null, UI 显示为损坏并提供卸载)
 */
data class InstalledPlugin(
    val id: String,
    val manifest: PluginManifest?,
    val dir: File,
    val enabled: Boolean,
    val granted: Set<PluginPermission>,
    val installedAt: Long,
    val storedVersion: String,
    val loadError: PluginManifestErrorCode?,
) {
    val isBroken: Boolean get() = manifest == null
    val displayName: String get() = manifest?.name ?: id
    val needsPermissionConfirm: Boolean
        get() = manifest != null && manifest.highRiskPermissions.any { it !in granted }
}

enum class PluginInstallErrorCode {
    IO_ERROR,
    NOT_ZIP,
    PACKAGE_TOO_LARGE,
    TOO_MANY_ENTRIES,
    UNSAFE_PATH,
    COMPRESSION_BOMB,
    DUPLICATE_ENTRY,
    MISSING_MANIFEST,
    MANIFEST_INVALID,
    INCOMPATIBLE_VERSION,
    MISSING_ENTRY_FILE,
    PARAMS_INVALID,
    INSTALL_FAILED,
}

sealed class PluginInstallResult {
    data class Success(val plugin: InstalledPlugin, val needsPermissionConfirm: Boolean) : PluginInstallResult()
    data class Failure(val code: PluginInstallErrorCode, val detail: String? = null) : PluginInstallResult()
}

object PluginRepository {

    private const val REGISTRY_KEY = "plugin_registry"
    private const val PARAMS_KEY_PREFIX = "plugin_params_"
    private const val STORE_KEY_PREFIX = "plugin_store_"
    private const val PINNED_PLUGIN_ENTRIES_KEY = "pinned_plugin_entries"
    private const val PLUGIN_PANEL_POS_KEY = "plugin_panel_positions"
    private const val PLUGIN_PANEL_COLLAPSED_KEY = "plugin_panel_collapsed"
    private const val PLUGINS_DIR = "plugins"
    private const val STAGING_PREFIX = ".staging-"
    private const val OLD_PREFIX = ".old-"
    private const val IMPORT_TEMP_PREFIX = "plugin-import-"

    private val lock = Any()

    fun pluginsDir(context: Context): File = File(context.filesDir, PLUGINS_DIR)

    // ---------------------------------------------------------------- 安装

    /**
     * 从 SAF Uri 安装 .revplugin (阻塞 IO, 调用方负责 Dispatchers.IO)
     *
     * 同 id 已存在时执行覆盖升级: 权限集不变则保留启停与授权, 变化则强制停用待重新确认
     */
    fun install(
        context: Context,
        prefs: SharedPreferences,
        uri: Uri,
        appVersion: String,
    ): PluginInstallResult {
        val temp = File(context.cacheDir, "plugin-import-${System.nanoTime()}.revplugin")
        try {
            // 1. 拷贝到临时文件 (带总大小上限)
            val copied = try {
                context.contentResolver.openInputStream(uri)?.use { input -> copyWithCap(input, temp) }
                    ?: return fail(PluginInstallErrorCode.IO_ERROR, "openInputStream")
            } catch (e: Exception) {
                PluginDiagnostics.log("install.ioError", "msg" to e.message)
                return fail(PluginInstallErrorCode.IO_ERROR, e.javaClass.simpleName)
            }
            if (!copied) return fail(PluginInstallErrorCode.PACKAGE_TOO_LARGE)
            return installFromFile(context, prefs, temp, appVersion)
        } finally {
            temp.delete()
        }
    }

    /**
     * 从本地 .revplugin 压缩包安装/升级 (阻塞 IO, 调用方负责 Dispatchers.IO 与临时文件清理)
     *
     * [preconfirmedPermissions]: 来自插件市场安装前弹窗的已确认权限集; 若实际包内权限
     * 完全被其覆盖则直接授权并启用, 一旦包内出现未确认的高危权限仍强制走二次授权弹窗
     */
    fun installFromFile(
        context: Context,
        prefs: SharedPreferences,
        archiveFile: File,
        appVersion: String,
        preconfirmedPermissions: Set<PluginPermission>? = null,
    ): PluginInstallResult {
        // 校验 + 解压到 staging
        val pluginsRoot = pluginsDir(context).also { it.mkdirs() }
        val staging = File(pluginsRoot, STAGING_PREFIX + System.nanoTime())
        val parsed = try {
            extractAndValidate(archiveFile, staging, appVersion)
        } catch (e: InstallAbort) {
            staging.deleteRecursively()
            return fail(e.code, e.detail)
        } catch (e: Exception) {
            staging.deleteRecursively()
            PluginDiagnostics.log("install.error", "msg" to e.message)
            return fail(PluginInstallErrorCode.NOT_ZIP, e.javaClass.simpleName)
        }
        val (manifest, schema) = parsed

        // 原子换入正式目录
        val finalDir = File(pluginsRoot, manifest.id)
        val oldDir = if (finalDir.exists()) finalDir else null
        val backup = File(pluginsRoot, ".old-" + manifest.id + "-" + System.nanoTime())
        try {
            if (oldDir != null && !oldDir.renameTo(backup)) {
                staging.deleteRecursively()
                return fail(PluginInstallErrorCode.INSTALL_FAILED, "renameOld")
            }
            if (!staging.renameTo(finalDir)) {
                backup.renameTo(finalDir)
                staging.deleteRecursively()
                return fail(PluginInstallErrorCode.INSTALL_FAILED, "renameStaging")
            }
            backup.deleteRecursively()
        } catch (e: Exception) {
            staging.deleteRecursively()
            if (backup.exists()) backup.renameTo(finalDir)
            return fail(PluginInstallErrorCode.INSTALL_FAILED, e.javaClass.simpleName)
        }

        // 注册表落盘 (权限变化 → 停用待确认; 市场预确认覆盖实际包权限则直接启用)
        val plugin = synchronized(lock) {
            val registry = readRegistry(prefs)
            val old = registry.optJSONObject(manifest.id)
            val preconfirmed = preconfirmedPermissions != null &&
                manifest.permissions.all { it in preconfirmedPermissions }
            val granted: Set<PluginPermission>
            val enabled: Boolean
            if (preconfirmed) {
                granted = manifest.permissions
                enabled = true
            } else {
                val auth = resolvePluginUpgradeAuth(
                    oldEntry = old?.let { prev ->
                        PluginAuthSnapshot(
                            declared = prev.optJSONArray("permissions")?.let { arr ->
                                (0 until arr.length())
                                    .mapNotNull { PluginPermission.fromWire(arr.optString(it)) }
                                    .toSet()
                            } ?: emptySet(),
                            granted = parseGranted(prev),
                            enabled = prev.optBoolean("enabled", false),
                        )
                    },
                    newPermissions = manifest.permissions,
                )
                granted = auth.granted
                enabled = auth.enabled
            }
            val entry = JSONObject()
                .put("enabled", enabled)
                .put("granted", JSONArray(granted.map { it.wireName }))
                .put("permissions", JSONArray(manifest.permissions.map { it.wireName }))
                .put("installedAt", old?.optLong("installedAt") ?: System.currentTimeMillis())
                .put("version", manifest.version)
            registry.put(manifest.id, entry)
            prefs.edit().putString(REGISTRY_KEY, registry.toString()).apply()
            InstalledPlugin(
                id = manifest.id,
                manifest = manifest,
                dir = finalDir,
                enabled = enabled,
                granted = granted,
                installedAt = entry.optLong("installedAt"),
                storedVersion = manifest.version,
                loadError = null,
            )
        }
        // 升级后参数 schema 可能变化, 旧参数值按新 schema 规范化在读取时进行
        PluginDiagnostics.log(
            "install.ok", "id" to manifest.id, "version" to manifest.version,
            "type" to manifest.type.wireName, "enabled" to plugin.enabled,
            "schemaParams" to schema.params.size,
        )
        return PluginInstallResult.Success(plugin, plugin.needsPermissionConfirm)
    }

    private class InstallAbort(val code: PluginInstallErrorCode, val detail: String? = null) : Exception()

    private fun fail(code: PluginInstallErrorCode, detail: String? = null): PluginInstallResult {
        PluginDiagnostics.log("install.fail", "code" to code.name, "detail" to detail)
        return PluginInstallResult.Failure(code, detail)
    }

    /** 校验 ZipFile 全部条目并解压到 staging, 返回 (manifest, paramsSchema) */
    private fun extractAndValidate(
        zipFile: File,
        staging: File,
        appVersion: String,
    ): Pair<PluginManifest, PluginParamSchema> {
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().toList()
            if (entries.size > PluginPackageLimits.MAX_ENTRIES) {
                throw InstallAbort(PluginInstallErrorCode.TOO_MANY_ENTRIES, entries.size.toString())
            }
            val seen = HashSet<String>()
            var total = 0L
            for (e in entries) {
                val rawName = e.name
                val name = if (e.isDirectory) rawName.trimEnd('/') else rawName
                if (!PluginPathGuard.isSafeRelativePath(name)) {
                    throw InstallAbort(PluginInstallErrorCode.UNSAFE_PATH, rawName)
                }
                if (!seen.add(name)) {
                    throw InstallAbort(PluginInstallErrorCode.DUPLICATE_ENTRY, name)
                }
                if (!e.isDirectory) {
                    if (e.size > PluginPackageLimits.MAX_ENTRY_BYTES) {
                        throw InstallAbort(PluginInstallErrorCode.PACKAGE_TOO_LARGE, name)
                    }
                    total += e.size
                    if (total > PluginPackageLimits.MAX_TOTAL_BYTES) {
                        throw InstallAbort(PluginInstallErrorCode.PACKAGE_TOO_LARGE, "total")
                    }
                    if (e.compressedSize > 0 && e.size / e.compressedSize > PluginPackageLimits.MAX_COMPRESSION_RATIO) {
                        throw InstallAbort(PluginInstallErrorCode.COMPRESSION_BOMB, name)
                    }
                }
            }

            val manifestEntry = zip.getEntry("manifest.json")
                ?: throw InstallAbort(PluginInstallErrorCode.MISSING_MANIFEST)
            if (manifestEntry.size > PluginPackageLimits.MAX_JSON_BYTES) {
                throw InstallAbort(PluginInstallErrorCode.PACKAGE_TOO_LARGE, "manifest.json")
            }
            val manifestBytes = readZipEntryBytesCapped(zip, manifestEntry, PluginPackageLimits.MAX_JSON_BYTES)
                ?: throw InstallAbort(PluginInstallErrorCode.PACKAGE_TOO_LARGE, "manifest.json")
            val manifestText = manifestBytes.toString(Charsets.UTF_8)
            val manifest = when (val r = PluginManifest.parse(manifestText)) {
                is PluginManifestResult.Ok -> r.manifest
                is PluginManifestResult.Err ->
                    throw InstallAbort(PluginInstallErrorCode.MANIFEST_INVALID, r.code.name + (r.detail?.let { ":$it" } ?: ""))
            }
            if (!manifest.isCompatibleWith(appVersion)) {
                val range = manifest.maxAppVersion?.let { "${manifest.minAppVersion}..$it" } ?: manifest.minAppVersion
                throw InstallAbort(PluginInstallErrorCode.INCOMPATIBLE_VERSION, range)
            }
            // manifest 声明的所有路径必须真实存在于包内
            val declared = listOfNotNull(
                manifest.shaderPath, manifest.scriptPath, manifest.wasmPath,
                manifest.paramsPath, manifest.iconPath, manifest.palettePath,
                manifest.gradientPath, manifest.patternPath, manifest.readmePath,
            ) + manifest.i18n.values + manifest.brushes +
                manifest.tools.mapNotNull { it.iconPath } +
                manifest.tools.mapNotNull { it.paramsPath } +
                manifest.panels.mapNotNull { it.iconPath } +
                manifest.panels.mapNotNull { it.paramsPath } +
                manifest.panels.mapNotNull { it.htmlPath } +
                manifest.dialogs.mapNotNull { it.iconPath } +
                manifest.dialogs.mapNotNull { it.paramsPath } +
                manifest.dialogs.mapNotNull { it.htmlPath }
            for (path in declared) {
                val entry = zip.getEntry(path)
                if (entry == null || entry.isDirectory) {
                    throw InstallAbort(PluginInstallErrorCode.MISSING_ENTRY_FILE, path)
                }
            }
            val schema = if (manifest.paramsPath != null) {
                validateParamsEntry(zip, manifest.paramsPath)
            } else {
                PluginParamSchema.EMPTY
            }
            val extraParamsPaths = (
                manifest.tools.mapNotNull { it.paramsPath } +
                    manifest.panels.mapNotNull { it.paramsPath } +
                    manifest.dialogs.mapNotNull { it.paramsPath }
                ).distinct()
            for (path in extraParamsPaths) {
                if (path != manifest.paramsPath) {
                    validateParamsEntry(zip, path)
                }
            }

            // 解压 (canonicalPath 前缀复核 = Zip Slip 第二道防线)
            staging.mkdirs()
            val stagingCanonical = staging.canonicalPath
            // 预算按**实际写出字节**记账: 中央目录声明的 size/compressedSize 可伪造 (声明 0 即绕过总量与膨胀比)
            var actualTotal = 0L
            for (e in entries) {
                val name = if (e.isDirectory) e.name.trimEnd('/') else e.name
                val target = File(staging, name)
                if (!target.canonicalPath.startsWith("$stagingCanonical${File.separator}")) {
                    throw InstallAbort(PluginInstallErrorCode.UNSAFE_PATH, e.name)
                }
                if (e.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    val remaining = PluginPackageLimits.MAX_TOTAL_BYTES - actualTotal
                    val written = zip.getInputStream(e).use { input ->
                        target.outputStream().use { out ->
                            copyWithBudget(input, out, PluginPackageLimits.MAX_ENTRY_BYTES, remaining)
                        }
                    }
                    if (written < 0L) {
                        throw InstallAbort(PluginInstallErrorCode.PACKAGE_TOO_LARGE, name)
                    }
                    if (e.compressedSize > 0 &&
                        written > e.compressedSize * PluginPackageLimits.MAX_COMPRESSION_RATIO
                    ) {
                        throw InstallAbort(PluginInstallErrorCode.COMPRESSION_BOMB, name)
                    }
                    actualTotal += written
                }
            }
            return manifest to schema
        }
    }

    private fun validateParamsEntry(zip: ZipFile, path: String): PluginParamSchema {
        val paramsEntry = zip.getEntry(path)
            ?: throw InstallAbort(PluginInstallErrorCode.MISSING_ENTRY_FILE, path)
        if (paramsEntry.size > PluginPackageLimits.MAX_JSON_BYTES) {
            throw InstallAbort(PluginInstallErrorCode.PACKAGE_TOO_LARGE, path)
        }
        val bytes = readZipEntryBytesCapped(zip, paramsEntry, PluginPackageLimits.MAX_JSON_BYTES)
            ?: throw InstallAbort(PluginInstallErrorCode.PACKAGE_TOO_LARGE, path)
        val text = bytes.toString(Charsets.UTF_8)
        return when (val r = PluginParamSchema.parse(text)) {
            is PluginParamSchemaResult.Ok -> r.schema
            is PluginParamSchemaResult.Err ->
                throw InstallAbort(
                    PluginInstallErrorCode.PARAMS_INVALID,
                    "$path:${r.code.name}" + (r.detail?.let { ":$it" } ?: ""),
                )
        }
    }

    /** 按实际流字节上限读取单个 Zip 条目 (防止中央目录伪造 size=0 绕过上限) */
    private fun readZipEntryBytesCapped(zip: ZipFile, entry: ZipEntry, cap: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val ok = zip.getInputStream(entry).use { input -> copyWithCap(input, out, cap) }
        return if (ok) out.toByteArray() else null
    }

    private fun copyWithCap(input: InputStream, target: File): Boolean {
        target.outputStream().use { out ->
            return copyWithCap(input, out, PluginPackageLimits.MAX_TOTAL_BYTES)
        }
    }

    private fun copyWithCap(input: InputStream, out: java.io.OutputStream, cap: Long): Boolean {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > cap) return false
            out.write(buf, 0, n)
        }
        return true
    }

    /**
     * 解压单条目并同时受单条目上限与剩余总量预算约束
     *
     * @return 实际写出字节数; 任一预算超限返回 -1 (已写出的部分由调用方随 staging 一起丢弃)
     */
    private fun copyWithBudget(
        input: InputStream,
        out: java.io.OutputStream,
        entryCap: Long,
        totalRemaining: Long,
    ): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > entryCap || total > totalRemaining) return -1L
            out.write(buf, 0, n)
        }
        return total
    }

    // ---------------------------------------------------------------- 扫描

    /**
     * 扫描已安装插件 (阻塞 IO); 顺带清理超过 1 小时的残留 staging / 备份目录与导入临时包,
     * 并剔除目录已不存在的注册表条目 (否则同 id 重装会命中"权限未变"分支继承旧授权)
     */
    fun scan(context: Context, prefs: SharedPreferences): List<InstalledPlugin> {
        val root = pluginsDir(context)
        if (!root.isDirectory) return emptyList()
        val now = System.currentTimeMillis()
        root.listFiles()?.forEach { f ->
            val stale = f.isDirectory && now - f.lastModified() > 3600_000L
            if (stale && (f.name.startsWith(STAGING_PREFIX) || f.name.startsWith(OLD_PREFIX))) {
                f.deleteRecursively()
            }
        }
        // 导入临时包只靠 finally 删除, 进程被杀会永久残留 (单包可达 64MB)
        context.cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith(IMPORT_TEMP_PREFIX) && now - f.lastModified() > 3600_000L) {
                f.delete()
            }
        }
        val registry = synchronized(lock) { readRegistry(prefs) }
        val result = ArrayList<InstalledPlugin>()
        val dirIds = HashSet<String>()
        root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }?.forEach { dir ->
            dirIds.add(dir.name)
            val manifestFile = File(dir, "manifest.json")
            var manifest: PluginManifest? = null
            var loadError: PluginManifestErrorCode? = null
            if (manifestFile.isFile && manifestFile.length() <= PluginPackageLimits.MAX_JSON_BYTES) {
                when (val r = PluginManifest.parse(manifestFile.readText())) {
                    is PluginManifestResult.Ok -> manifest = r.manifest
                    is PluginManifestResult.Err -> loadError = r.code
                }
            } else {
                loadError = PluginManifestErrorCode.MISSING_FIELD
            }
            // 目录名必须与 manifest id 一致, 防止注册表错位
            val id = manifest?.id ?: dir.name
            if (manifest != null && manifest.id != dir.name) {
                result.add(
                    InstalledPlugin(dir.name, null, dir, false, emptySet(), 0L, "", PluginManifestErrorCode.INVALID_ID)
                )
                return@forEach
            }
            val entry = registry.optJSONObject(id)
            val granted = parseGranted(entry)
            val rawEnabled = entry?.optBoolean("enabled", false) ?: false
            val effectiveEnabled = rawEnabled && manifest != null &&
                manifest.highRiskPermissions.all { it in granted }
            result.add(
                InstalledPlugin(
                    id = id,
                    manifest = manifest,
                    dir = dir,
                    enabled = effectiveEnabled,
                    granted = granted,
                    installedAt = entry?.optLong("installedAt") ?: dir.lastModified(),
                    storedVersion = entry?.optString("version")?.takeIf { it.isNotBlank() }
                        ?: manifest?.version.orEmpty(),
                    loadError = loadError,
                )
            )
        }
        // 注册表条目与目录存在性对齐: 目录已消失的条目必须清掉, 否则同 id 重装会命中"权限未变"分支继承旧授权
        val orphans = registry.keys().asSequence().toList().filter { it !in dirIds }
        if (orphans.isNotEmpty()) {
            synchronized(lock) {
                val fresh = readRegistry(prefs)
                orphans.forEach { fresh.remove(it) }
                prefs.edit().putString(REGISTRY_KEY, fresh.toString()).apply()
            }
            PluginDiagnostics.log("scan.orphanRegistry", "ids" to orphans.joinToString(","))
        }
        return result
    }

    // ---------------------------------------------------------------- 启停/授权/卸载

    fun setEnabled(prefs: SharedPreferences, id: String, enabled: Boolean) {
        synchronized(lock) {
            val registry = readRegistry(prefs)
            val entry = registry.optJSONObject(id) ?: JSONObject().also { registry.put(id, it) }
            entry.put("enabled", enabled)
            prefs.edit().putString(REGISTRY_KEY, registry.toString()).apply()
        }
        PluginDiagnostics.log("setEnabled", "id" to id, "enabled" to enabled)
    }

    /** 用户确认高危权限后写入授权集 */
    fun grantPermissions(prefs: SharedPreferences, id: String, permissions: Set<PluginPermission>) {
        synchronized(lock) {
            val registry = readRegistry(prefs)
            val entry = registry.optJSONObject(id) ?: JSONObject().also { registry.put(id, it) }
            entry.put("granted", JSONArray(permissions.map { it.wireName }))
            prefs.edit().putString(REGISTRY_KEY, registry.toString()).apply()
        }
        PluginDiagnostics.log("grant", "id" to id, "permissions" to permissions.joinToString(",") { it.wireName })
    }

    fun uninstall(context: Context, prefs: SharedPreferences, id: String): Boolean {
        // 纵深校验: id 不合法时绝不碰文件系统 (防目录穿越式删除), 只清注册表与参数键
        val dir = if (PluginPathGuard.isValidPluginId(id)) File(pluginsDir(context), id) else null
        val deleted = dir != null && (!dir.exists() || dir.deleteRecursively())
        clearPersistedPanelIconsForPlugin(context, id)
        synchronized(lock) {
            val registry = readRegistry(prefs)
            registry.remove(id)
            val editor = prefs.edit()
                .putString(REGISTRY_KEY, registry.toString())
                .remove(PARAMS_KEY_PREFIX + id)
                .remove(STORE_KEY_PREFIX + id)
                .remove(PLUGIN_SETTINGS_KEY_PREFIX + id)
            if (id.isNotEmpty()) {
                val paramPrefixes = listOf(
                    "${PARAMS_KEY_PREFIX}panel:$id:",
                    "${PARAMS_KEY_PREFIX}dialog:$id:",
                    "${PARAMS_KEY_PREFIX}tool:$id:",
                    "${PARAMS_KEY_PREFIX}plugin:$id:",
                )
                for (key in prefs.all.keys) {
                    if (paramPrefixes.any { key.startsWith(it) }) {
                        editor.remove(key)
                    }
                }
                stripPluginFromPinnedEntries(prefs, editor, id)
                stripPluginFromPanelPositions(prefs, editor, id)
                stripPluginFromPanelCollapsed(prefs, editor, id)
            }
            editor.apply()
        }
        PluginDiagnostics.log("uninstall", "id" to id, "deleted" to deleted)
        return deleted
    }

    private fun keyBelongsToPlugin(key: String, id: String): Boolean =
        key.startsWith("panel:$id:") ||
            key.startsWith("plugin:$id:") ||
            key.startsWith("dialog:$id:") ||
            key.startsWith("tool:$id:")

    private fun stripPluginFromPinnedEntries(
        prefs: SharedPreferences,
        editor: SharedPreferences.Editor,
        id: String,
    ) {
        val raw = prefs.getString(PINNED_PLUGIN_ENTRIES_KEY, null) ?: return
        val items = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val filtered = items.filterNot { keyBelongsToPlugin(it, id) }
        if (filtered.size != items.size) {
            editor.putString(PINNED_PLUGIN_ENTRIES_KEY, filtered.joinToString(","))
        }
    }

    private fun stripPluginFromPanelPositions(
        prefs: SharedPreferences,
        editor: SharedPreferences.Editor,
        id: String,
    ) {
        val raw = prefs.getString(PLUGIN_PANEL_POS_KEY, null) ?: return
        val obj = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }
        val toRemove = ArrayList<String>()
        for (k in obj.keys()) {
            if (keyBelongsToPlugin(k, id)) toRemove.add(k)
        }
        if (toRemove.isNotEmpty()) {
            toRemove.forEach { obj.remove(it) }
            editor.putString(PLUGIN_PANEL_POS_KEY, obj.toString())
        }
    }

    private fun stripPluginFromPanelCollapsed(
        prefs: SharedPreferences,
        editor: SharedPreferences.Editor,
        id: String,
    ) {
        val raw = prefs.getString(PLUGIN_PANEL_COLLAPSED_KEY, null) ?: return
        val arr = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return
        }
        val next = JSONArray()
        var removed = false
        for (i in 0 until arr.length()) {
            val k = arr.optString(i, "")
            if (keyBelongsToPlugin(k, id)) {
                removed = true
            } else if (k.isNotEmpty()) {
                next.put(k)
            }
        }
        if (removed) {
            editor.putString(PLUGIN_PANEL_COLLAPSED_KEY, next.toString())
        }
    }

    // ---------------------------------------------------------------- 参数与资源读取

    fun loadParams(plugin: InstalledPlugin): PluginParamSchema =
        loadParamsFromPath(plugin, plugin.manifest?.paramsPath)

    /** 按给定相对路径读参数 schema (插件面板/dialog 可声明自己的 params 文件); 路径为空或不可读回落 EMPTY */
    fun loadParamsFromPath(plugin: InstalledPlugin, relativePath: String?): PluginParamSchema {
        val path = relativePath ?: return PluginParamSchema.EMPTY
        if (!PluginPathGuard.isSafeRelativePath(path)) return PluginParamSchema.EMPTY
        val file = File(plugin.dir, path)
        if (!file.isFile || file.length() > PluginPackageLimits.MAX_JSON_BYTES) return PluginParamSchema.EMPTY
        val text = try {
            file.readText()
        } catch (_: Exception) {
            return PluginParamSchema.EMPTY
        }
        return when (val r = PluginParamSchema.parse(text)) {
            is PluginParamSchemaResult.Ok -> r.schema
            is PluginParamSchemaResult.Err -> {
                PluginDiagnostics.log("params.loadError", "id" to plugin.id, "code" to r.code.name)
                PluginParamSchema.EMPTY
            }
        }
    }

    fun loadParamValues(prefs: SharedPreferences, plugin: InstalledPlugin, schema: PluginParamSchema): Map<String, PluginParamValue> =
        loadParamValues(prefs, plugin.id, schema)

    /** 按任意存储 id 读参数值 (插件面板等非插件主入口的参数态用 "<pluginId>#<panelId>" 之类的 key) */
    fun loadParamValues(prefs: SharedPreferences, id: String, schema: PluginParamSchema): Map<String, PluginParamValue> {
        val json = prefs.getString(PARAMS_KEY_PREFIX + id, null) ?: return schema.defaultValues()
        return PluginParamValueCodec.fromJson(json, schema)
    }

    fun saveParamValues(prefs: SharedPreferences, id: String, values: Map<String, PluginParamValue>) {
        prefs.edit().putString(PARAMS_KEY_PREFIX + id, PluginParamValueCodec.toJson(values)).apply()
    }

    fun loadIcon(plugin: InstalledPlugin, sizePx: Int): Bitmap? =
        loadIconFromPath(plugin, plugin.manifest?.iconPath, sizePx)

    fun loadIconFromPath(plugin: InstalledPlugin, relativePath: String?, sizePx: Int): Bitmap? {
        val path = relativePath ?: return null
        if (!PluginPathGuard.isSafeRelativePath(path)) return null
        val targetSize = sizePx.coerceAtLeast(1)
        val file = File(plugin.dir, path)
        if (!file.isFile || file.length() > PluginPackageLimits.MAX_ICON_BYTES) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > targetSize * 2 || bounds.outHeight / sample > targetSize * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Exception) {
            null
        }
    }

    /** 读取插件 Markdown 说明文档 (优先本地化 i18n.readme, 回落 manifest.readme) */
    fun loadReadme(plugin: InstalledPlugin, localized: PluginLocalizedText? = null): String? {
        val localizedPath = localized?.readmePath
        if (localizedPath != null) {
            readEntryText(plugin, localizedPath, PluginPackageLimits.MAX_README_BYTES)?.let { return it }
        }
        val defaultPath = plugin.manifest?.readmePath ?: return null
        return readEntryText(plugin, defaultPath, PluginPackageLimits.MAX_README_BYTES)
    }

    /** 读取包内文本文件 (脚本/shader 源码), 带大小上限; 路径已经 manifest 校验 */
    fun readEntryText(plugin: InstalledPlugin, relativePath: String, cap: Long = PluginPackageLimits.MAX_JSON_BYTES): String? {
        if (!PluginPathGuard.isSafeRelativePath(relativePath)) return null
        val file = File(plugin.dir, relativePath)
        if (!file.isFile || file.length() > cap) return null
        return try {
            file.readText()
        } catch (_: Exception) {
            null
        }
    }

    fun readEntryBytes(plugin: InstalledPlugin, relativePath: String, cap: Long): ByteArray? {
        if (!PluginPathGuard.isSafeRelativePath(relativePath)) return null
        val file = File(plugin.dir, relativePath)
        if (!file.isFile || file.length() > cap) return null
        return try {
            file.readBytes()
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- 注册表

    private fun readRegistry(prefs: SharedPreferences): JSONObject =
        try {
            JSONObject(prefs.getString(REGISTRY_KEY, null) ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }

    private fun parseGranted(entry: JSONObject?): Set<PluginPermission> {
        val arr = entry?.optJSONArray("granted") ?: return emptySet()
        val result = linkedSetOf<PluginPermission>()
        for (i in 0 until arr.length()) {
            PluginPermission.fromWire(arr.optString(i))?.let { result.add(it) }
        }
        return result
    }
}