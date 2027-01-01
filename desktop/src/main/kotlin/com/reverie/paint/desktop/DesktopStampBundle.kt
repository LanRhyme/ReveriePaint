// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.cleanLabel
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.hash
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.normalizedTip
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.resourceKey
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushBundleItem
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.model.decodeBrushPipe
import com.reverie.paint.studio.BrushBundleDetails
import com.reverie.paint.studio.BrushTransfer
import com.reverie.paint.studio.DefaultStampInput
import com.reverie.paint.studio.PortableBrush
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Base64
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * Android can load the KPP and its referenced assets. The portable renderer prefers the lossless
 * stamp record and can approximate supported KPP presets without loading another brush engine.
 */
internal class DesktopStampBundle(private val assets: DesktopBrushAssets, private val store: DesktopStampStore) {
    fun write(
        file: File, title: String, stamps: List<StudioStamp>,
        tipLabels: Map<String, String> = emptyMap(), patternLabels: Map<String, String> = emptyMap(),
    ) = fileIO(FileError.WRITE) {
        if (stamps.size !in 1..StudioStamps.MAX_STAMPS) fail(FileError.LIMIT)
        valid(stamps.distinctBy { it.id }.size == stamps.size)
        writeRecords(file, BrushBundleDetails(title), stamps.size, tipLabels, patternLabels) { index ->
            val stamp = stamps[index]
            Export(stamp, store.export(stamp) ?: fail(FileError.FEATURES))
        }
    }

    fun writePresets(file: File, details: BrushBundleDetails, transfer: BrushTransfer) = fileIO(FileError.WRITE) {
        val brushes = transfer.brushes
        if (brushes.size !in 1..(DesktopBundledStamps.names.size + BrushCatalog.MAX_COPIES)) fail(FileError.LIMIT)
        val catalog = BrushCatalog()
        writeRecords(file, details, brushes.size, transfer.tips, transfer.patterns) { index ->
            val brush = brushes[index]
            val loaded = DesktopBundledStamps.load(catalog, brush.copy.source) ?: fail(FileError.FEATURES)
            val original = loaded.stamp.copy(name = brush.copy.name)
            val stamp = brush.raster?.applyTo(original) ?: original
            val primary = ImportedTip(stamp.name, stamp.width, stamp.height, loaded.mask, stamp.spacing, stamp.angle)
            Export(stamp, primary, brush)
        }
    }

    private class Export(val stamp: StudioStamp, val primary: ImportedTip, val brush: PortableBrush? = null)

