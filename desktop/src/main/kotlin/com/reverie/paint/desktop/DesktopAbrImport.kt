// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.AbrPatternReader
import com.reverie.paint.document.AbrPresetInfo
import com.reverie.paint.document.AbrPresetReader
import com.reverie.paint.document.AbrSampleReader
import com.reverie.paint.document.abrPresetName
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.studio.BrushTransfer
import com.reverie.paint.studio.PortableBrush
import com.reverie.paint.studio.RasterSurface
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.StudioStamp
import com.reverie.paint.studio.StudioStamps
import com.reverie.paint.studio.StudioState
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

private data class AbrPack(
    val presets: List<AbrPresetInfo>,
    val samples: Map<String, ImportedTip>,
    val tips: Map<String, String>,
    val patterns: Map<String, AbrPattern>,
    val scaled: Set<String>,
    val skipped: Int,
)

/** Hold only reduced coverage maps while parsing. An ABR descriptor can follow the sample section. */
private fun readAbr(
    file: File, capacity: Int, images: DesktopBrushAssetStore.PresetImages,
    mainTipAsAsset: Boolean, selection: AbrSelection? = null,
): AbrPack {
    if (capacity <= 0) fail(FileError.LIMIT)
    val original = file.abrVersion(selection?.version)
    val base = file.abrBaseName()
    val samples = mutableMapOf<String, ImportedTip>()
    val scaled = mutableSetOf<String>()
    val patterns = mutableMapOf<String, AbrPattern>()
    fun pattern(pattern: AbrPatternReader.Pattern) {
        patterns[pattern.uuid] = pattern.stage(images, base)
    }
    fun sample(sample: AbrSampleReader.Sample) {
        val tip = sample.asTip("$base ${sample.index}", requireInk = false)
        if (tip.width != sample.width || tip.height != sample.height) scaled.add(sample.uuid)
        samples[sample.uuid] = tip
    }
    val result = if (selection == null) {
        AbrPresetReader.readWithPatterns(file, base, capacity, ::pattern, ::sample)
    } else {
        val indices = selection.entries.mapTo(mutableSetOf()) { it.index }
        AbrPresetReader.readSelected(file, base, indices, capacity, ::pattern, ::sample)
    }
    original.checkCurrent()
    if (selection != null && result.presets != selection.entries.map { it.value }) fail(FileError.CHANGED)
    val presets = result.presets.mapIndexedNotNull { index, info ->
        if (!info.supportedAbrBrush()) return@mapIndexedNotNull null
        info.copy(name = abrPresetName(info.name, base, selection?.entries?.get(index)?.index ?: index))
    }
    supported(presets.isNotEmpty())
    val referenced = presets.mapNotNullTo(mutableSetOf()) { it.tipUuid }
    valid(samples.keys.containsAll(referenced))
    val needed = presets.mapNotNullTo(mutableSetOf()) { it.dualBrush?.tipUuid }
    if (mainTipAsAsset) needed.addAll(referenced)
    val tips = mutableMapOf<String, String>()
    for ((id, tip) in samples) {
        if (id !in needed && id !in referenced) continue
        val hasInk = tip.mask.any { it != 0.toByte() }
        if (id in referenced) supported(hasInk)
        if (hasInk && id in needed) tips[id] = images.tip(tip)
    }
    return AbrPack(
        presets, samples.filterKeys { it in referenced }, tips, patterns, scaled,
        result.skipped + result.presets.size - presets.size,
    )
}

private class AbrNames(existing: List<String> = emptyList()) {
    private val taken = existing.mapTo(mutableSetOf()) { it.lowercase() }

    fun claim(value: String): String {
        val clean = value.filterNot { it.isISOControl() }.trim().ifBlank { "Brush" }
        var index = 1
        while (true) {
            val suffix = if (index == 1) "" else " ($index)"
            val name = clean.take(BrushCatalog.MAX_NAME - suffix.length)
                .dropLastWhile { it.isHighSurrogate() }.trimEnd() + suffix
            valid(BrushCatalog.validName(name))
            if (taken.add(name.lowercase())) return name
            index++
        }
    }
}

/** The full engine starts with a known pixel preset. Validate all changes before publishing any PNG. */
internal fun readAbrBrushes(file: File, capacity: Int, assets: DesktopBrushAssets): BrushTransfer =
    fileIO(FileError.DAMAGED) {
        val images = DesktopBrushAssetStore.PresetImages()
        val pack = readAbr(file, capacity, images, mainTipAsAsset = true)
        val names = AbrNames()
        var approximate = 0
        val brushes = pack.presets.map { info ->
            val tip = info.tipUuid?.let(pack.tips::getValue)
            val mapped = abrSettings(info, tip, info.abrSurface(pack.tips, pack.patterns)) ?: fail(FileError.FEATURES)
            if (mapped.approximate || info.tipUuid in pack.scaled) approximate++
            val settings = mapped.settings
            val encoded = DesktopBrushRecord.encode(settings)
            valid(DesktopBrushRecord.decode(ABR_FACTORY_PRESET, encoded) != null)
            PortableBrush(
                BrushCopy(names.claim(info.name), ABR_FACTORY_PRESET), settings, BrushGroupIds.IMPORTED,
                importedDefaults = settings,
            )
        }
        lateinit var transfer: BrushTransfer
        images.install(assets) { tips, patterns ->
            transfer = BrushTransfer(brushes, tips, patterns, approximate, pack.skipped)
        }
        transfer
    }

