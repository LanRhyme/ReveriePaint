/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostAsset.kt - 工程内嵌资产 (asset.*)
 *
 * .revp 里的 assets/<name> 是一个**扁平无命名空间**的 QHash (ReverieCore::m_revAssets):
 * 音频以原始文件名做键, 动画标记靠 `reverie.anim.` 前缀区分 (AnimationLayerOps.isMarkerAsset),
 * 而 `audioAssetsOf` = "所有不以 reverie.anim. 开头的名字" —— 也就是说**任何没有该前缀的键都会被
 * 当成音频**送进波形解析与音轨列表。所以插件资产一律落在
 * `reverie.anim.plugin.<sanitizedPluginId>.<name>` 命名空间下: 既被音频管线滤掉, 又不可能
 * 覆盖用户音频或 App 自己的标记 (bg / fg / camera / cycles / audio_clips / storyboard.srt)。
 *
 * 撤销口径: storeRevAsset 在引擎侧只是 `m_revAssets[name] = data`, **没有任何 KUndo2 命令**,
 * 既有调用点 (animationImportAudio / animationRemoveAudio / camera / cycles / markers) 也都不包宏 ——
 * 这里若外包 beginUndoMacro/endUndoMacro, 空宏会在 KUndo2QStack 里留下一个什么都不做的撤销步
 * (beginMacro 立即入 m_command_list, endMacro 只推进 index), 用户按一次撤销看到"没反应"。
 * 因此写资产不接撤销栈, 改为在 afterMain 里标 isModified (与既有调用点同口径),
 * 否则资产改动不会随下一次保存落盘。
 */
package com.reverie.paint.core.plugin

import android.util.Base64
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.engineSync
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.model.plugin.PluginPermission
import org.json.JSONArray
import org.json.JSONObject

private const val ASSET_OP_TIMEOUT_MS = 8_000L

/** 单个资产的上限 (解码后字节)。4 MiB 足够放预设/贴图/小音频, 又不会让 base64 撑爆 JS 堆 */
private const val ASSET_MAX_BYTES = 4 * 1024 * 1024

/** base64 编码后的字符数上限: 4 字节一组 -> 3 字节, 留出 padding 余量, 先于解码拦超大输入 */
private const val ASSET_MAX_BASE64_CHARS = ASSET_MAX_BYTES / 3 * 4 + 8

private const val ASSET_MAX_NAME_LEN = 64

private const val ASSET_MAX_ID_LEN = 96

/** 必须以 AnimationLayerOps.ASSET_PREFIX 开头, 否则会被 audioAssetsOf 当成音频 */
private const val ASSET_NAMESPACE = "reverie.anim.plugin."

private class AssetRead(val names: List<String>?, val bytes: ByteArray?)

/** 只放 ASCII [A-Za-z0-9._-]: 挡掉 '/' '\' (会变成 zip 里的子目录)、".." (路径逃逸) 与非 ASCII 键 */
private fun sanitizeAssetToken(raw: String, maxLen: Int): String {
    val sb = StringBuilder(minOf(raw.length, maxLen))
    for (ch in raw) {
        if (sb.length >= maxLen) break
        val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-'
        sb.append(if (ok) ch else '_')
    }
    return sb.toString().trimStart('.')
}

/** 插件自报的资产名 -> 完整资源键; 名字非法返回 null */
private fun assetKeyOf(pluginId: String, rawName: String): String? {
    val name = sanitizeAssetToken(rawName.trim(), ASSET_MAX_NAME_LEN)
    if (name.isEmpty()) return null
    val id = sanitizeAssetToken(pluginId, ASSET_MAX_ID_LEN)
    if (id.isEmpty()) return null
    return "$ASSET_NAMESPACE$id.$name"
}

/** 完整键 -> 插件视角的短名; 不属于本插件命名空间返回 null */
private fun assetNameOf(pluginId: String, key: String): String? {
    val prefix = "$ASSET_NAMESPACE${sanitizeAssetToken(pluginId, ASSET_MAX_ID_LEN)}."
    if (!key.startsWith(prefix)) return null
    return key.removePrefix(prefix).ifEmpty { null }
}