    /** Materialize one source at a time, even when exporting all the built-in groups together. */
    private fun writeRecords(
        file: File, details: BrushBundleDetails, count: Int, tipLabels: Map<String, String>,
        patternLabels: Map<String, String>, load: (Int) -> Export,
    ) {
        if (!file.extension.equals(ReverieBrushManifest.EXT, true)) fail(FileError.EXTENSION)
        valid(details.title.isNotBlank())
        val target = FileVersion.observe(file)
        val items = mutableListOf<BrushBundleItem>()
        val resources = linkedMapOf<String, ByteArray>()
        val aliases = mutableMapOf<String, String>()
        val names = mutableSetOf<String>()
        val manifest = JSONObject()
        val groups = mutableMapOf<String, String>()
        val credits = JSONObject()
        val authors = linkedSetOf<String>()
        var total = 0
        fun account(bytes: ByteArray) {
            total += bytes.size
            if (total > DesktopBrushArchive.MAX_CONTENT) fail(FileError.LIMIT)
        }
        fun add(path: String, bytes: ByteArray) {
            if (resources.putIfAbsent(path, bytes) == null) account(bytes)
        }
        fun resource(pattern: Boolean, source: String): String {
            val folder = if (pattern) "patterns" else "brushes"
            return aliases.getOrPut("$folder/$source") {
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
        }
        val planes = mutableMapOf<String, ImportedTip>()
        for (index in 0 until count) {
            val record = load(index)
            val original = record.stamp
            val primary = record.primary
            val pixels = normalizedTip(primary)
            val key = original.pipe?.let { pipe ->
                val id = resource(false, pipe)
                val plane = planes.getOrPut(id) {
                    val decoded = decodeBrushPipe(resources.getValue("brushes/$id")) ?: fail(FileError.DAMAGED)
                    valid(decoded.frames > 1)
                    decoded.visibleTip(primary.name)
                }
                valid(plane.width == primary.width && plane.height == primary.height &&
                    plane.mask.contentEquals(primary.mask))
                id
            } ?: resourceKey(false, pixels).also { add("brushes/$it", pixels) }
            val labels = linkedMapOf<String, String>()
            val stamp = original.bindAssets { pattern, source ->
                val folder = if (pattern) "patterns" else "brushes"
                val name = resource(pattern, source)
                val label = (if (pattern) patternLabels else tipLabels)[source] ?: source.substringBeforeLast('.')
                labels["$folder/$name"] = cleanLabel(label)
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
            // Only one authoritative copy of input controls. Android can edit them independently of the KPP.
            val fields = stamp.tipSettings()
            val settings = fields.copy(preset = fields.preset?.copy(input = DefaultStampInput)).encodeSettings()
            val info = PortableStampRecord(stamp.name, key, labels, hash(kpp), settings).toJson()
            val path = "paintoppresets/$entry"
            val entrySettings = record.brush?.let { brush ->
                groups[entry] = brush.group
                brush.copy.credits?.let { author ->
                    credits.put(path, author.toBrushJson())
                    if (author.author.isNotBlank()) authors += author.author
                }
                val current = stamp.preset?.input?.takeUnless { it == DefaultStampInput }
                val baseInput = brush.effectiveInput(current ?: brush.copy.input ?: DefaultStampInput)
                val input = brush.limits?.let { baseInput.copy(minSizeLimit = it.minimum, maxSizeLimit = it.maximum) }
                (input ?: baseInput).toBrushJson()
            } ?: stamp.preset?.input?.toBrushJson()
                ?: JSONObject().put("controls", JSONObject().put("pressureEnabled", true))
            manifest.put(path, entrySettings.put("stamp", info))
        }
        fun folder(name: String) = resources.filterKeys { it.startsWith("$name/") }.map { (key, bytes) ->
            BrushBundleItem(key.substringAfter('/')) { bytes.inputStream() }
        }
        val settings = ReverieBrushManifest.encode(manifest)
        val attribution = if (credits.length() == 0) null else {
            JSONObject().put("schema", 1).put("presets", credits).toString().encodeToByteArray()
        }
        atomicWrite(file, target) { stream ->
            BrushBundleArchive.write(
                stream, details.title, details.title, items, folder("brushes"), folder("patterns"),
                author = details.author.ifBlank { authors.joinToString(", ") }, description = details.description,
                groups = groups, credits = attribution, settings = settings,
            )
        }
    }

    fun inspect(files: List<File>, capacity: Int): DesktopBundleCatalog =
        DesktopBundleCatalog.inspect(files, capacity, assets)
}

/** Preserve inherited surfaces, automatic secondary shapes and assigned but currently disabled assets. */
private fun StudioStamp.bindAssets(bind: (Boolean, String) -> String): StudioStamp {
    val current = preset ?: return this
    return copy(preset = current.copy(surface = current.surface?.bindAssets(bind)))
}

internal fun RasterSurface.bindAssets(bind: (Boolean, String) -> String) = copy(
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

// Local workbench edits include the input profile. Packages keep this in the Android manifest.
private const val LOCAL_INPUT_PREFIX = "RPT10."

/** The settings block excludes the immutable GIH reference. Ordinary brushes keep their RPT6 encoding. */
internal fun DesktopTipSettings.encodeSettings(): String {
    val bytes = ByteArrayOutputStream()
    val version = preset.settingsVersion
    DataOutputStream(bytes).use { DesktopStampRecord.write(it, version, this) }
    val header = when (version) {
        DesktopStampRecord.RPT16 -> PortableStampRecord.HATCH_PREFIX
        DesktopStampRecord.RPT15 -> PortableStampRecord.SKETCH_PREFIX
        DesktopStampRecord.RPT14 -> PortableStampRecord.TANGENT_PREFIX
        DesktopStampRecord.RPT13 -> PortableStampRecord.MOTION_PREFIX
        DesktopStampRecord.RPT12 -> PortableStampRecord.TILT_PREFIX
        DesktopStampRecord.RPT11 -> PortableStampRecord.SMUDGE_PREFIX
        DesktopStampRecord.RPT10 -> LOCAL_INPUT_PREFIX
        DesktopStampRecord.RPT9 -> PortableStampRecord.CURVE_PREFIX
        DesktopStampRecord.RPT8 -> PortableStampRecord.EXTENDED_PREFIX
        else -> ""
    }
    return header + Base64.getEncoder().encodeToString(bytes.toByteArray())
}

internal fun decodeStampSettings(name: String, encoded: String): DesktopTipSettings {
    valid(name == name.trim() && name.isNotEmpty() && name.length <= StudioStamps.MAX_NAME_LENGTH)
    valid(name.none { it.isISOControl() })
    valid(encoded.length in 1..PortableStampRecord.settingLimit(encoded))
    val version = when {
        encoded.startsWith(PortableStampRecord.HATCH_PREFIX) -> DesktopStampRecord.RPT16
        encoded.startsWith(PortableStampRecord.SKETCH_PREFIX) -> DesktopStampRecord.RPT15
        encoded.startsWith(PortableStampRecord.TANGENT_PREFIX) -> DesktopStampRecord.RPT14
        encoded.startsWith(PortableStampRecord.MOTION_PREFIX) -> DesktopStampRecord.RPT13
        encoded.startsWith(PortableStampRecord.TILT_PREFIX) -> DesktopStampRecord.RPT12
        encoded.startsWith(PortableStampRecord.SMUDGE_PREFIX) -> DesktopStampRecord.RPT11
        encoded.startsWith(LOCAL_INPUT_PREFIX) -> DesktopStampRecord.RPT10
        encoded.startsWith(PortableStampRecord.CURVE_PREFIX) -> DesktopStampRecord.RPT9
        encoded.startsWith(PortableStampRecord.EXTENDED_PREFIX) -> DesktopStampRecord.RPT8
        else -> DesktopStampRecord.RPT6
    }
    val content = if (version >= DesktopStampRecord.RPT8) encoded.substringAfter('.') else encoded
    return DataInputStream(Base64.getDecoder().decode(content).inputStream()).use { input ->
        val fields = DesktopStampRecord.read(input, version, name)
        valid(version == fields.preset.settingsVersion)
        valid(input.read() == -1)
        valid(fields.spacing in StudioStamps.SPACING && fields.angle in StudioStamps.ANGLE)
        valid(fields.scatter in StudioStamps.SCATTER && fields.preset?.valid != false)
        fields
    }
}