internal class AbrStamps(
    val batch: StampImport, val skipped: Int, private val images: DesktopBrushAssetStore.PresetImages,
) {
    fun commit(
        assets: DesktopBrushAssets, store: DesktopStampStore, existing: List<StudioStamp>,
    ): (StudioState) -> Unit {
        lateinit var publish: (StudioState) -> Unit
        images.install(assets) { tips, patterns ->
            val install = store.commitImport(existing, batch) ?: fail(FileError.LIMIT)
            publish = { state ->
                state.presets.customMaskTips = state.presets.customMaskTips + tips
                state.presets.customPatterns = state.presets.customPatterns + patterns
                install(state.stamps)
            }
        }
        return publish
    }
}

/** The portable renderer has no KPP catalog. Stage the entire selection before touching the stamp library. */
internal fun readAbrStamps(files: List<File>, existing: List<String>): AbrStamps =
    DesktopAbrCatalog.inspect(files, existing).prepare()

internal fun prepareAbrStamps(sources: List<AbrSelection>, existing: List<String>, skipped: Int): AbrStamps {
    val capacity = StudioStamps.MAX_STAMPS - existing.size
    val names = AbrNames(existing)
    val brushes = mutableListOf<StampSource>()
    val images = DesktopBrushAssetStore.PresetImages()
    for (source in sources) {
        val pack = readAbr(source.file, capacity - brushes.size, images, mainTipAsAsset = false, selection = source)
        for (info in pack.presets) {
            val name = names.claim(info.name)
            val sample = info.tipUuid?.let(pack.samples::getValue)
            brushes += info.stampSource(name, sample, info.abrSurface(pack.tips, pack.patterns))
        }
    }
    return AbrStamps(StampImport.prepareBrushes(brushes), skipped, images)
}

private fun AbrPresetInfo.stampSource(name: String, sample: ImportedTip?, surface: RasterSurface?): StampSource {
    valid(isComputed == (sample == null))
    val width = sample?.width ?: 512
    val height = ((sample?.height ?: width) * brushRatio).roundToInt().coerceAtLeast(1)
    val mask = if (sample == null) {
        roundMask(width, height, hardness)
    } else {
        val scaled = resizeMask(sample.mask, width, sample.height, width, height)
        if (!flipX && !flipY) scaled else ByteArray(scaled.size) { index ->
            val x = if (flipX) width - 1 - index % width else index % width
            val y = if (flipY) height - 1 - index / width else index / width
            scaled[y * width + x]
        }
    }
    supported(mask.any { it != 0.toByte() })
    // The portable engine emits the requested number of dabs itself. Keep the step size independent.
    val spacing = stampSpacing().toFloat().coerceIn(StudioStamps.SPACING)
    val tip = ImportedTip(name, width, height, mask, spacing, brushAngle)
    val preset = StampPreset(
        brushDiameter.toFloat(), toolOpacity.toFloat(), toolFlow.toFloat(),
        if (pressureSize) minDiameterRatio.toFloat() else 1f,
        if (pressureOpacity) opacityMin.toFloat() else 1f,
        if (pressureFlow) flowMin.toFloat() else 1f,
        StampVariation(
            roundnessMinimum = if (pressureRoundness) minRoundness.toFloat() else 1f,
            sizeJitter = sizeJitter.coerceAtMost(1.0 - minDiameterRatio).toFloat(),
            angleJitter = angleJitter.toFloat(),
            roundnessJitter = roundnessJitter.coerceAtMost(1.0 - minRoundness).toFloat(),
            opacityJitter = opacityJitter.coerceAtMost(1.0 - opacityMin).toFloat(),
            flowJitter = flowJitter.coerceAtMost(1.0 - flowMin).toFloat(),
            scatterCount = scatterCount,
            scatterPressure = scatterPressure,
            followDirection = followDirection,
            flipXJitter = flipXJitter,
            flipYJitter = flipYJitter,
            color = colorDynamics?.let { dynamics ->
                // Portable dabs support real random mixing. A pressure or unsupported driver
                // must never be baked into the RGB of the imported brush.
                val mix = when (dynamics.fgBgControl) {
                    0, 2 -> dynamics.secondaryMix.toFloat()
                    else -> 0f
                }
                StampColor(
                    dynamics.hueJitter.toFloat(), dynamics.satJitter.toFloat(), dynamics.valJitter.toFloat(),
                    mix, pressureMix = dynamics.fgBgControl == 2,
                )
            } ?: StampColor.None,
        ),
        surface,
    )
    return StampSource(tip, preset, scatter.toFloat().coerceIn(StudioStamps.SCATTER), scatterBothAxes)
}

/** Approximate the computed brush with a solid centre and a smooth falloff to a one-pixel edge. */
private fun roundMask(width: Int, height: Int, hardness: Double): ByteArray {
    val fade = maxOf(1.0 - hardness, 2.0 / minOf(width, height))
    return ByteArray(width * height) { index ->
        val x = (index % width + .5) * 2.0 / width - 1.0
        val y = (index / width + .5) * 2.0 / height - 1.0
        val distance = sqrt(x * x + y * y)
        val coverage = ((1.0 - distance) / fade).coerceIn(0.0, 1.0)
        (255 * coverage * coverage * (3.0 - 2.0 * coverage)).roundToInt().toByte()
    }
}
