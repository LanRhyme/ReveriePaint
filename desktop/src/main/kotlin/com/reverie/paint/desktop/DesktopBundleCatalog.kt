// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.hash
import com.reverie.paint.desktop.DesktopBrushAssetStore.Companion.resourceKey
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.PortableStampRecord
import com.reverie.paint.model.ReverieBrushManifest
import com.reverie.paint.studio.DefaultStampInput
import com.reverie.paint.studio.StudioBrushPackChoice
import com.reverie.paint.studio.StudioBrushPackKind
import com.reverie.paint.studio.StudioStamps
import java.io.File
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.roundToInt
import org.json.JSONObject

internal val portableBrushFormats = listOf(ReverieBrushManifest.EXT, "kpp", "bundle", "zip")

/** Keep names and identities in the picker. No open files, images or parsed XML survive inspection. */
internal class DesktopBundleCatalog private constructor(
    private val packs: List<Pack>,
    private val assets: DesktopBrushAssets,
    override val capacity: Int,
) : DesktopStampCatalog {
    private class Pack(
        val version: FileVersion, val digest: String?, val checksums: Map<String, Long>,
        val entries: List<Entry>, val skipped: Int,
    )

    private class Entry(
        val path: String, val choice: StudioBrushPackChoice,
        val kppDigest: String? = null,
    )

    override val choices = packs.flatMap { pack -> pack.entries.map { it.choice } }

    override fun prepare(selected: Set<Int>?): PreparedStamps = fileIO(FileError.DAMAGED) {
        checkSelection(selected)
        val budget = BundleReadBudget()
        val images = DesktopBrushAssetStore.PresetImages()
        val brushes = mutableListOf<StampSource>()
        val versions = mutableListOf<FileVersion>()
        var offset = 0
        var skipped = packs.sumOf { it.skipped }
        var approximate = 0
        for (pack in packs) {
            val subset = pack.entries.filterIndexed { index, _ -> selected == null || index + offset in selected }
            offset += pack.entries.size
            if (subset.isEmpty()) continue
            pack.version.checkCurrent()
            DesktopBrushArchive.openPresets(pack.version.path.toFile()) { source ->
                fun read(path: String) = budget.read(source, path)
                val manifest = source.manifest(::read)
                if (manifest?.let(::hash) != pack.digest || source.assetChecksums != pack.checksums) {
                    fail(FileError.CHANGED)
                }
                val settings = manifest?.let(ReverieBrushManifest::decode)
                val decoder = BundleDecoder(assets, images, ::read)
                val pixels = DesktopKppImages(source.paths, ::read, images)
                for (entry in subset) {
                    val bytes = read(entry.path)
                    val controls = settings?.getJSONObject(entry.path)
                    if (entry.kppDigest == null) {
                        val record = stamp(checkNotNull(controls))
                        valid(hash(bytes) == record.presetDigest)
                        brushes += decoder.decode(record).withInput(controls)
                        continue
                    }
                    if (hash(bytes) != entry.kppDigest) fail(FileError.CHANGED)
                    val preset = DesktopKppPreset.read(bytes, budget.kpp) ?: fail(FileError.CHANGED)
                    try {
                        brushes += pixels.decode(preset, entry.choice.name).withInput(controls)
                        approximate++
                    } catch (failure: FileFailure) {
                        // Missing dependencies and unsupported formats skip just this approximation.
                        // Broken images, stale files and invalid exact records abort before anything is installed.
                        if (failure.issue != FileError.FEATURES) throw failure
                        skipped++
                    }
                }
            }
            versions += pack.version
        }
        supported(brushes.isNotEmpty())
        val batch = StampImport.prepareBrushes(brushes)
        versions.forEach { it.checkCurrent() }
        PreparedStamps(batch, skipped, images, approximate)
    }

    companion object {
        private fun stamp(entry: JSONObject): PortableStampRecord {
            val record = entry.optJSONObject("stamp") ?: fail(FileError.DAMAGED)
            supported(PortableStampRecord.supports(record))
            return PortableStampRecord.decode(record) ?: fail(FileError.DAMAGED)
        }

        fun inspect(files: List<File>, capacity: Int, assets: DesktopBrushAssets) = fileIO(FileError.DAMAGED) {
            if (capacity !in 1..StudioStamps.MAX_STAMPS || files.size !in 1..StudioStamps.MAX_STAMPS) {
                fail(FileError.LIMIT)
            }
            val budget = BundleReadBudget()
            val packs = files.map { file ->
                if (file.extension.lowercase() !in portableBrushFormats) fail(FileError.EXTENSION)
                val version = FileVersion.observe(file)
                val pack = DesktopBrushArchive.openPresets(file) { source ->
                    inspectPack(file, version, source, budget)
                }
                version.checkCurrent()
                pack
            }
            supported(packs.any { it.entries.isNotEmpty() })
            DesktopBundleCatalog(packs, assets, capacity)
        }

        private fun inspectPack(
            file: File, version: FileVersion, source: DesktopBrushArchive.Source, budget: BundleReadBudget,
        ): Pack {
            val manifest = source.manifest { budget.read(source, it) }
            if (file.extension.equals(ReverieBrushManifest.EXT, true)) valid(manifest != null)
            val settings = manifest?.let(ReverieBrushManifest::decode)
            val paths = source.paths.filter { path ->
                (path.endsWith(".kpp", true) || path.endsWith(".myb", true)) &&
                    ('/' !in path || path.startsWith("paintoppresets/", true))
            }
            valid(paths.isNotEmpty() && (settings == null || paths.size == settings.length()))
            budget.claim(paths.size)
            val native = settings?.keys()?.asSequence()?.any { settings.getJSONObject(it).has("stamp") } == true
            // A pure desktop export always has records for every entry. Android may mix exact returns
            // and edited presets in a single selection, each with its own per-preset credits entry.
            val credits by lazy {
                if (BrushBundleArchive.CREDITS_PATH !in source.paths) null else {
                    val bytes = budget.read(source, BrushBundleArchive.CREDITS_PATH)
                    JSONObject(bytes.decodeToString()).getJSONObject("presets")
                }
            }
            val entries = paths.mapIndexedNotNull { index, path ->
                val entry = settings?.getJSONObject(path)
                if (entry != null) valid(entry.optJSONObject("controls") != null)
                val pressure = entry?.getJSONObject("controls")?.optBoolean("pressureEnabled", true) ?: true
                if (entry?.has("stamp") == true) {
                    supported(path.startsWith("paintoppresets/") && path.endsWith(".kpp", true))
                    valid(path.count { it == '/' } == 1)
                    val fields = stamp(entry).tipSettings()
                    val diameter = fields.preset?.diameter?.roundToInt()
                    val kind = if (diameter == null && pressure) StudioBrushPackKind.Tip else StudioBrushPackKind.Preset
                    val choice = StudioBrushPackChoice(fields.name, file.name, index + 1, diameter, kind)
                    Entry(path, choice)
                } else {
                    if (native) supported(credits?.has(path) == true)
                    if (path.endsWith(".myb", true) || entry?.has("desktop") == true) return@mapIndexedNotNull null
                    val bytes = budget.read(source, path)
                    val preset = DesktopKppPreset.read(bytes, budget.kpp) ?: return@mapIndexedNotNull null
                    val name = DesktopKppPreset.displayName(path)
                    val choice = StudioBrushPackChoice(
                        name, file.name, index + 1, preset.diameter, StudioBrushPackKind.Pixel,
                    )
                    Entry(path, choice, hash(bytes))
                }
            }
            return Pack(version, manifest?.let(::hash), source.assetChecksums, entries, paths.size - entries.size)
        }
    }
}

