// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.cleanLabel
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.hash
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.normalizedTip
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.resourceKey
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushBundleItem
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Base64
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * Android can load the KPP and its referenced assets. The portable renderer reads only the optional
 * stamp record and never loads external engine code or treats a foreign KPP as a local brush.
 */
internal class DesktopStampBundle(private val assets: DesktopBrushAssets, private val store: DesktopStampStore) {
    fun write(
        file: File, title: String, stamps: List<StudioStamp>,
        tipLabels: Map<String, String> = emptyMap(), patternLabels: Map<String, String> = emptyMap(),
    ) = fileIO(FileError.WRITE) {
        if (!file.extension.equals(ReverieBrushManifest.EXT, true)) fail(FileError.EXTENSION)
        if (stamps.size !in 1..StudioStamps.MAX_STAMPS) fail(FileError.LIMIT)
        valid(title.isNotBlank() && stamps.distinctBy { it.id }.size == stamps.size)
        val target = FileVersion.observe(file)
        val items = mutableListOf<BrushBundleItem>()
        val resources = linkedMapOf<String, ByteArray>()
        val aliases = mutableMapOf<String, String>()
        val names = mutableSetOf<String>()
        val manifest = JSONObject()
        var total = 0
        fun account(bytes: ByteArray) {
            total += bytes.size
            if (total > DesktopBrushArchive.MAX_CONTENT) fail(FileError.LIMIT)
        }
        fun add(path: String, bytes: ByteArray) {
            if (resources.putIfAbsent(path, bytes) == null) account(bytes)
        }
        for (original in stamps) {
            val primary = store.export(original) ?: fail(FileError.FEATURES)
            val pixels = normalizedTip(primary)
            val key = resourceKey(false, pixels)
            add("brushes/$key", pixels)
            val labels = JSONObject()
            val stamp = original.bindAssets { pattern, source ->
                val folder = if (pattern) "patterns" else "brushes"
                val name = aliases.getOrPut("$folder/$source") {
                    val library = if (pattern) assets.patterns else assets.tips
                    val bytes = try {
                        library.bundleResource(source)
                    } catch (failure: FileFailure) {
                        if (failure.issue != FileError.DAMAGED) throw failure
                        fail(FileError.FEATURES, failure)
                    }
                    val ext = if (source.endsWith(".gih")) "gih" else "png"
                    resourceKey(pattern, bytes, ext).also { add("$folder/$it", bytes) }
                }
                val label = (if (pattern) patternLabels else tipLabels)[source] ?: source.substringBeforeLast('.')
                labels.put("$folder/$name", cleanLabel(label))
                name
            }
            val kpp = stampKpp(stamp, key, primary.preview(pixels), resources)
            if (kpp.size > DesktopBrushArchive.MAX_PRESET_BYTES) fail(FileError.LIMIT)
            account(kpp)
            val base = BrushBundleArchive.fileName(stamp.name).removeSuffix(".bundle")
            var entry = "$base.kpp"
            var i = 2
            while (!names.add(entry.lowercase())) entry = "$base (${i++}).kpp"
            items += BrushBundleItem(entry) { kpp.inputStream() }
            val record = JSONObject().put("version", VERSION).put("name", stamp.name)
                .put("tip", key).put("labels", labels).put("kpp_sha256", hash(kpp))
                .put("settings", stamp.encodeSettings())
            val controls = JSONObject().put("pressureEnabled", true)
            manifest.put("paintoppresets/$entry", JSONObject().put("controls", controls).put("stamp", record))
        }
        fun folder(name: String) = resources.filterKeys { it.startsWith("$name/") }.map { (key, bytes) ->
            BrushBundleItem(key.substringAfter('/')) { bytes.inputStream() }
        }
        val settings = ReverieBrushManifest.encode(manifest)
        atomicWrite(file, target) { stream ->
            BrushBundleArchive.write(
                stream, title, title, items, folder("brushes"), folder("patterns"), settings = settings,
            )
        }
        Unit
    }

