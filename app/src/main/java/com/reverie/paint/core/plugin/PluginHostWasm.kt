/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostWasm.kt - 脚本内按需调用 WASM 像素处理模块 (wasm.run)
 *
 * 定位: 让 QuickJS 脚本插件对一块预乘 RGBA8 像素缓冲按需执行同包内的 .wasm 像素算子
 * (无需全屏滤镜 UI 会话, 也不直接触碰文档/图层树 —— 像素读写仍由脚本显式走 pixels.read/write)。
 *
 * 安全边界:
 * - 门控: PluginPermission.DOCUMENT_META (纯内存计算, 不读写文档/图层/文件树)
 * - 模块路径: 强制相对路径 + PluginPathGuard.normalize + canonicalPath  containment + .wasm 扩展名 + 16 MiB 上限
 * - 入口函数名: ASCII 标识符 (PluginPathGuard.isValidParamKey), 默认 "process"
 * - 缓冲上限: 宽高各 1..4096 且 width * height <= 4_000_000 (16 MiB RGBA), Base64 解码严格等于 width * height * 4
 * - 参数上限: 可选 params JSONObject, UTF-8 序列化 <= 64 KiB
 * - 超时上限: timeoutMs 夹取到 100L..4000L (默认 2000L), 依赖 C++ wasm3 原子 deadline 中断
 */
package com.reverie.paint.core.plugin

import android.util.Base64
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.model.plugin.PluginPathGuard
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONObject
import java.io.File

internal const val WASM_RUN_MAX_MODULE_BYTES = 16L * 1024 * 1024
internal const val WASM_RUN_MAX_DIM = 4096
internal const val WASM_RUN_MAX_PIXELS = 4_000_000L
internal const val WASM_RUN_MAX_PARAMS_BYTES = 64 * 1024
internal const val WASM_RUN_DEFAULT_TIMEOUT_MS = 2_000L
internal const val WASM_RUN_MIN_TIMEOUT_MS = 100L
internal const val WASM_RUN_MAX_TIMEOUT_MS = 4_000L
private const val WASM_RUN_DEFAULT_ENTRY = "process"

internal val pluginWasmMethods: Map<String, PluginHostHandler> = mapOf(
    "wasm.run" to ::wasmRun,
)

internal fun interface WasmBytesExecutor {
    fun execute(
        pluginId: String,
        wasmBytes: ByteArray,
        entryFunc: String,
        rgbaBytes: ByteArray,
        width: Int,
        height: Int,
        paramsJson: String,
        maxPixels: Long,
        timeoutMs: Long,
    ): String
}

private val defaultWasmExecutor = WasmBytesExecutor { pluginId, wasmBytes, entryFunc, rgbaBytes, width, height, paramsJson, maxPixels, timeoutMs ->
    ReverieCoreBridge.pluginWasmProcessBytes(
        pluginId = pluginId,
        wasmBytes = wasmBytes,
        entryFunc = entryFunc,
        rgbaBytes = rgbaBytes,
        width = width,
        height = height,
        paramsJson = paramsJson,
        maxPixels = maxPixels,
        timeoutMs = timeoutMs,
    )
}

/**
 * wasm.run — 在插件包内加载 .wasm 模块并原地处理 caller 提供的预乘 RGBA8 像素缓冲。
 *
 * 参数: {
 *   module: string (包内相对 .wasm 路径, 必选),
 *   entry?: string (导出函数名, 默认 "process"),
 *   width: int (1..4096),
 *   height: int (1..4096, 且 width*height <= 4_000_000),
 *   data: string (base64 预乘 RGBA8, 解码后长度必须恰为 width*height*4),
 *   params?: object (透传给 WASM 的 JSON 对象, <= 64 KiB),
 *   timeoutMs?: number (默认 2000, 夹取 100..4000)
 * }
 * 返回: { width, height, format: "rgba8_premul", data: <base64> }
 * 权限: document_meta
 */
private fun wasmRun(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val plugin = ctx.snap.plugins.find { it.id == ctx.pluginId }
    return executeWasmRun(
        pluginId = ctx.pluginId,
        plugin = plugin,
        args = ctx.args,
    )
}

