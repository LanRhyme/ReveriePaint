// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.core.brushstore.BrushDiagnostics
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushImportPipeline
import com.reverie.paint.core.brushstore.PresetReadback
import com.reverie.paint.core.brushstore.ResourceStore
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
    private val patterns = mutableMapOf<String, ResourceStore.Ref>()

    // The digest covers density samples only. The same byte stream can describe different shapes.
    private data class Shape(val width: Int, val height: Int, val digest: String)
    private val shapes = mutableMapOf<Shape, String>()

    fun registerTip(tip: AbrParser.AbrDecodedTip) {
        val key = tip.sha256.takeIf { it.isNotBlank() }?.let { Shape(tip.width, tip.height, it) }
        val file = key?.let(shapes::get) ?: store.register(
            AbrParser.encodeTipPng(tip), ResourceStore.Kind.TIP, "${prefix}_tip_${tip.index}.png",
        ).file.also { if (key != null) shapes[key] = it }
        tips[tip.uuid] = file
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
            val missing = uuid != null && (tip?.uuid != uuid || uuid !in tips)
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

/**
 * ABR 预设的落盘名。
 *
 * Photoshop 给很多 ABR 包的笔刷名就是纯数字 ("1"、"2"、"3"…)，Krita 自己的
 * 资源名也是把包名拼在前面 (`brushes_by_mar_ka_d338ela_2`)。裸数字名有两个
 * 实际问题: 用户在笔刷列表里完全认不出这是哪个包; 再导入第二个同命名的包
 * 会走重名兜底变成 "1_2"、"2_2"，越导越乱。
 *
 * 所以纯数字名补包名前缀，自带描述的名字（"Round 10 Hardness 80%"）保持原样。
 */
internal fun abrPresetName(rawName: String, packBaseName: String, index: Int): String {
    val trimmed = rawName.trim()
    if (trimmed.isBlank()) return "$packBaseName ${index + 1}"
    val hasLetter = trimmed.any { it.isLetter() }
    return if (hasLetter) trimmed else "${packBaseName}_$trimmed"
}
