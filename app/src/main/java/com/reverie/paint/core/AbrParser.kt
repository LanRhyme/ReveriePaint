/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.document.AbrPatternReader
import com.reverie.paint.document.AbrPresetMapping
import com.reverie.paint.document.AbrSampleReader
import com.reverie.paint.document.AbrSampleReader.Companion.decodePackBitsRaw
import com.reverie.paint.document.AbrSampleReader.Companion.plausibleTipDimensions
import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.ProjectIssue
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel

/**
 * Pure Kotlin streaming parser for Adobe Photoshop .abr brush collection files.
 * Supports:
 * - Version 1 & 2 (Photoshop 1.0 - 6.0 sampled & computed brushes)
 * - Version 6+ (Photoshop 7.0 - CC 2026, 8BIM 'samp' and 'desc' ActionDescriptor blocks)
 * - PackBits RLE scanline decoding
 * - Deep parameter mapping (diameter, spacing, angle, roundness, scatter, pressure dynamics)
 * - Pure Kotlin RGBA PNG encoding for brush tips and preset preview thumbnails
 */
object AbrParser {

    data class AbrDecodedTip(
        val uuid: String,
        val index: Int,
        val width: Int,
        val height: Int,
        val depth: Int = 8,
        val data: ByteArray = ByteArray(0), // width * height bytes of 8-bit density (0 = empty, 255 = opaque)
        val thumbnail: ByteArray? = null, // Small downscaled density map for lightweight preview generation
        val thumbWidth: Int = 0,
        val thumbHeight: Int = 0,
        val sha256: String = "",
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AbrDecodedTip) return false
            return uuid == other.uuid && index == other.index && width == other.width &&
                height == other.height && depth == other.depth && data.contentEquals(other.data) &&
                (thumbnail == null && other.thumbnail == null || thumbnail != null && other.thumbnail != null && thumbnail.contentEquals(other.thumbnail)) &&
                thumbWidth == other.thumbWidth && thumbHeight == other.thumbHeight && sha256 == other.sha256
        }

        override fun hashCode(): Int {
            var result = uuid.hashCode()
            result = 31 * result + index
            result = 31 * result + width
            result = 31 * result + height
            result = 31 * result + depth
            result = 31 * result + data.contentHashCode()
            result = 31 * result + (thumbnail?.contentHashCode() ?: 0)
            result = 31 * result + thumbWidth
            result = 31 * result + thumbHeight
            result = 31 * result + sha256.hashCode()
            return result
        }
    }

    typealias AbrDualBrushInfo = com.reverie.paint.document.AbrDualBrushInfo
    typealias AbrTextureInfo = com.reverie.paint.document.AbrTextureInfo
    typealias AbrColorDynamicsInfo = com.reverie.paint.document.AbrColorDynamicsInfo
    typealias AbrPresetInfo = com.reverie.paint.document.AbrPresetInfo

    data class AbrPatternResource(
        val uuid: String,
        val name: String,
        val pngBytes: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AbrPatternResource) return false
            return uuid == other.uuid && name == other.name && pngBytes.contentEquals(other.pngBytes)
        }

        override fun hashCode(): Int {
            var result = uuid.hashCode()
            result = 31 * result + name.hashCode()
            result = 31 * result + pngBytes.contentHashCode()
            return result
        }
    }

    data class AbrParseResult(
        val version: Int,
        val subversion: Int,
        val tips: List<AbrDecodedTip>,
        val presets: List<AbrPresetInfo>,
        val patterns: List<AbrPatternResource> = emptyList(),
        /** 笔刷描述符超出解析预算，不能把缺失参数的笔尖当成完整预设。 */
        val tooLarge: Boolean = false,
    )

    /**
     * 单个画笔包允许导入的最大字节数。
     *
     * ABR 会被整体读进内存解析, 而 Android 的 Java 堆上限通常只有 512MB; 线上有 130MB /
     * 343MB 的单次分配直接把进程打崩 (b90269b9e4 / 1692c1904d)。64MB 足够覆盖绝大多数
     * 商店画笔包, 再大的包请用户先在桌面端拆分。
     */
    @Deprecated("Use AbrSource or File/FileChannel overloads without memory limit")
    const val MAX_IMPORT_BYTES = 64L * 1024 * 1024

    /**
     * Highest ABR version this parser accepts.
     *
     * Versions after v6 only mean Photoshop added new features; the `8BIM` section skeleton
     * (`samp` / `desc`) is unchanged, so the version check is widened to a range instead of
     * enumerating versions one by one. Photoshop exports made after CS6 are mostly v7~v10,
     * and the earlier `6 ->` branch rejected all of them outright. A genuinely incompatible
     * version still yields an empty result (the caller falls back) rather than throwing.
     */
    const val MAX_SUPPORTED_VERSION = AbrSampleReader.MAX_SUPPORTED_VERSION

    internal const val MAX_RESYNC_SCAN_BYTES = 64L * 1024L

    /**
     * Pairs an ABR preset with one of the parsed tips.
     *
     * **Only sampled (bitmap) brushes should bind a tip.** Photoshop's computed brushes have no
     * tip resource — their shape is described by diameter / roundness / hardness. The `samp`
     * section only stores sampled tips and computed presets carry no `sampledData` in `desc`,
     * so their [AbrPresetInfo.tipUuid] is null.
     *
     * The previous expression unconditionally fell back through
     * `tipsByUuid[uuid] ?: tipsByIndex[tipIndex] ?: tips.first()`, while a computed preset's
     * `tipIndex` happens to be filled with "list index + 1" — so **every computed preset got
     * bound to an unrelated sampled tip**. Measured on a real pack (375 tips / 493 presets),
     * 47 presets were affected. The damage is not limited to a wrong thumbnail: the emitted
     * .kpp turns into a `png_brush` pointing at someone else's tip, so the actual stroke is wrong.
     *
     * A missing sampledData reference must not fall back to another brush. Descriptor order can
     * differ from sample order, and malformed samples may have been skipped. Legacy and anonymous
     * samples receive matching synthetic IDs when their own fallback presets are created.
     */
    fun matchTipForPreset(
        preset: AbrPresetInfo,
        tipsByUuid: Map<String, AbrDecodedTip>,
        tipsByIndex: Map<Int, AbrDecodedTip>,
        allTips: List<AbrDecodedTip>,
    ): AbrDecodedTip? {
        val id = preset.tipUuid ?: return null
        if (preset.isComputed || id.isBlank()) return null
        val tip = tipsByUuid[id] ?: tipsByIndex[preset.tipIndex] ?: allTips.getOrNull(preset.tipIndex - 1)
        return tip?.takeIf { it.uuid == id }
    }

    fun computeSha256(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val digest = md.digest(data)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(Integer.toHexString(v))
        }
        return sb.toString()
    }

    fun parse(
        file: File,
        basePackName: String = "ABR",
        onPatternDecoded: ((AbrPatternResource) -> Unit)? = null,
        onTipDecoded: ((AbrDecodedTip) -> Unit)? = null,
    ): AbrParseResult {
        if (!file.isFile || file.length() < 4L) {
            return AbrParseResult(0, 0, emptyList(), emptyList())
        }
        return AbrSource.fromFile(file).use { source ->
            parseSource(source, basePackName, onPatternDecoded, onTipDecoded)
        }
    }

    fun parse(
        channel: FileChannel,
        basePackName: String = "ABR",
        onPatternDecoded: ((AbrPatternResource) -> Unit)? = null,
        onTipDecoded: ((AbrDecodedTip) -> Unit)? = null,
    ): AbrParseResult {
        if (channel.size() < 4L) {
            return AbrParseResult(0, 0, emptyList(), emptyList())
        }
        return AbrSource.fromChannel(channel).use { source ->
            parseSource(source, basePackName, onPatternDecoded, onTipDecoded)
        }
    }

    internal fun parse(
        source: AbrSource,
        basePackName: String = "ABR",
        onPatternDecoded: ((AbrPatternResource) -> Unit)? = null,
        onTipDecoded: ((AbrDecodedTip) -> Unit)? = null,
    ): AbrParseResult = parseSource(source, basePackName, onPatternDecoded, onTipDecoded)

    /**
     * Parses an ABR stream into decoded tips and preset configurations.
     * If [onTipDecoded] is provided, each decoded tip is dispatched immediately and
     * the in-memory tip stores a lightweight thumbnail instead of the full raw pixel array,
     * drastically reducing peak heap memory usage to prevent OOM on large ABR files.
     */
    fun parse(
        input: InputStream,
        basePackName: String = "ABR",
        onTipDecoded: ((AbrDecodedTip) -> Unit)? = null,
    ): AbrParseResult = parse(input, -1L, basePackName, onTipDecoded)

    /**
     * 带长度提示的解析入口: 已知长度时一次分配到位, 避免 `readBytes()` 的双份峰值。
     * [sizeHint] <= 0 表示未知。
     */
    fun parse(
        input: InputStream,
        sizeHint: Long,
        basePackName: String = "ABR",
        onTipDecoded: ((AbrDecodedTip) -> Unit)? = null,
    ): AbrParseResult {
        if (input is java.io.FileInputStream) {
            return parse(input.channel, basePackName, onPatternDecoded = null, onTipDecoded = onTipDecoded)
        }
        val bytes = input.readBytes()
        if (bytes.size < 4) {
            return AbrParseResult(0, 0, emptyList(), emptyList())
        }
        return AbrSource.fromBytes(bytes).use { source ->
            parseSource(source, basePackName, onPatternDecoded = null, onTipDecoded = onTipDecoded)
        }
    }

    private fun parseSource(
        source: AbrSource,
        basePackName: String,
        onPatternDecoded: ((AbrPatternResource) -> Unit)?,
        onTipDecoded: ((AbrDecodedTip) -> Unit)?,
    ): AbrParseResult {
        val patterns = mutableListOf<AbrPatternResource>()
        val result = readBrushes(source, basePackName, onTipDecoded) { pattern ->
            val png = PngChunks.encodeImage(pattern.width, pattern.height, 0, pattern.data)
            val resource = AbrPatternResource(pattern.uuid, pattern.name, png)
            if (onPatternDecoded != null) onPatternDecoded(resource) else patterns.add(resource)
        }
        return if (patterns.isEmpty() || result.tooLarge) result else result.copy(patterns = patterns)
    }

    /** Importers can stream gray rows straight to storage without retaining a second, compressed image. */
    internal fun readBrushes(
        source: AbrSource,
        basePackName: String,
        onTipDecoded: ((AbrDecodedTip) -> Unit)?,
        onPattern: (AbrPatternReader.Pattern) -> Unit,
    ): AbrParseResult {
        if (source.size < 4L) {
            return AbrParseResult(0, 0, emptyList(), emptyList())
        }
        val version = source.u16(0L)
        return when (version) {
            1, 2 -> parseVersion12(source, version, basePackName, onTipDecoded)
            in 6..MAX_SUPPORTED_VERSION -> parseVersion6(source, basePackName, onPattern, onTipDecoded)
            else -> AbrParseResult(version, 0, emptyList(), emptyList())
        }
    }

    /**
     * 只读出 v6+ 文件的 `desc` 根描述符（不解 samp 位图），供键覆盖审计工具使用。
     * 非 v6+、无 desc 或解析失败返回 null；不影响导入链路。
     */
    internal fun readDescriptorRoot(bytes: ByteArray): ActionDescriptorNode? =
        AbrSource.fromBytes(bytes).use { readDescriptorRoot(it) }

    internal fun readDescriptorRoot(source: AbrSource): ActionDescriptorNode? {
        if (source.size < 12L) return null
        val version = source.u16(0L)
        if (version !in 6..MAX_SUPPORTED_VERSION) return null
        var cursor = 4L
        while (cursor + 12L <= source.size) {
            if (source.readString(cursor, 4, Charsets.ISO_8859_1) != "8BIM") return null
            val key = source.readString(cursor + 4L, 4, Charsets.ISO_8859_1)
            val len = source.u32(cursor + 8L)
            val start = cursor + 12L
            val end = (start + len).coerceAtMost(source.size)
            if (key == "desc") {
                return try {
                    val c = SourceCursor(source, start, end)
                    c.readInt32()
                    readActionDescriptor(c)
                } catch (e: Exception) {
                    null
                }
            }
            cursor = if ((len and 1L) == 1L && end < source.size) end + 1L else end
        }
        return null
    }

    fun generateThumbnail(tip: AbrDecodedTip, targetSize: Int = 150): Triple<ByteArray, Int, Int> {
        val srcW = tip.width
        val srcH = tip.height
        val srcData = tip.data
        if (srcW <= 0 || srcH <= 0 || srcData.isEmpty()) return Triple(ByteArray(0), 0, 0)

        val maxDim = maxOf(srcW, srcH)
        val scale = if (maxDim > targetSize) targetSize.toDouble() / maxDim else 1.0
        val dstW = maxOf(1, (srcW * scale).toInt())
        val dstH = maxOf(1, (srcH * scale).toInt())
        val thumb = ByteArray(dstW * dstH)

        for (y in 0 until dstH) {
            val sy = ((y.toDouble() / dstH) * srcH).toInt().coerceIn(0, srcH - 1)
            for (x in 0 until dstW) {
                val sx = ((x.toDouble() / dstW) * srcW).toInt().coerceIn(0, srcW - 1)
                thumb[y * dstW + x] = srcData[sy * srcW + sx]
            }
        }
        return Triple(thumb, dstW, dstH)
    }

    // ---------------------------------------------------------------------------------------------
    // Version 1 & 2 Parser
    // ---------------------------------------------------------------------------------------------

    private fun parseVersion12(
        source: AbrSource,
        version: Int,
        basePackName: String,
        onTipDecoded: ((AbrDecodedTip) -> Unit)? = null,
    ): AbrParseResult {
        val tips = mutableListOf<AbrDecodedTip>()
        val presets = mutableListOf<AbrPresetInfo>()
        AbrSampleReader(source).readLegacy(version, basePackName) { sample ->
            val tip = keepTip(sample, onTipDecoded)
            tips.add(tip)
            presets.add(
                AbrPresetInfo(
                    name = sample.name,
                    tipUuid = tip.uuid,
                    tipIndex = tip.index,
                    diameter = maxOf(tip.width, tip.height).toDouble(),
                    spacing = sample.spacing,
                    angle = 0.0,
                    roundness = 1.0,
                )
            )
        }
        return AbrParseResult(version, 0, tips, presets)
    }

    // ---------------------------------------------------------------------------------------------
    // Version 6+ Parser (Photoshop 7.0 - CC)
    // ---------------------------------------------------------------------------------------------

    private fun parseVersion6(
        source: AbrSource,
        basePackName: String,
        onPattern: (AbrPatternReader.Pattern) -> Unit,
        onTipDecoded: ((AbrDecodedTip) -> Unit)?,
    ): AbrParseResult {
        var cursor = 0L
        val version = source.u16(cursor)
        cursor += 2L
        val subversion = source.u16(cursor)
        cursor += 2L

        val tips = mutableListOf<AbrDecodedTip>()
        val samples = AbrSampleReader(source)
        val patternReader = AbrPatternReader(source)
        var descriptorRoot: ActionDescriptorNode? = null

        val fileSize = source.size
        while (cursor + 12L <= fileSize) {
            val tag = source.readString(cursor, 4, Charsets.ISO_8859_1)
            if (tag != "8BIM") {
                if (cursor == 4L) {
                    // 非 ABR 文件在头部魔数不匹配时快速早退
                    break
                }
                // Seek to next 8BIM if possible, 有界扫描避免大文件假死
                var found = false
                val scanLimit = minOf(fileSize - 3L, cursor + MAX_RESYNC_SCAN_BYTES)
                for (p in cursor until scanLimit) {
                    if (source.get(p) == '8'.code.toByte() &&
                        source.get(p + 1L) == 'B'.code.toByte() &&
                        source.get(p + 2L) == 'I'.code.toByte() &&
                        source.get(p + 3L) == 'M'.code.toByte()
                    ) {
                        cursor = p
                        found = true
                        break
                    }
                }
                if (!found) break
                continue
            }

            val key = source.readString(cursor + 4L, 4, Charsets.ISO_8859_1)
            val sectionLen = source.u32(cursor + 8L)
            val sectionStart = cursor + 12L
            val sectionEnd = (sectionStart + sectionLen).coerceAtMost(fileSize)

            if (key == "samp") {
                samples.readSection(sectionStart, sectionEnd, subversion) { sample ->
                    tips.add(keepTip(sample, onTipDecoded))
                }
            } else if (key == "desc") {
                try {
                    val descDis = SourceCursor(source, sectionStart, sectionEnd)
                    descDis.readInt32() // descriptor version, usually 16
                    descriptorRoot = readActionDescriptor(descDis)
                } catch (e: Exception) {
                    if (e is ProjectFormatException && e.issue == ProjectIssue.LIMIT) {
                        return AbrParseResult(version, subversion, emptyList(), emptyList(), tooLarge = true)
                    }
                    runCatching { android.util.Log.w("AbrParser", "Failed to parse desc ActionDescriptor", e) }
                }
            } else if (AbrPatternReader.isSection(key)) {
                patternReader.readSection(sectionStart, sectionEnd) { pattern ->
                    try {
                        onPattern(pattern)
                    } catch (e: java.util.concurrent.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Keep importing other brushes if an optional pattern cannot be registered.
                    }
                }
            }

            cursor = if ((sectionLen and 1L) == 1L && sectionEnd < fileSize) sectionEnd + 1L else sectionEnd
        }

        val presets = mutableListOf<AbrPresetInfo>()
        if (descriptorRoot != null) {
            presets.addAll(extractPresetsFromDescriptor(descriptorRoot, tips, basePackName))
        }

        // If no presets were extracted from 'desc' (or 'desc' was missing), fallback to sampled tips
        if (presets.isEmpty() && tips.isNotEmpty()) {
            for ((idx, tip) in tips.withIndex()) {
                presets.add(
                    AbrPresetInfo(
                        name = "$basePackName ${idx + 1}",
                        tipUuid = tip.uuid,
                        tipIndex = tip.index,
                        diameter = maxOf(tip.width, tip.height).toDouble(),
                        spacing = 0.25,
                        angle = 0.0,
                        roundness = 1.0,
                    )
                )
            }
        }

        return AbrParseResult(version, subversion, tips, presets)
    }

    private fun keepTip(sample: AbrSampleReader.Sample, onTipDecoded: ((AbrDecodedTip) -> Unit)?): AbrDecodedTip {
        val tip = AbrDecodedTip(
            uuid = sample.uuid,
            index = sample.index,
            width = sample.width,
            height = sample.height,
            depth = sample.depth,
            data = sample.data,
            sha256 = computeSha256(sample.data),
        )
        if (onTipDecoded == null) return tip
        onTipDecoded(tip)
        val (thumb, width, height) = generateThumbnail(tip)
        return tip.copy(data = ByteArray(0), thumbnail = thumb, thumbWidth = width, thumbHeight = height)
    }

    // ---------------------------------------------------------------------------------------------
    // PackBits RLE Scanline Decoder
    // ---------------------------------------------------------------------------------------------

    fun decodePackBitsScanlines(bytes: ByteArray, offset: Int, height: Int, width: Int): ByteArray? =
        AbrSource.fromBytes(bytes).use {
            decodePackBitsScanlines(it, offset.toLong(), bytes.size.toLong(), height, width)
        }

    internal fun decodePackBitsScanlines(
        source: AbrSource,
        offset: Long,
        limit: Long,
        height: Int,
        width: Int,
    ): ByteArray? {
        if (height <= 0 || width <= 0 || !plausibleTipDimensions(width, height)) return null
        return decodePackBitsRaw(source, offset, limit, height, width, requireFullLines = false)
    }
    typealias ActionDescriptorNode = com.reverie.paint.document.AbrDescriptorNode
    typealias ActionDescriptorValue = com.reverie.paint.document.AbrDescriptorValue
    internal typealias SourceCursor = com.reverie.paint.document.AbrDescriptorCursor

    private fun readActionDescriptor(c: SourceCursor): ActionDescriptorNode = c.readDescriptor()

    internal fun extractPresetsFromDescriptor(
        root: ActionDescriptorNode,
        tips: List<AbrDecodedTip>,
        basePackName: String,
    ): List<AbrPresetInfo> = AbrPresetMapping(AbrBlendModes.mapping).extract(
        root, tips.associate { it.uuid to it.index }, basePackName,
    )

    // ---------------------------------------------------------------------------------------------
    // Pure Kotlin PNG Encoder (Self-contained, JVM & Android compatible)
    // ---------------------------------------------------------------------------------------------

    /**
     * Encodes an 8-bit RGBA PNG for the brush tip where RGB = 0, 0, 0 and Alpha = density.
     */
    fun encodeTipPng(
        tip: AbrDecodedTip,
        roundness: Double = 1.0,
        flipX: Boolean = false,
        flipY: Boolean = false,
    ): ByteArray = ByteArrayOutputStream().apply {
        writeTipPng(this, tip, roundness, flipX, flipY)
    }.toByteArray()

    internal fun writeTipPng(
        output: OutputStream,
        tip: AbrDecodedTip,
        roundness: Double = 1.0,
        flipX: Boolean = false,
        flipY: Boolean = false,
    ) {
        val width = tip.width
        val height = tip.height
        require(plausibleTipDimensions(width, height))
        val squash = roundness.coerceIn(0.01, 1.0)
        val dstHeight = if (squash < 0.99) maxOf(1, (height * squash).toInt()) else height
        PngChunks.writeArgbStrips(output, width, dstHeight, 1, emptyList()) { y, _, pixels ->
            val srcY = if (dstHeight == height) y else ((y.toDouble() / dstHeight) * height).toInt()
            val start = (if (flipY) height - 1 - srcY else srcY) * width
            for (x in 0 until width) {
                val src = start + if (flipX) width - 1 - x else x
                pixels[x] = if (src < tip.data.size) tip.data[src].toInt() shl 24 else 0
            }
        }
    }

    /**
     * Encodes a 200x200 RGBA PNG preview tile for the .kpp thumbnail.
     * Renders a soft light-gray card background with dark brush dab.
     */
    fun encodePreviewPng(
        tip: AbrDecodedTip?,
        diameter: Double = 30.0,
        roundness: Double = 1.0,
        width: Int = 200,
        height: Int = 200,
    ): ByteArray {
        val rgbaBytes = ByteArray(width * height * 4)

        // Background color: #D8D7D4 (RGB 216, 215, 212)
        val bgR = 216.toByte()
        val bgG = 215.toByte()
        val bgB = 212.toByte()
        val bgA = 255.toByte()

        for (i in 0 until width * height) {
            val idx = i * 4
            rgbaBytes[idx] = bgR
            rgbaBytes[idx + 1] = bgG
            rgbaBytes[idx + 2] = bgB
            rgbaBytes[idx + 3] = bgA
        }

        if (tip != null && tip.width > 0 && tip.height > 0) {
            val hasThumb = tip.thumbnail != null && tip.thumbnail.isNotEmpty() && tip.thumbWidth > 0 && tip.thumbHeight > 0
            val tipW = if (hasThumb) tip.thumbWidth else tip.width
            val tipH = if (hasThumb) tip.thumbHeight else tip.height
            val tipData = if (hasThumb) tip.thumbnail!! else tip.data

            val maxD = maxOf(tipW, tipH)
            val fitSize = 150.0 // target fit in 200x200 canvas
            val scale = minOf(1.0, fitSize / maxD)
            val renderW = maxOf(1, (tipW * scale).toInt())
            val renderH = maxOf(1, (tipH * scale * roundness.coerceIn(0.01, 1.0)).toInt())

            val startX = (width - renderW) / 2
            val startY = (height - renderH) / 2

            // Foreground stroke ink: #242220 (dark graphite)
            val inkR = 0x24
            val inkG = 0x22
            val inkB = 0x20

            for (ry in 0 until renderH) {
                val cy = startY + ry
                if (cy !in 0 until height) continue

                val sy = ((ry.toDouble() / renderH) * tipH).toInt().coerceIn(0, tipH - 1)

                for (rx in 0 until renderW) {
                    val cx = startX + rx
                    if (cx !in 0 until width) continue

                    val sx = ((rx.toDouble() / renderW) * tipW).toInt().coerceIn(0, tipW - 1)
                    val sIdx = sy * tipW + sx
                    val density = if (sIdx in tipData.indices) tipData[sIdx].toInt() and 0xFF else 0
                    if (density == 0) continue

                    val aF = density / 255.0
                    val dstIdx = (cy * width + cx) * 4

                    val curR = rgbaBytes[dstIdx].toInt() and 0xFF
                    val curG = rgbaBytes[dstIdx + 1].toInt() and 0xFF
                    val curB = rgbaBytes[dstIdx + 2].toInt() and 0xFF

                    rgbaBytes[dstIdx] = (curR * (1.0 - aF) + inkR * aF).toInt().toByte()
                    rgbaBytes[dstIdx + 1] = (curG * (1.0 - aF) + inkG * aF).toInt().toByte()
                    rgbaBytes[dstIdx + 2] = (curB * (1.0 - aF) + inkB * aF).toInt().toByte()
                }
            }
        } else {
            // Computed circular dab
            val cx = width / 2.0
            val cy = height / 2.0
            val radiusX = minOf(70.0, diameter.coerceAtLeast(8.0))
            val radiusY = radiusX * roundness.coerceIn(0.01, 1.0)

            val inkR = 0x24
            val inkG = 0x22
            val inkB = 0x20

            for (y in 0 until height) {
                for (x in 0 until width) {
                    val dx = (x - cx) / radiusX
                    val dy = (y - cy) / radiusY
                    val distSq = dx * dx + dy * dy
                    if (distSq <= 1.0) {
                        val edge = (1.0 - distSq) * 3.0
                        val aF = edge.coerceIn(0.0, 1.0)
                        val dstIdx = (y * width + x) * 4
                        val curR = rgbaBytes[dstIdx].toInt() and 0xFF
                        val curG = rgbaBytes[dstIdx + 1].toInt() and 0xFF
                        val curB = rgbaBytes[dstIdx + 2].toInt() and 0xFF
                        rgbaBytes[dstIdx] = (curR * (1.0 - aF) + inkR * aF).toInt().toByte()
                        rgbaBytes[dstIdx + 1] = (curG * (1.0 - aF) + inkG * aF).toInt().toByte()
                        rgbaBytes[dstIdx + 2] = (curB * (1.0 - aF) + inkB * aF).toInt().toByte()
                    }
                }
            }
        }

        return encodeRgbaPng(width, height, rgbaBytes)
    }

    private fun encodeRgbaPng(width: Int, height: Int, rgbaBytes: ByteArray): ByteArray =
        PngChunks.encodeImage(width, height, 6, rgbaBytes)
}