internal val pluginAssetMethods: Map<String, PluginHostHandler> = mapOf(

    // 只列本插件命名空间下的资产名, 不暴露其它插件的键与用户音频/动画标记
    "asset.list" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val read = ctx.vm.engineSync(timeoutMs = ASSET_OP_TIMEOUT_MS) {
            val keys = ReverieCoreBridge.revAssetNames()
            AssetRead(keys.toList(), null)
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        val keys = read.names ?: return@to PluginHostBridge.error("asset list unavailable")
        val items = JSONArray()
        for (key in keys) {
            val name = assetNameOf(ctx.pluginId, key) ?: continue
            items.put(JSONObject().put("name", name).put("key", key))
        }
        PluginHostBridge.ok(JSONObject().put("count", items.length()).put("items", items))
    },

    // 读本插件命名空间下的资产字节 (base64, NO_WRAP); 超上限直接报错, 不做截断
    "asset.read" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return@to ctx.denied(PluginPermission.DOCUMENT_META)
        val key = assetKeyOf(ctx.pluginId, ctx.args.optString("name", ""))
            ?: return@to PluginHostBridge.error("invalid asset name")
        val read = ctx.vm.engineSync(timeoutMs = ASSET_OP_TIMEOUT_MS) {
            AssetRead(null, ReverieCoreBridge.revAssetBytes(key))
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        val bytes = read.bytes ?: return@to PluginHostBridge.error("asset not found")
        if (bytes.isEmpty()) return@to PluginHostBridge.error("asset not found")
        if (bytes.size > ASSET_MAX_BYTES) {
            return@to PluginHostBridge.error("asset too large: ${bytes.size} > $ASSET_MAX_BYTES bytes")
        }
        PluginHostBridge.ok(
            JSONObject()
                .put("name", ctx.args.optString("name", "").trim())
                .put("key", key)
                .put("size", bytes.size)
                .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)),
        )
    },

    // 写本插件命名空间下的资产; 已存在时必须显式 overwrite=true (引擎是静默覆盖, 空数据=删除)
    "asset.write" to { ctx ->
        if (!ctx.requirePerm(PluginPermission.CANVAS_WRITE)) return@to ctx.denied(PluginPermission.CANVAS_WRITE)
        val key = assetKeyOf(ctx.pluginId, ctx.args.optString("name", ""))
            ?: return@to PluginHostBridge.error("invalid asset name")
        val encoded = ctx.args.optString("data", "")
        if (encoded.isEmpty()) return@to PluginHostBridge.error("data required (empty data means delete)")
        if (encoded.length > ASSET_MAX_BASE64_CHARS) {
            return@to PluginHostBridge.error("asset too large: over $ASSET_MAX_BYTES bytes")
        }
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return@to PluginHostBridge.error("data is not valid base64")
        }
        if (bytes.isEmpty()) return@to PluginHostBridge.error("data required (empty data means delete)")
        if (bytes.size > ASSET_MAX_BYTES) {
            return@to PluginHostBridge.error("asset too large: ${bytes.size} > $ASSET_MAX_BYTES bytes")
        }
        val overwrite = ctx.args.optBoolean("overwrite", false)
        var overwritten = false
        var stored = false
        var failure: String? = null
        val done = ctx.vm.engineSync(
            notify = false,
            timeoutMs = ASSET_OP_TIMEOUT_MS,
            afterMain = { if (stored) ctx.vm.isModified = true },
        ) {
            val existing = ReverieCoreBridge.revAssetBytes(key)
            if (existing != null && existing.isNotEmpty()) {
                if (!overwrite) {
                    failure = "asset already exists (pass overwrite=true to replace)"
                    return@engineSync false
                }
                overwritten = true
            }
            ReverieCoreBridge.storeRevAsset(key, bytes)
            stored = ReverieCoreBridge.revAssetBytes(key) != null
            stored
        } ?: return@to ctx.vm.pluginSyncFailure("engine timeout")
        if (!done) return@to PluginHostBridge.error(failure ?: "asset write rejected")
        PluginHostBridge.ok(
            JSONObject()
                .put("name", ctx.args.optString("name", "").trim())
                .put("key", key)
                .put("size", bytes.size)
                .put("overwritten", overwritten),
        )
    },
)