    fun read(files: List<File>, capacity: Int): PreparedStamps = fileIO(FileError.DAMAGED) {
        if (capacity !in 1..StudioStamps.MAX_STAMPS || files.size !in 1..capacity) fail(FileError.LIMIT)
        val images = DesktopBrushAssetStore.PresetImages()
        val brushes = mutableListOf<StampSource>()
        var total = 0L
        val versions = files.map { file ->
            if (!file.extension.equals(ReverieBrushManifest.EXT, true)) fail(FileError.EXTENSION)
            val version = FileVersion.observe(file)
            valid(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
            val content = DesktopBrushArchive.read(file)
            total += content.values.sumOf { it.size.toLong() }
            if (total > DesktopBrushArchive.MAX_FILE) fail(FileError.LIMIT)
            val settings = ReverieBrushManifest.decode(content.getValue(ReverieBrushManifest.PATH))
            val entries = content.filterKeys { it.startsWith("paintoppresets/") }
            valid(entries.isNotEmpty() && entries.size == settings.length())
            if (brushes.size + entries.size > capacity) fail(FileError.LIMIT)
            val bindings = mutableMapOf<String, String>()
            val tips = mutableMapOf<String, ImportedTip>()
            for ((path, kpp) in entries) {
                supported(path.endsWith(".kpp", true) && path.count { it == '/' } == 1)
                val entry = settings.getJSONObject(path)
                val record = entry.optJSONObject("stamp") ?: fail(FileError.FEATURES)
                supported(record.opt("version") == VERSION)
                valid(entry.optJSONObject("controls") != null && hash(kpp) == record.getString("kpp_sha256"))
                val name = record.getString("name")
                val fields = decodeSettings(name, record.getString("settings"))
                val key = record.getString("tip")
                val tip = tips.getOrPut(key) {
                    val bytes = content.getValue("brushes/$key")
                    valid(key == resourceKey(false, bytes))
                    MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
                        input.checkPng()
                        readImageTip(readImage(input, true, 512, 512), name)
                    }
                }
                val labels = record.getJSONObject("labels")
                val preset = fields.preset?.let { preset ->
                    preset.copy(surface = preset.surface?.bindAssets { pattern, filename ->
                        val ref = if (pattern) "patterns/$filename" else "brushes/$filename"
                        val label = labels.getString(ref)
                        valid(label.length <= 48 && label == cleanLabel(label))
                        bindings.getOrPut(ref) {
                            val library = if (pattern) assets.patterns else assets.tips
                            images.resource(library, filename, content.getValue(ref), label)
                        }
                    })
                }
                brushes += StampSource(
                    tip.copy(name = name, spacing = fields.spacing, angle = fields.angle),
                    preset, fields.scatter, fields.scatterBothAxes,
                )
            }
            version
        }
        val batch = StampImport.prepareBrushes(brushes)
        versions.forEach { it.checkCurrent() }
        PreparedStamps(batch, 0, images)
    }

    private companion object {
        const val VERSION = 1
    }
}

/** Preserve inherited surfaces, automatic secondary shapes and assigned but currently disabled assets. */
private fun StudioStamp.bindAssets(bind: (Boolean, String) -> String): StudioStamp {
    val current = preset ?: return this
    return copy(preset = current.copy(surface = current.surface?.bindAssets(bind)))
}

private fun RasterSurface.bindAssets(bind: (Boolean, String) -> String) = copy(
    maskTip = if (maskTip.isEmpty()) "" else bind(false, maskTip),
    pattern = if (pattern.isEmpty()) "" else bind(true, pattern),
)

private fun ImportedTip.preview(original: ByteArray): ByteArray {
    val ratio = 96.0 / maxOf(width, height)
    if (ratio >= 1) return original
    val w = maxOf(1, (width * ratio).roundToInt())
    val h = maxOf(1, (height * ratio).roundToInt())
    return normalizedTip(copy(width = w, height = h, mask = resizeMask(mask, width, height, w, h)))
}

/** Version 1 embeds the RPT6 parameter block only. Local IDs and stored paths never leave this device. */
private fun StudioStamp.encodeSettings(): String {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { DesktopStampRecord.write(it, DesktopStampRecord.RPT6, tipSettings()) }
    return Base64.getEncoder().encodeToString(bytes.toByteArray())
}

private fun decodeSettings(name: String, encoded: String): DesktopTipSettings {
    valid(name == name.trim() && name.isNotEmpty() && name.length <= StudioStamps.MAX_NAME_LENGTH)
    valid(name.none { it.isISOControl() })
    valid(encoded.length in 1..MAX_SETTING_CHARS)
    return DataInputStream(Base64.getDecoder().decode(encoded).inputStream()).use { input ->
        val fields = DesktopStampRecord.read(input, DesktopStampRecord.RPT6, name)
        valid(input.read() == -1)
        fields
    }
}

private const val MAX_SETTING_CHARS = 16 * 1024
