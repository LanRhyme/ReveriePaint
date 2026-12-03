/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginManifest.kt - manifest.json 数据模型/解析校验/版本兼容性 (纯 Kotlin, 可 JVM 单测)
 */
package com.reverie.paint.model.plugin

import com.reverie.paint.model.VersionComparator
import org.json.JSONObject

enum class PluginType(val wireName: String) {
    /** Shader 实时滤镜/程序化生成器 */
    FILTER_SHADER("filter_shader"),

    /** QuickJS 自动化脚本/批处理宏 */
    SCRIPT_JS("script_js"),

    /** WASM CPU 像素算法 */
    PIXEL_WASM("pixel_wasm"),

    /** 调色板等资源包 */
    RESOURCE_PACK("resource_pack"),
    ;

    companion object {
        private val byWire = entries.associateBy { it.wireName }
        fun fromWire(value: String): PluginType? = byWire[value.trim().lowercase()]
    }
}

/**
 * 插件清单 (manifest.json)
 *
 * 所有路径字段均为包内安全相对路径 (经 PluginPathGuard 校验)
 */
data class PluginManifest(
    val schemaVersion: Int,
    val id: String,
    val name: String,
    val version: String,
    val minAppVersion: String,
    val type: PluginType,
    val author: String,
    val description: String,
    val permissions: Set<PluginPermission>,
    val shaderPath: String?,
    val scriptPath: String?,
    val wasmPath: String?,
    val paramsPath: String?,
    val iconPath: String?,
    val palettePath: String?,
    val gradientPath: String?,
    val patternPath: String?,
    val i18n: Map<String, String>,
) {
    val highRiskPermissions: Set<PluginPermission>
        get() = permissions.filterTo(linkedSetOf()) { it.isHighRisk }

    /** 当前应用版本是否满足 minAppVersion */
    fun isCompatibleWith(appVersion: String): Boolean =
        VersionComparator.parse(appVersion) >= VersionComparator.parse(minAppVersion)

    /** 按类型返回主入口文件路径 (RESOURCE_PACK 优先 palette, 三者至少其一) */
    fun primaryEntryPath(): String? = when (type) {
        PluginType.FILTER_SHADER -> shaderPath
        PluginType.SCRIPT_JS -> scriptPath
        PluginType.PIXEL_WASM -> wasmPath
        PluginType.RESOURCE_PACK -> palettePath ?: gradientPath ?: patternPath
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_NAME_LENGTH = 100
        const val MAX_AUTHOR_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 2000
        const val MAX_I18N_ENTRIES = 16

        private val VERSION_REGEX = Regex("""^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$""")
        private val LOCALE_REGEX = Regex("""^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*$""")

        fun parse(json: String): PluginManifestResult {
            if (json.length > PluginPackageLimits.MAX_JSON_BYTES) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "manifest.json")
            }
            val root = try {
                JSONObject(json)
            } catch (_: Exception) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_JSON)
            }

            val schemaVersion = root.optInt("schemaVersion", CURRENT_SCHEMA_VERSION)
            if (schemaVersion != CURRENT_SCHEMA_VERSION) {
                return PluginManifestResult.Err(PluginManifestErrorCode.UNSUPPORTED_SCHEMA, schemaVersion.toString())
            }

            val id = root.optString("id", "")
            if (!PluginPathGuard.isValidPluginId(id)) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_ID, id.ifEmpty { null })
            }
            val name = root.optString("name", "").trim()
            if (name.isEmpty()) return PluginManifestResult.Err(PluginManifestErrorCode.MISSING_FIELD, "name")
            if (name.length > MAX_NAME_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "name")
            }
            val version = root.optString("version", "")
            if (!VERSION_REGEX.matches(version)) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_VERSION, "version")
            }
            val minAppVersion = root.optString("minAppVersion", "")
            if (!VERSION_REGEX.matches(minAppVersion)) {
                return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_VERSION, "minAppVersion")
            }
            val type = PluginType.fromWire(root.optString("type", ""))
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.UNKNOWN_TYPE, root.optString("type", ""))

            val author = root.optString("author", "").trim()
            if (author.length > MAX_AUTHOR_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "author")
            }
            val description = root.optString("description", "").trim()
            if (description.length > MAX_DESCRIPTION_LENGTH) {
                return PluginManifestResult.Err(PluginManifestErrorCode.FIELD_TOO_LONG, "description")
            }

            val permissions = parsePermissions(root)
                ?: return PluginManifestResult.Err(PluginManifestErrorCode.UNKNOWN_PERMISSION)

            val paths = HashMap<String, String?>()
            for (field in PATH_FIELDS) {
                if (!root.has(field)) {
                    paths[field] = null
                    continue
                }
                paths[field] = PluginPathGuard.normalize(root.optString(field, ""))
                    ?: return PluginManifestResult.Err(PluginManifestErrorCode.UNSAFE_PATH, field)
            }

            // 类型主入口必须存在
            val manifest = PluginManifest(
                schemaVersion = schemaVersion,
                id = id,
                name = name,
                version = version,
                minAppVersion = minAppVersion,
                type = type,
                author = author,
                description = description,
                permissions = permissions,
                shaderPath = paths["shader"],
                scriptPath = paths["script"],
                wasmPath = paths["wasm"],
                paramsPath = paths["params"],
                iconPath = paths["icon"],
                palettePath = paths["palette"],
                gradientPath = paths["gradient"],
                patternPath = paths["pattern"],
                i18n = emptyMap(),
            )
            if (manifest.primaryEntryPath() == null) {
                val field = when (type) {
                    PluginType.FILTER_SHADER -> "shader"
                    PluginType.SCRIPT_JS -> "script"
                    PluginType.PIXEL_WASM -> "wasm"
                    PluginType.RESOURCE_PACK -> "palette"
                }
                return PluginManifestResult.Err(PluginManifestErrorCode.MISSING_ENTRY, field)
            }

            val i18n = parseI18n(root) ?: return PluginManifestResult.Err(PluginManifestErrorCode.INVALID_I18N)
            return PluginManifestResult.Ok(manifest.copy(i18n = i18n))
        }

        private val PATH_FIELDS = listOf("shader", "script", "wasm", "params", "icon", "palette", "gradient", "pattern")

        private fun parsePermissions(root: JSONObject): Set<PluginPermission>? {
            if (!root.has("permissions")) return emptySet()
            val arr = root.optJSONArray("permissions") ?: return null
            val values = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isEmpty()) return null
                values.add(v)
            }
            return PluginPermission.parseSet(values)
        }

        private fun parseI18n(root: JSONObject): Map<String, String>? {
            if (!root.has("i18n")) return emptyMap()
            val obj = root.optJSONObject("i18n") ?: return null
            if (obj.length() > MAX_I18N_ENTRIES) return null
            val result = LinkedHashMap<String, String>()
            for (key in obj.keys()) {
                if (!LOCALE_REGEX.matches(key)) return null
                val path = PluginPathGuard.normalize(obj.optString(key, "")) ?: return null
                result[key] = path
            }
            return result
        }
    }
}

enum class PluginManifestErrorCode {
    INVALID_JSON,
    MISSING_FIELD,
    INVALID_ID,
    INVALID_VERSION,
    UNSUPPORTED_SCHEMA,
    UNKNOWN_TYPE,
    UNKNOWN_PERMISSION,
    MISSING_ENTRY,
    UNSAFE_PATH,
    FIELD_TOO_LONG,
    INVALID_I18N,
}

sealed class PluginManifestResult {
    data class Ok(val manifest: PluginManifest) : PluginManifestResult()
    data class Err(val code: PluginManifestErrorCode, val detail: String? = null) : PluginManifestResult()
}