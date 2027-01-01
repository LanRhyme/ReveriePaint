// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.core.brushstore.BrushDiagnostics
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushImportPipeline
import com.reverie.paint.core.brushstore.PresetReadback
import com.reverie.paint.core.brushstore.ResourceStore
import com.reverie.paint.document.abrPresetName
import java.io.File
import java.io.IOException
import org.json.JSONException

/** One streaming ABR import. Only the thumbnails from the parser and the registered filenames survive decoding. */
internal class AbrBrushImport(
    private val filename: String,
    targetGroup: String?,
    private val store: ResourceStore,
) {
    private val pack = filename.substringBeforeLast('.').trim().ifBlank { "ABR" }
    val group = sequenceOf(targetGroup, pack).filterNotNull().map { canonicalBrushGroupId(it.trim()) }
        .firstOrNull { it.isNotBlank() && it !in BrushGroupIds.PINNED } ?: BrushGroupIds.IMPORTED
    private val suffix = pack.fileLabel(32) + ".abr"
    private val prefix = pack.replace(Regex("""[^\w\u4e00-\u9fa5]"""), "_").take(32)
    private val tips = mutableMapOf<String, String>()
    private val ambiguousTips = mutableSetOf<String>()
    private val patterns = mutableMapOf<String, ResourceStore.Ref>()

    // The digest covers density samples only. The same byte stream can describe different shapes.
    private data class Shape(val width: Int, val height: Int, val digest: String)
    private val shapes = mutableMapOf<Shape, String>()

    fun registerTip(tip: AbrParser.AbrDecodedTip) {
        val id = tip.uuid
        if (id.isBlank() || id in ambiguousTips) return
        val key = Shape(tip.width, tip.height, tip.sha256.ifBlank { AbrParser.computeSha256(tip.data) })
        val previous = tips[id]
        if (previous != null) {
            // Once an id has described two shapes, later repeats cannot disambiguate either brush.
            if (previous != shapes[key]) {
                tips.remove(id)
                ambiguousTips.add(id)
            }
            return
        }
        tips[id] = shapes.getOrPut(key) {
            store.registerPng(ResourceStore.Kind.TIP, "${prefix}_tip_${tip.index}.png") {
                AbrParser.writeTipPng(it, tip)
            }.file
        }
    }

    fun registerPattern(pattern: AbrParser.AbrPatternResource) {
        if (pattern.uuid.isNotEmpty()) {
            patterns.putAll(AbrPresetConverter.registerPatterns(listOf(pattern), store, prefix))
        }
    }

    /** Skip unresolved sampled brushes instead of silently turning them into unrelated or round brushes. */
    suspend fun install(
        parsed: AbrParser.AbrParseResult,
        presetDir: File,
        policy: AbrBlendModes.Policy,
        progress: suspend (Int) -> Unit = {},
    ): List<BrushIdentity.Entry> {
        parsed.patterns.filterNot { it.uuid in patterns }.forEach(::registerPattern)
        val byUuid = parsed.tips.associateBy { it.uuid }
        val byIndex = parsed.tips.associateBy { it.index }
        val names = BrushIdentity.DisplayNames(BrushImportPipeline.takenNames(presetDir))
        val installed = ArrayList<BrushIdentity.Entry>()
        for ((index, preset) in parsed.presets.withIndex()) {
            val tip = AbrParser.matchTipForPreset(preset, byUuid, byIndex, parsed.tips)
            val uuid = preset.tipUuid.takeUnless { preset.isComputed }
            val dual = preset.dualBrush?.tipUuid
            val missing = !preset.isComputed && (uuid.isNullOrBlank() || tip?.uuid != uuid || uuid !in tips)
            if (missing || dual != null && dual !in tips) {
                BrushDiagnostics.log("import_skipped", "name" to preset.name, "reason" to "missing ABR tip")
            } else {
                // 200 + " (" + 32 + ") " + up to ten digits + ".kpp.tmp" fits a 255-byte component.
                val base = abrPresetName(preset.name, group, index).fileLabel(200)
                val name = names.reserve(base, suffix)
                try {
                    val converted = AbrPresetConverter.convert(
                        preset, name, tip, tips[uuid].orEmpty(), tips, pack, patternRefs = patterns, policy = policy,
                    )
                    val id = BrushImportPipeline.importAbr(
                        name, converted.kppBytes, AbrPresetConverter.abrParamsJson(preset),
                        AbrPresetConverter.CONVERTER_VERSION, filename, presetDir,
                        PresetReadback.baselineJson(converted.bp), policy.name,
                    )
                    BrushIdentity.entry(id)?.let(installed::add)
                } catch (e: Exception) {
                    if (e !is IOException && e !is JSONException && e !is IllegalArgumentException) throw e
                    BrushDiagnostics.log("import_skipped", "name" to name, "reason" to e.javaClass.simpleName)
                }
            }
            progress(index + 1)
        }
        return installed
    }

    private fun String.fileLabel(limit: Int): String {
        val label = replace(UNSAFE, "_").trimStart { it == '.' || it.isWhitespace() }.trimEnd().ifBlank { "ABR" }
        val bytes = label.toByteArray()
        if (bytes.size <= limit) return label
        var end = limit
        while (bytes[end].toInt() and 0xc0 == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8).trimEnd()
    }

    private companion object {
        val UNSAFE = Regex("""[\\/:*?"<>|\p{Cc}]""")
    }
}
