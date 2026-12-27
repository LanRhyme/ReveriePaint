// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.plugin

import com.reverie.paint.document.openBoundedZip
import com.reverie.paint.document.parseProjectJson
import com.reverie.paint.document.readEntry
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.plugin.PluginPackageLimits.MAX_COMPRESSION_RATIO
import com.reverie.paint.model.plugin.PluginPackageLimits.MAX_ENTRIES
import com.reverie.paint.model.plugin.PluginPackageLimits.MAX_ENTRY_BYTES
import com.reverie.paint.model.plugin.PluginPackageLimits.MAX_JSON_BYTES
import com.reverie.paint.model.plugin.PluginPackageLimits.MAX_TOTAL_BYTES
import java.io.File
import org.json.JSONObject

/** Read only the manifest and declared color resources. Never unpack paths or retain executable content. */
class ResourcePackArchive private constructor(
    val pack: ResourcePack,
    private val source: JSONObject,
) {
    fun withAuth(auth: PluginAuthSnapshot): ResourcePackArchive {
        require(auth.declared == pack.auth.declared)
        require(auth.granted.isEmpty() || auth.granted == auth.declared)
        require(!auth.enabled || auth.granted == auth.declared)
        return ResourcePackArchive(pack.copy(auth = auth), source)
    }

    fun stored() = JSONObject().put("source", source)
        .put("approved", !pack.needsPermission).put("enabled", pack.enabled)

    companion object {
        private val permissions = setOf(PluginPermission.PALETTE_READ, PluginPermission.PALETTE_WRITE)
        private val code = setOf("js", "mjs", "cjs", "html", "htm", "frag", "glsl", "wasm", "dll", "so", "exe")

        fun read(file: File, appVersion: String): ResourcePackArchive {
            require(file.isFile && file.length() in 1L..(MAX_TOTAL_BYTES + 1024 * 1024))
            return openBoundedZip(file, MAX_ENTRIES).use { zip ->
                require(zip.size() in 1..MAX_ENTRIES)
                val names = mutableSetOf<String>()
                var size = 0L
                for (entry in zip.entries()) {
                    val path = entry.name.removeSuffix("/")
                    require(PluginPathGuard.isSafeRelativePath(path) && names.add(path.lowercase()))
                    require(entry.size in 0L..MAX_ENTRY_BYTES && entry.compressedSize in 0L..file.length())
                    require(entry.size <= entry.compressedSize * MAX_COMPRESSION_RATIO)
                    require(!entry.isDirectory || entry.size == 0L)
                    size += entry.size
                    require(size <= MAX_TOTAL_BYTES)
                    if (path.substringAfterLast('.').lowercase() in code) unsupported()
                }
                parse(appVersion) { _, path ->
                    zip.readEntry(path, MAX_JSON_BYTES.toInt()).decodeToString(throwOnInvalidSequence = true)
                }
            }
        }

        fun storedList(json: String, appVersion: String, limit: Int): List<ResourcePackArchive> {
            val root = parseProjectJson(json)
            require(root.getInt("version") == 1)
            val packs = root.getJSONArray("packs")
            require(packs.length() <= limit)
            val ids = mutableSetOf<String>()
            return List(packs.length()) { i ->
                val item = packs.getJSONObject(i)
                val source = item.getJSONObject("source")
                val archive = parse(appVersion) { key, _ -> source.getString(key) }
                require(ids.add(archive.pack.id))
                val auth = archive.pack.auth
                val granted = if (item.opt("approved") == true) auth.declared else emptySet()
                archive.withAuth(auth.copy(granted = granted, enabled = item.opt("enabled") == true))
            }
        }

        private fun unsupported(): Nothing = throw UnsupportedOperationException("Unsupported resource pack")

        private fun parse(appVersion: String, read: (String, String) -> String): ResourcePackArchive {
            val source = JSONObject()
            fun text(key: String, path: String): String {
                val value = read(key, path)
                require(value.encodeToByteArray().size.toLong() in 1L..MAX_JSON_BYTES)
                if (key != "palette" || !value.trimStart().startsWith("GIMP Palette")) parseProjectJson(value)
                source.put(key, value)
                return value
            }
            val parsed = PluginManifest.parse(text("manifest", "manifest.json"))
            val manifest = requireNotNull(parsed as? PluginManifestResult.Ok).manifest
            if (manifest.type != PluginType.RESOURCE_PACK || manifest.patternPath != null ||
                manifest.brushes.isNotEmpty() || manifest.scriptPath != null || manifest.shaderPath != null ||
                manifest.wasmPath != null || manifest.actions.isNotEmpty() || manifest.paramsPath != null ||
                !permissions.containsAll(manifest.permissions) ||
                PluginPermission.PALETTE_WRITE !in manifest.permissions
            ) unsupported()
            if (!manifest.isCompatibleWith(appVersion)) throw IncompatibleVersion()
            val palettes = manifest.palettePath?.let { path ->
                requireNotNull(PluginPalettePack.parse(text("palette", path)))
            }.orEmpty()
            val gradients = manifest.gradientPath?.let { path ->
                requireNotNull(PluginGradientPack.parse(text("gradient", path)))
            }.orEmpty()
            require(palettes.isNotEmpty() || gradients.isNotEmpty())
            require(gradients.all { EditableGradient.validStops(it.stops) })
            return ResourcePackArchive(
                ResourcePack(
                    manifest.id, manifest.name, manifest.version, manifest.author, manifest.description,
                    resolvePluginUpgradeAuth(null, manifest.permissions), palettes, gradients,
                ),
                source,
            )
        }
    }

    class IncompatibleVersion : IllegalArgumentException()
}
