// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.cleanLabel
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.hash
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.resourceKey
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.StudioBrushPackChoice
import com.reverie.paint.studio.StudioBrushPackKind
import com.reverie.paint.studio.StudioStamps
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.roundToInt
import org.json.JSONObject

/** A manifest identifies each preset by its archive path, including when two display names match. */
internal class DesktopBundleCatalog private constructor(
    private val packs: List<Pack>,
    private val assets: DesktopBrushAssets,
    override val capacity: Int,
) : DesktopStampCatalog {
    private class Pack(val version: FileVersion, val digest: String, val entries: List<Entry>)
    private class Entry(val path: String, val choice: StudioBrushPackChoice)
    override val choices = packs.flatMap { pack -> pack.entries.map { it.choice } }

    override fun prepare(selected: Set<Int>?): PreparedStamps = fileIO(FileError.DAMAGED) {
        checkSelection(selected)
        val images = DesktopBrushAssetStore.PresetImages()
        val brushes = mutableListOf<StampSource>()
        val versions = mutableListOf<FileVersion>()
        var offset = 0
        var remaining = DesktopBrushArchive.MAX_FILE
        for (pack in packs) {
            val subset = pack.entries.filterIndexed { index, _ -> selected == null || index + offset in selected }
            offset += pack.entries.size
            if (subset.isEmpty()) continue
            pack.version.checkCurrent()
            DesktopBrushArchive.open(pack.version.path.toFile()) { source ->
                fun read(path: String): ByteArray {
                    val bytes = source.bytes(path, remaining)
                    remaining -= bytes.size
                    return bytes
                }
                val manifest = read(ReverieBrushManifest.PATH)
                if (hash(manifest) != pack.digest) fail(FileError.CHANGED)
                val settings = ReverieBrushManifest.decode(manifest)
                val decoder = BundleDecoder(assets, images, ::read)
                for (entry in subset) {
                    val record = stamp(settings, entry.path)
                    valid(hash(read(entry.path)) == record.getString("kpp_sha256"))
                    brushes += decoder.decode(record)
                }
            }
            versions += pack.version
        }
        val batch = StampImport.prepareBrushes(brushes)
        versions.forEach { it.checkCurrent() }
        PreparedStamps(batch, 0, images)
    }

    companion object {
        private fun stamp(settings: JSONObject, path: String): JSONObject {
            val entry = settings.getJSONObject(path)
            val record = entry.optJSONObject("stamp") ?: fail(FileError.FEATURES)
            supported(record.opt("version") == DesktopStampBundle.VERSION)
            valid(entry.optJSONObject("controls") != null)
            return record
        }

        /** No KPP, tip, or image data is needed to show the picker. Retain no open ZIP handles. */
        fun inspect(files: List<File>, capacity: Int, assets: DesktopBrushAssets) = fileIO(FileError.DAMAGED) {
            if (capacity !in 1..StudioStamps.MAX_STAMPS || files.size !in 1..StudioStamps.MAX_STAMPS) {
                fail(FileError.LIMIT)
            }
            var remaining = DesktopBrushArchive.MAX_FILE
            val packs = files.map { file ->
                if (!file.extension.equals(ReverieBrushManifest.EXT, true)) fail(FileError.EXTENSION)
                val version = FileVersion.observe(file)
                valid(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
                val pack = DesktopBrushArchive.open(file) { source ->
                    val manifest = source.bytes(ReverieBrushManifest.PATH, remaining)
                    remaining -= manifest.size
                    val settings = ReverieBrushManifest.decode(manifest)
                    val paths = source.paths.filter { it.startsWith("paintoppresets/") }
                    valid(paths.isNotEmpty() && paths.size == settings.length())
                    if (paths.size > StudioStamps.MAX_STAMPS) fail(FileError.LIMIT)
                    val entries = paths.mapIndexed { index, path ->
                        supported(path.endsWith(".kpp", true) && path.count { it == '/' } == 1)
                        val record = stamp(settings, path)
                        val fields = record.tipSettings()
                        val diameter = fields.preset?.diameter?.roundToInt()
                        val kind = if (diameter == null) StudioBrushPackKind.Tip else StudioBrushPackKind.Preset
                        Entry(path, StudioBrushPackChoice(fields.name, file.name, index + 1, diameter, kind))
                    }
                    Pack(version, hash(manifest), entries)
                }
                version.checkCurrent()
                pack
            }
            DesktopBundleCatalog(packs, assets, capacity)
        }
    }
}

private fun JSONObject.tipSettings() = decodeStampSettings(getString("name"), getString("settings"))

/** Decode each referenced image once per package, and stage it for a single library commit. */
private class BundleDecoder(
    private val assets: DesktopBrushAssets,
    private val images: DesktopBrushAssetStore.PresetImages,
    private val read: (String) -> ByteArray,
) {
    private val bindings = mutableMapOf<String, String>()
    private val tips = mutableMapOf<String, ImportedTip>()

    fun decode(record: JSONObject): StampSource {
        val fields = record.tipSettings()
        val key = record.getString("tip")
        val tip = tips.getOrPut(key) {
            val bytes = read("brushes/$key")
            valid(key == resourceKey(false, bytes))
            MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
                input.checkPng()
                readImageTip(readImage(input, true, 512, 512), fields.name)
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
                    images.resource(library, filename, read(ref), label)
                }
            })
        }
        return StampSource(
            tip.copy(name = fields.name, spacing = fields.spacing, angle = fields.angle),
            preset, fields.scatter, fields.scatterBothAxes,
        )
    }
}