internal fun executeWasmRun(
    pluginId: String,
    plugin: InstalledPlugin?,
    args: JSONObject,
    decodeBase64: (String) -> ByteArray = { Base64.decode(it, Base64.DEFAULT) },
    encodeBase64: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
    executor: WasmBytesExecutor = defaultWasmExecutor,
): String {
    if (plugin == null) return PluginHostBridge.error("unknown plugin")
    if (plugin.isBroken) {
        return PluginHostBridge.error("plugin unavailable")
    }
    if (args.has("module") && !args.isNull("module") && args.opt("module") !is String) {
        return PluginHostBridge.error("module must be a string")
    }
    val rawModule = (args.opt("module") as? String)?.trim().orEmpty()
    if (rawModule.isEmpty()) {
        return PluginHostBridge.error("module is required")
    }
    val normModule = PluginPathGuard.normalize(rawModule)
        ?: return PluginHostBridge.error("invalid module path")
    if (!normModule.endsWith(".wasm", ignoreCase = true)) {
        return PluginHostBridge.error("module must be a .wasm file")
    }

    val wasmFile = resolveWasmModuleFile(plugin.dir, normModule)
        ?: return PluginHostBridge.error("module path escapes plugin directory")
    if (!wasmFile.isFile) {
        return PluginHostBridge.error("wasm module not found: $normModule")
    }
    val fileLen = wasmFile.length()
    if (fileLen <= 0L || fileLen > WASM_RUN_MAX_MODULE_BYTES) {
        return PluginHostBridge.error("wasm module size invalid (must be 1..$WASM_RUN_MAX_MODULE_BYTES bytes)")
    }

    val entry = if (!args.has("entry") || args.isNull("entry")) {
        WASM_RUN_DEFAULT_ENTRY
    } else {
        val rawEntry = args.opt("entry") as? String
            ?: return PluginHostBridge.error("entry must be a string")
        rawEntry.trim().ifEmpty { WASM_RUN_DEFAULT_ENTRY }
    }
    if (!PluginPathGuard.isValidParamKey(entry)) {
        return PluginHostBridge.error("invalid entry function name")
    }

    val width = readStrictDimension(args, "width")
        ?: return PluginHostBridge.error("width must be an integer in 1..$WASM_RUN_MAX_DIM")
    val height = readStrictDimension(args, "height")
        ?: return PluginHostBridge.error("height must be an integer in 1..$WASM_RUN_MAX_DIM")
    val totalPixels = width.toLong() * height.toLong()
    if (totalPixels > WASM_RUN_MAX_PIXELS) {
        return PluginHostBridge.error("pixel count exceeds limit ($WASM_RUN_MAX_PIXELS)")
    }

    val paramsJson = if (!args.has("params") || args.isNull("params")) {
        "{}"
    } else {
        val paramsObj = args.opt("params") as? JSONObject
            ?: return PluginHostBridge.error("params must be a JSON object")
        val serialized = paramsObj.toString()
        if (serialized.toByteArray(Charsets.UTF_8).size > WASM_RUN_MAX_PARAMS_BYTES) {
            return PluginHostBridge.error("params exceeds $WASM_RUN_MAX_PARAMS_BYTES bytes")
        }
        serialized
    }

    val timeoutMs = if (!args.has("timeoutMs") || args.isNull("timeoutMs")) {
        WASM_RUN_DEFAULT_TIMEOUT_MS
    } else {
        val rawTimeout = args.opt("timeoutMs") as? Number
            ?: return PluginHostBridge.error("timeoutMs must be a number")
        val d = rawTimeout.toDouble()
        if (!d.isFinite()) {
            return PluginHostBridge.error("timeoutMs must be finite")
        }
        d.toLong().coerceIn(WASM_RUN_MIN_TIMEOUT_MS, WASM_RUN_MAX_TIMEOUT_MS)
    }

    val rawData = args.opt("data") as? String
        ?: return PluginHostBridge.error("data required (base64 rgba8_premul)")
    if (rawData.isEmpty()) {
        return PluginHostBridge.error("data required (base64 rgba8_premul)")
    }
    val expectedBytes = totalPixels * 4L
    // 解码前卡住 base64 字符串长度 (含换行折行冗余), 防止巨型字串先炸解码器内存
    val maxEncodedChars = (expectedBytes + 2L) / 3L * 4L + expectedBytes / 24L + 4096L
    if (rawData.length.toLong() > maxEncodedChars) {
        return PluginHostBridge.error("data too large for width*height*4")
    }
    val rgbaBytes = try {
        decodeBase64(rawData)
    } catch (_: IllegalArgumentException) {
        return PluginHostBridge.error("data is not valid base64")
    } catch (_: OutOfMemoryError) {
        return PluginHostBridge.error("out of memory decoding pixel data")
    }
    if (rgbaBytes.size.toLong() != expectedBytes) {
        return PluginHostBridge.error("data length must equal width * height * 4")
    }

    val wasmBytes = try {
        wasmFile.readBytes()
    } catch (_: OutOfMemoryError) {
        return PluginHostBridge.error("out of memory reading wasm module")
    } catch (_: Exception) {
        return PluginHostBridge.error("cannot read wasm module")
    }
    if (wasmBytes.isEmpty() || wasmBytes.size.toLong() > WASM_RUN_MAX_MODULE_BYTES) {
        return PluginHostBridge.error("wasm module size invalid (must be 1..$WASM_RUN_MAX_MODULE_BYTES bytes)")
    }

    val err = executor.execute(
        pluginId = pluginId,
        wasmBytes = wasmBytes,
        entryFunc = entry,
        rgbaBytes = rgbaBytes,
        width = width,
        height = height,
        paramsJson = paramsJson,
        maxPixels = WASM_RUN_MAX_PIXELS,
        timeoutMs = timeoutMs,
    )
    if (err.isNotEmpty()) {
        PluginDiagnostics.log("wasm.run.fail", "id" to pluginId, "module" to normModule, "err" to err)
        return PluginHostBridge.error(err)
    }

    val outData = try {
        encodeBase64(rgbaBytes)
    } catch (_: OutOfMemoryError) {
        return PluginHostBridge.error("out of memory encoding pixel data")
    }
    return PluginHostBridge.ok(
        JSONObject()
            .put("width", width)
            .put("height", height)
            .put("format", "rgba8_premul")
            .put("data", outData),
    )
}

internal fun resolveWasmModuleFile(pluginDir: File, normModule: String): File? = try {
    val root = pluginDir.canonicalPath.trimEnd(File.separatorChar)
    val candidate = File(pluginDir, normModule)
    val canonical = candidate.canonicalPath
    if (canonical.startsWith("$root${File.separator}")) candidate else null
} catch (_: Exception) {
    null
}

private fun readStrictDimension(args: JSONObject, key: String): Int? {
    if (!args.has(key) || args.isNull(key)) return null
    val raw = args.opt(key) as? Number ?: return null
    val d = raw.toDouble()
    if (!d.isFinite() || d % 1.0 != 0.0) return null
    if (d < 1.0 || d > WASM_RUN_MAX_DIM.toDouble()) return null
    return d.toInt()
}