/**
 * 有上限地读完整条流, 避免 `readBytes()` 的"整份数据 + 一次 toByteArray 拷贝"双份峰值。
 *
 * - 已知长度: 一次分配到位, 不再增长 (常见路径, 峰值 = 文件大小)
 * - 未知长度: 倍增增长, 一旦超过 [limit] 立即放弃 (峰值 <= 2 × limit)
 *
 * 超过上限返回 null; 调用方把它映射成"包太大"的提示。
 */
@Suppress("DEPRECATION")
internal fun readImportBytes(
    input: InputStream,
    sizeHint: Long = -1L,
    limit: Long = AbrParser.MAX_IMPORT_BYTES,
): ByteArray? {
    if (sizeHint in 1..limit) {
        val exact = ByteArray(sizeHint.toInt())
        var offset = 0
        while (offset < exact.size) {
            val read = input.read(exact, offset, exact.size - offset)
            if (read < 0) break
            offset += read
        }
        return if (offset == exact.size) exact else exact.copyOf(offset)
    }
    if (sizeHint > limit) return null

    var buffer = ByteArray(1 shl 20)
    var size = 0
    while (true) {
        if (size == buffer.size) {
            if (buffer.size.toLong() >= limit) {
                // 刚好读满上限: 再探一个字节, 确认是 EOF 而不是还有数据
                return if (input.read() < 0) buffer else null
            }
            buffer = buffer.copyOf(minOf(buffer.size.toLong() * 2, limit).toInt())
        }
        val read = input.read(buffer, size, buffer.size - size)
        if (read < 0) break
        size += read
    }
    return if (size == buffer.size) buffer else buffer.copyOf(size)
}
