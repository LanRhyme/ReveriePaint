// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushBundleItem
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.MAX_BRUSH_PIPE_BYTES
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.model.inferBrushGroup
import com.reverie.paint.studio.BrushBundleDetails
import com.reverie.paint.studio.BrushTransfer
import com.reverie.paint.studio.PortableBrush
import com.reverie.paint.studio.StudioPresetSettings
import com.reverie.paint.studio.brushResources
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipInputStream
import org.json.JSONObject

/** Never extract arbitrary ZIP entries. External preset bytes are used solely to match a bundled asset. */
internal class DesktopBrushExchange(
    private val assets: DesktopBrushAssets,
    // The native catalog can be populated after creation of the home screen.
    private val presetNames: () -> List<String> = { DesktopNativeLibrary.presets },
    private val openPreset: (String) -> InputStream? = { name ->
        DesktopNativeLibrary::class.java.getResourceAsStream("/krita/paintoppresets/$name")
    },
) {
    private val factory get() = presetNames()

    private fun bundled(filename: String): ByteArray {
        supported(filename in factory)
        val stream = openPreset(filename) ?: fail(FileError.FEATURES)
        return stream.use { it.bounded(MAX_PRESET_BYTES) }
    }

    private fun digest(bytes: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private val known by lazy {
        factory.associateBy { digest(bundled(it)) }
    }

    fun write(file: File, details: BrushBundleDetails, transfer: BrushTransfer) = fileIO(FileError.WRITE) {
        if (!file.extension.equals(ReverieBrushManifest.EXT, true)) fail(FileError.EXTENSION)
        valid(transfer.brushes.isNotEmpty() && details.title.isNotBlank())
        val names = mutableSetOf<String>()
        val groups = mutableMapOf<String, String>()
        val settings = JSONObject()
        val credits = JSONObject()
        val resources = linkedMapOf<String, ByteArray>()
        val previews = mutableMapOf<String, BrushBundleItem>()
        var total = 0
        val presets = transfer.brushes.map { brush ->
            val item = brush.copy
            val source = item.source
            val bytes = bundled(source)
            total += bytes.size
            if (total > MAX_CONTENT) fail(FileError.LIMIT)
            val stem = BrushBundleArchive.fileName(item.name).removeSuffix(".bundle")
            val suffix = source.substringAfterLast('.')
            var name = "$stem.$suffix"
            var n = 2
            while (!names.add(name.lowercase())) name = "$stem (${n++}).$suffix"
            val path = "paintoppresets/$name"
            if (suffix == "myb") {
                val icon = source.removeSuffix(".myb") + "_prev.png"
                openPreset(icon)?.use {
                    val preview = it.bounded(MAX_PRESET_BYTES)
                    total += preview.size
                    if (total > MAX_CONTENT) fail(FileError.LIMIT)
                    previews[name] = BrushBundleItem(icon) { preview.inputStream() }
                }
            }
            groups[name] = brush.group
            val input = brush.effectiveInput()
            val local = JSONObject().put("source", source).put("name", item.name).put("group", brush.group)
            item.input?.let { local.put("base", it.toBrushJson()) }
            val entry = brush.limits?.let {
                local.put("size_limits", it.toSizeJson())
                input.copy(minSizeLimit = it.minimum, maxSizeLimit = it.maximum)
            } ?: input
            brush.icon?.let { id ->
                local.put("icon", id)
                resources.getOrPut("${BrushBundleArchive.ICON_FOLDER}/$id.png") {
                    val png = assets.icons.archivePng(id)
                    total += png.size
                    if (total > MAX_CONTENT) fail(FileError.LIMIT)
                    png
                }
            }
            val labels = JSONObject()
            fun storeSettings(key: String, edits: StudioPresetSettings) {
                val record = DesktopBrushRecord.encode(edits)
                valid(DesktopBrushRecord.decode(source, record) != null)
                local.put(key, record)
                for (ref in edits.preset.dynamics.brushResources()) {
                    if (ref.isBundled()) continue
                    val filename = ref.substringAfter('/')
                    val tips = ref.startsWith("brushes/")
                    val label = (if (tips) transfer.tips else transfer.patterns)[filename] ?: fail(FileError.DAMAGED)
                    labels.put(ref, label)
                    resources.getOrPut(ref) {
                        val data = (if (tips) assets.tips else assets.patterns).archive(filename)
                        total += data.size
                        if (total > MAX_CONTENT) fail(FileError.LIMIT)
                        data
                    }
                }
            }
            // Keep the effective settings readable in earlier builds. Only changed copies need a second record.
            val current = brush.settings ?: brush.importedDefaults
            current?.let { storeSettings("settings", it) }
            brush.importedDefaults?.let {
                if (it == current) local.put("reset_to_settings", true) else storeSettings("imported_defaults", it)
            }
            local.put("labels", labels)
            settings.put(path, entry.toBrushJson().put("desktop", local))
            item.credits?.let { credits.put(path, it.toBrushJson()) }
            BrushBundleItem(name) { bytes.inputStream() }
        }
        val encoded = ReverieBrushManifest.encode(settings)
        val attribution = if (credits.length() == 0) null else {
            JSONObject().put("schema", 1).put("presets", credits).toString().encodeToByteArray()
        }
        fun resourcesFor(folder: String) = resources.filterKeys { it.startsWith("$folder/") }.map { (key, bytes) ->
            BrushBundleItem(key.substringAfterLast('/')) { bytes.inputStream() }
        }
        atomicWrite(file) { stream ->
            BrushBundleArchive.write(
                stream, details.title, details.title, presets, resourcesFor("brushes"), resourcesFor("patterns"),
                previews = previews, icons = resourcesFor(BrushBundleArchive.ICON_FOLDER),
                author = details.author.ifBlank {
                    transfer.brushes.mapNotNull { it.copy.credits?.author }.distinct().joinToString(", ")
                },
                description = details.description, groups = groups, credits = attribution, settings = encoded,
            )
        }
    }

    fun read(file: File, capacity: Int): BrushTransfer = fileIO(FileError.DAMAGED) {
        checkFileSize(file)
        if (capacity <= 0) fail(FileError.LIMIT)
        val extension = file.extension.lowercase()
        if (extension == "abr") {
            supported(ABR_FACTORY_PRESET in factory)
            return@fileIO readAbrBrushes(file, capacity, assets.tips)
        }
        if (file.length() > MAX_FILE) fail(FileError.LIMIT)
        val content = when (extension) {
            "kpp", "myb" -> mapOf(
                "paintoppresets/${file.name}" to file.inputStream().use { it.bounded(MAX_PRESET_BYTES) },
            )
            "revquill", "bundle", "zip" -> archive(file)
            else -> fail(FileError.EXTENSION)
        }
        val settings = content[ReverieBrushManifest.PATH]?.let(ReverieBrushManifest::decode)
        if (extension == ReverieBrushManifest.EXT) valid(settings != null)
        val credits = content[BrushBundleArchive.CREDITS_PATH]?.let {
            val json = JSONObject(it.decodeToString(throwOnInvalidSequence = true))
            valid(json.getInt("schema") == 1)
            json.getJSONObject("presets")
        }
        val entries = content.filterKeys { it.endsWith(".kpp", true) || it.endsWith(".myb", true) }
        valid(entries.isNotEmpty() && (settings == null || entries.size == settings.length()))
        if (entries.size > capacity) fail(FileError.LIMIT)
        val labels = mutableMapOf<String, String>()
        val brushes = entries.map { (path, bytes) ->
            supported(path.startsWith("paintoppresets/") && path.count { it == '/' } == 1)
            val entry = settings?.getJSONObject(path)
            val local = entry?.optJSONObject("desktop")
            val source = local?.getString("source") ?: known[digest(bytes)] ?: fail(FileError.FEATURES)
            supported(source in factory && source.substringAfterLast('.').equals(path.substringAfterLast('.'), true))
            supported(bytes.contentEquals(bundled(source)))
            val name = local?.getString("name") ?: path.substringAfter('/').substringBeforeLast('.')
            val group = local?.getString("group") ?: inferBrushGroup(source.substringBeforeLast('.'))
            valid(BrushCatalog.validName(name) && BrushCatalog.validName(group))
            val controls = entry?.let(::readBrushInput)
            val base = if (local == null) controls else {
                local.optJSONObject("base")?.let(::readBrushInput)
            }
            fun readSettings(key: String): StudioPresetSettings? {
                if (local == null || !local.has(key)) return null
                val edits = DesktopBrushRecord.decode(source, local.getString(key)) ?: fail(FileError.DAMAGED)
                for (ref in edits.preset.dynamics.brushResources()) {
                    if (ref.isBundled()) continue
                    val label = local.getJSONObject("labels").getString(ref)
                    valid(label.length in 1..48 && label.none { it.isISOControl() || it == '/' || it == '\\' })
                    labels[ref] = label
                }
                return edits
            }
            val overrides = readSettings("settings")
            val imported = if (local?.has("reset_to_settings") == true) {
                valid(local.get("reset_to_settings") == true && !local.has("imported_defaults"))
                overrides ?: fail(FileError.DAMAGED)
            } else readSettings("imported_defaults")
            val metadata = credits?.optJSONObject(path)?.let(::readBrushCredits)
                ?: if (imported == null) BrushCredits("Krita", "1.0", "", true) else null
            val icon = if (local?.has("icon") == true) local.getString("icon") else null
            valid(icon == null || BrushCatalog.validIcon(icon))
            val limits = if (local?.has("size_limits") == true) {
                local.getJSONArray("size_limits").brushSizeLimits().also { valid(it == controls?.limits) }
            } else null
            val slots = controls?.slotOverride(base)
            PortableBrush(BrushCopy(name, source, base, metadata), overrides, group, icon, limits, slots, imported)
        }
        // Decode and verify every referenced image and pipe before installing any brush or resource.
        val icons = brushes.mapNotNull { it.icon }.distinct().map { id ->
            val bytes = content["${BrushBundleArchive.ICON_FOLDER}/$id.png"] ?: fail(FileError.DAMAGED)
            assets.icons.preparePng(id, bytes)
        }
        val pending = labels.mapValues { (ref, _) ->
            val store = if (ref.startsWith("brushes/")) assets.tips else assets.patterns
            store.prepare(ref.substringAfter('/'), content[ref] ?: fail(FileError.DAMAGED))
        }
        val tips = mutableMapOf<String, String>()
        val patterns = mutableMapOf<String, String>()
        icons.forEach { it() }
        for ((ref, image) in pending) {
            val asset = image.install(labels.getValue(ref))
            val destination = if (ref.startsWith("brushes/")) tips else patterns
            destination[asset.filename] = asset.label
        }
        BrushTransfer(brushes, tips, patterns)
    }

    private fun String.isBundled(): Boolean {
        val files = if (startsWith("brushes/")) DesktopNativeLibrary.maskTips else DesktopNativeLibrary.patterns
        return substringAfter('/') in files
    }

    private fun archive(file: File): Map<String, ByteArray> {
        val content = linkedMapOf<String, ByteArray>()
        val seen = mutableSetOf<String>()
        var total = 0
        ZipInputStream(file.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name
                if (path.length > 512 || seen.size >= MAX_FILES) fail(FileError.LIMIT)
                valid(seen.add(path.lowercase()) && path.none { it == '\\' || it.isISOControl() || it == ':' })
                valid(path.removeSuffix("/").split('/').none { it.isBlank() || it == "." || it == ".." })
                val limit = when {
                    entry.isDirectory -> 0
                    path.endsWith(".kpp", true) || path.endsWith(".myb", true) -> MAX_PRESET_BYTES
                    path.startsWith("${BrushBundleArchive.ICON_FOLDER}/") -> DesktopBrushIcons.MAX_BYTES
                    path.startsWith("brushes/") && path.endsWith(".gih", true) -> MAX_BRUSH_PIPE_BYTES
                    path.startsWith("brushes/") || path.startsWith("patterns/") -> MAX_ASSET_BYTES
                    else -> ReverieBrushManifest.MAX_BYTES
                }
                val data = zip.bounded(minOf(MAX_FILE - total, limit))
                total += data.size
                if (!entry.isDirectory) content[path] = data
            }
        }
        return content
    }

    private fun InputStream.bounded(limit: Int): ByteArray {
        val data = readNBytes(limit + 1)
        if (data.size > limit) fail(FileError.LIMIT)
        return data
    }

    companion object {
        private const val MAX_CONTENT = 64 * 1024 * 1024
        private const val MAX_FILE = MAX_CONTENT + 16 * 1024 * 1024
        private const val MAX_PRESET_BYTES = 4 * 1024 * 1024
        private const val MAX_FILES = 4096
        private const val MAX_ASSET_BYTES = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 5
    }
}