private fun DesktopBrushArchive.Source.manifest(read: (String) -> ByteArray) =
    ReverieBrushManifest.PATH.takeIf { it in paths }?.let(read)

private class BundleReadBudget {
    val kpp = KppReadBudget()
    private var remaining = DesktopBrushArchive.MAX_FILE
    private var count = 0

    fun claim(entries: Int) {
        count += entries
        if (count > 4096) fail(FileError.LIMIT)
    }

    fun read(source: DesktopBrushArchive.Source, path: String) =
        source.bytes(path, remaining).also { remaining -= it.size }
}

private fun PortableStampRecord.tipSettings() = decodeStampSettings(name, settings).also { fields ->
    // The manifest is the authoritative input profile. Never let an embedded local record override it.
    valid(fields.preset?.input == null || fields.preset.input == DefaultStampInput)
}

/** Standard controls can change on Android without changing the KPP or invalidating a desktop stamp. */
private fun StampSource.withInput(entry: JSONObject?): StampSource {
    if (entry == null) return this
    val profile = readBrushInput(entry)
    val controls = entry.getJSONObject("controls")
    // Android omits default scalar fields, including its 500 px maximum. Old desktop records
    // explicitly wrote only pressureEnabled=true and used the historical 512 px manual slider.
    val legacy = entry.has("stamp") && !entry.has("input") && controls.length() == 1 &&
        controls.optBoolean("pressureEnabled", false)
    val bare = preset == null && !controls.has("maxSizeLimit")
    val input = if (legacy || bare) profile.copy(maxSizeLimit = DefaultStampInput.maxSizeLimit) else profile
    if (input == DefaultStampInput) return this
    val settings = preset ?: ImageTipPressure.preset(maxOf(tip.width, tip.height).toFloat())
    return copy(preset = settings.copy(input = input))
}

/** Decode each referenced image once per package, and stage it for a single library commit. */
private class BundleDecoder(
    private val assets: DesktopBrushAssets,
    private val images: DesktopBrushAssetStore.PresetImages,
    private val read: (String) -> ByteArray,
) {
    private val bindings = mutableMapOf<String, String>()
    private val tips = mutableMapOf<String, ImportedTip>()

    fun decode(record: PortableStampRecord): StampSource {
        val fields = record.tipSettings()
        val key = record.tip
        val pipe = key.takeIf { it.endsWith(".gih") }
        val tip = tips.getOrPut(key) {
            val bytes = read("brushes/$key")
            if (pipe != null) {
                bindings["brushes/$key"] = key
                return@getOrPut images.primaryPipe(fields.name, bytes, key).tip
            }
            valid(key == resourceKey(false, bytes))
            MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
                input.checkPng()
                readImageTip(readImage(input, true, 512, 512), fields.name)
            }
        }
        val preset = fields.preset?.let { preset ->
            preset.copy(surface = preset.surface?.bindAssets { pattern, filename ->
                val ref = if (pattern) "patterns/$filename" else "brushes/$filename"
                val label = record.labels[ref] ?: fail(FileError.DAMAGED)
                bindings.getOrPut(ref) {
                    val library = if (pattern) assets.patterns else assets.tips
                    images.resource(library, filename, read(ref), label)
                }
            })
        }
        return StampSource(
            tip.copy(name = fields.name, spacing = fields.spacing, angle = fields.angle),
            preset, fields.scatter, fields.scatterBothAxes, pipe,
        )
    }
}
