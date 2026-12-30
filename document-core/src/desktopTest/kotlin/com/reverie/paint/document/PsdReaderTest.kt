// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PsdReaderTest {
    private val file = Files.createTempFile("分层🌈", ".psd").toFile()
    private val limits = RasterLimits(8192, 16_777_216, 128, 67_108_864, 1024)

    @AfterTest
    fun clean() {
        file.delete()
    }

    @Test
    fun `raw and PackBits decode straight ARGB in document coordinates in bottom first order`() {
        for (rle in listOf(false, true)) {
            file.writeBytes(samplePsd(rle))
            val result = readPsd(file, limits) { document ->
                assertEquals(4, document.width)
                assertEquals(2, document.height)
                assertEquals(0, document.active)
            }
            assertEquals(listOf("Base", "墨🐈"), result.document.layers.map { it.name })
            assertContentEquals(IntArray(8) { 0xff1090ee.toInt() }, result.pixels[0])
            val expected = intArrayOf(0, 0, 0, 0, 0, 0x00ff8000, 0x80ff8000.toInt(), 0xffff8000.toInt())
            assertContentEquals(expected, result.pixels[1])
        }
    }

    @Test
    fun `blend visibility opacity and protection do not change stored channel samples`() {
        file.writeBytes(samplePsd(rle = true, blend = "mul ", flags = 3, opacity = 93, protection = Int.MIN_VALUE))
        val result = readPsd(file, limits) {}
        assertEquals(RasterLayer("墨🐈", false, 93, true, "multiply", true), result.document.layers.last())
        assertEquals(0x80ff8000.toInt(), result.pixels.last()[6])
    }

    @Test
    fun `all accepted blend identifiers map to native layer attributes`() {
        val mapping = mapOf(
            "norm" to "normal", "dark" to "darken", "mul " to "multiply", "lite" to "lighten",
            "scrn" to "screen", "over" to "overlay", "hLit" to "hard_light", "diff" to "diff", "smud" to "exclusion",
            "idiv" to "burn", "lbrn" to "linear_burn", "div " to "dodge", "lddg" to "linear_dodge",
            "sLit" to "soft_light", "vLit" to "vivid_light", "pLit" to "pin_light", "lLit" to "linear light",
            "fsub" to "subtract", "fdiv" to "divide", "hue " to "hue", "sat " to "saturation", "colr" to "color",
        )
        assertEquals(mapping, psdBlends)
        for ((key, expected) in mapping) {
            file.writeBytes(samplePsd(rle = false, blend = key))
            assertEquals(expected, readPsd(file, limits) {}.document.layers.last().blendMode)
        }
    }

    @Test
    fun `reject unknown features instead of using the preview`() {
        val good = samplePsd(rle = false)
        val tag = good.indexOfKey("luni")
        val blend = good.indexOfKey("norm")
        for (key in listOf("TySh", "SoLd", "lsct", "vmsk", "lfx2", "curv", "????")) {
            reject(good.copyOf().also { key.toByteArray().copyInto(it, tag) })
        }
        reject(samplePsd(false, blend = "diss"))
        reject(samplePsd(false, flags = 24))
        reject(samplePsd(false, protection = 2))
        reject(good.copyOf().apply { this[blend + 5] = 1 }) // Clipping.
        reject(good.copyOf().apply { this[blend + 15] = 1 }) // Layer mask length.
        reject(good.copyOf().apply { this[5] = 2 }) // PSB.
        reject(good.copyOf().apply { this[23] = 16 }) // 16 bits per channel.
        reject(good.copyOf().apply { this[25] = 4 }) // CMYK.
        reject(good.copyOf().apply { this[13] = 5 }) // Extra channels.
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putShort(38, 1039) }) // ICC profile.
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(76, 0) }) // No layer/mask section.
    }

    @Test
    fun `reject invalid section sizes outside pixels truncated composites and broken RLE`() {
        val good = samplePsd(rle = true)
        val mask = 34 + ByteBuffer.wrap(good).getInt(30)
        val firstRecord = mask + 10
        val firstData = good.indexOfKey("lspf") + 12
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(18, Int.MAX_VALUE) })
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(mask, -1) })
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(firstRecord + 4, -1) })
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putShort(firstRecord + 18, -2) }) // Mask channel.
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(firstRecord + 20, Int.MAX_VALUE) })
        reject(good.copyOf().apply { this[firstData + 1] = 2 }) // ZIP compression.
        reject(good.copyOf().apply { this[firstData + 6] = -8 }) // Run beyond row.
        reject(good.copyOf().apply { this[firstData + 6] = 3 }) // Literal exceeds encoded length.
        reject(good.copyOf().apply { this[firstData + 6] = -2 }) // Too few pixels.
        reject(good.copyOf(good.size - 1))
        reject(good + byteArrayOf(0))
    }

    @Test
    fun `apply consumer limits before allocating any layer buffer`() {
        file.writeBytes(samplePsd(rle = false))
        var allocated = false
        val error = assertFailsWith<ProjectFormatException> {
            readPsd(file, limits.copy(maxTotalPixels = 15)) { allocated = true }
        }
        assertEquals(ProjectIssue.LIMIT, error.issue)
        assertTrue(!allocated)
    }

    @Test fun independentMaskBoundsDecodeRawAndPackBitsWithoutChangingOpaqueRgb() {
        for (rle in listOf(false, true)) for (background in listOf(0, 255)) {
            file.writeBytes(samplePsd(rle, maskDefault = background, maskFlags = 2))
            val result = readPsd(file, limits) {}
            val node = result.document.layers.first().node
            assertEquals(false, node.maskEnabled)
            assertEquals(background == 0, node.maskDefaultBlack)
            assertEquals(3, result.document.planeCount)
            val base = if (background == 0) 0xff000000.toInt() else -1
            val expected = IntArray(8) { base }
            expected[5] = 0xff444444.toInt()
            expected[6] = 0xffaaaaaa.toInt()
            assertContentEquals(expected, result.masks!![0])
            assertEquals(null, result.masks[1])
            assertContentEquals(IntArray(8) { 0xff1090ee.toInt() }, result.pixels[0])
            val failure = assertFailsWith<ProjectFormatException> {
                readPsd(file, limits.copy(maxTotalPixels = 16)) { error("transfer before limits") }
            }
            assertEquals(ProjectIssue.LIMIT, failure.issue)
        }
    }

    @Test fun rejectUnsupportedMaskParametersAndInvalidChannelGeometry() {
        reject(samplePsd(false, maskDefault = 127))
        for (flag in listOf(4, 8, 16, 32, 128)) reject(samplePsd(true, maskDefault = 0, maskFlags = flag))
        val good = samplePsd(true, maskDefault = 255)
        val mask = good.indexOfKey("norm") + 16
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(mask + 12, 5) })
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(mask + 12, 2) })
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putInt(mask - 4, 0) })
        reject(good.copyOf().apply { ByteBuffer.wrap(this).putShort(mask - 26, -3) })
    }

    @Test fun knownSrgbAndEmptyKritaPatternListAreSafeButOtherProfilesAndPayloadsAreNot() {
        val profile = checkNotNull(javaClass.getResourceAsStream("srgb-built-in.icc")).use { it.readBytes() }
        val original = samplePsd(true, profile = profile, patternList = true, maskDefault = 0)
        file.writeBytes(original)
        assertEquals(2, readPsd(file, limits) {}.document.layers.size)
        reject(original.copyOf().apply { this[indexOfKey("acsp")] = 0 })
        reject(original.copyOf().apply { this[indexOfKey("Patt") + 7] = 1 })
        reject(original.copyOf().apply { this[indexOfKey("Patt")] = 0 })
        reject(samplePsd(false, profile = ByteArray(32)))
    }

    @Test fun closedFolderHasAnOffsetUserMaskIndependentOfItsEmptyBounds() {
        for (rle in listOf(false, true)) {
            file.writeBytes(maskedFolder(rle))
            val result = readPsd(file, limits) {}
            assertEquals(1, result.document.active)
            assertEquals(LayerNode(LayerKind.Group, maskEnabled = true), result.document.layers[1].node)
            assertTrue(result.pixels[1].isEmpty())
            val expected = intArrayOf(-1, -1, -1, -1, -1, 0xff444444.toInt(), 0xffaaaaaa.toInt(), -1)
            assertContentEquals(expected, result.masks!![1])
        }
        reject(maskedFolder(true, maskOn = 3))
        reject(maskedFolder(false, pass = true))
        reject(maskedFolder(false, groupPixels = true))
        reject(maskedFolder(true, wideMask = true))
    }

    /** Hand-written RGB fixture. The mask comes before the folder's empty colour channels. */
    private fun maskedFolder(
        rle: Boolean, maskOn: Int = 2, pass: Boolean = false, groupPixels: Boolean = false,
        wideMask: Boolean = false,
    ) = bytes {
        writeBytes("8BPS")
        writeShort(1)
        write(ByteArray(6))
        writeShort(3)
        writeInt(2)
        writeInt(4)
        writeShort(8)
        writeShort(3)
        writeInt(0)
        writeInt(0)
        val mask = encodeRows(rle, listOf(listOf(68, 170)))
        val empty = encodeRows(rle, emptyList())
        val color = encodeRows(rle, List(2) { List(4) { 128 } })
        section {
            section {
                val planes = mutableListOf<ByteArray>()
                writeShort(3)
                for (divider in listOf(3, 0, 2)) {
                    val paint = divider == 0
                    val masked = divider == maskOn
                    writeInt(0)
                    writeInt(0)
                    writeInt(if (paint) 2 else 0)
                    writeInt(if (paint) 4 else 0)
                    writeShort(if (masked) 4 else 3)
                    if (masked) {
                        writeShort(-2)
                        writeInt(mask.size)
                        planes.add(mask)
                    }
                    repeat(3) {
                        val data = if (paint || divider == 2 && groupPixels) color else empty
                        writeShort(it)
                        writeInt(data.size)
                        planes.add(data)
                    }
                    writeBytes("8BIM")
                    writeBytes(if (pass && divider == 2) "pass" else "norm")
                    writeByte(255)
                    writeByte(0)
                    writeShort(0)
                    section {
                        if (masked) {
                            writeInt(20)
                            writeInt(1)
                            writeInt(1)
                            writeInt(2)
                            writeInt(if (wideMask) 4 else 3)
                            writeByte(255)
                            writeByte(0)
                            writeShort(0)
                        } else writeInt(0)
                        writeInt(0) // Blending ranges.
                        writeInt(0) // Empty Pascal name.
                        if (!paint) {
                            writeBytes("8BIMlsct")
                            writeInt(4)
                            writeInt(divider)
                        }
                    }
                }
                planes.forEach { write(it) }
                if (size() % 2 != 0) writeByte(0)
            }
            writeInt(0)
        }
        write(encodeRows(rle, List(6) { List(4) { 128 } }))
    }

    private fun reject(bytes: ByteArray) {
        file.writeBytes(bytes)
        assertFailsWith<ProjectFormatException> { readPsd(file, limits) {} }
    }

    private fun ByteArray.indexOfKey(key: String): Int {
        val bytes = key.encodeToByteArray()
        return (0..size - bytes.size).first { index -> bytes.indices.all { this[index + it] == bytes[it] } }
    }
}

/** A 4x2 opaque blue layer and a 3x1 orange strip with alpha 0/128/255 placed at (1,1). */
internal fun samplePsd(
    rle: Boolean,
    blend: String = "norm",
    flags: Int = 0,
    opacity: Int = 255,
    protection: Int = 0,
    maskDefault: Int? = null,
    maskFlags: Int = 0,
    profile: ByteArray? = null,
    patternList: Boolean = false,
): ByteArray = bytes {
    writeBytes("8BPS")
    writeShort(1)
    write(ByteArray(6))
    writeShort(4)
    writeInt(2)
    writeInt(4)
    writeShort(8)
    writeShort(3)
    writeInt(0)
    section {
        writeBytes("8BIM")
        writeShort(1005)
        writeShort(0)
        writeInt(16)
        repeat(2) {
            writeInt(72 shl 16)
            writeShort(1)
            writeShort(1)
        }
        if (profile != null) {
            writeBytes("8BIM")
            writeShort(1039)
            writeShort(0)
            writeInt(profile.size)
            write(profile)
            if (profile.size % 2 == 1) writeByte(0)
        }
        writeBytes("8BIM")
        writeShort(1024)
        writeShort(0)
        writeInt(2)
        writeShort(0)
    }
    val blue = listOf(16, 144, 238).map { color -> encodeRows(rle, List(2) { List(4) { color } }) }
    val mask = if (maskDefault != null) encodeRows(rle, listOf(listOf(68, 170))) else null
    val strip = listOf(listOf(0, 128, 255), List(3) { 0 }, List(3) { 255 }, List(3) { 128 })
        .map { encodeRows(rle, listOf(it)) }
    section {
        section {
            writeShort(-2) // Merged transparency channel.
            repeat(2) { index ->
                val base = index == 0
                writeInt(index)
                writeInt(index)
                writeInt(2)
                writeInt(4)
                val ids = if (base) listOf(0, 1, 2) else listOf(-1, 2, 0, 1)
                writeShort(ids.size + if (base && mask != null) 1 else 0)
                ids.forEachIndexed { i, id ->
                    writeShort(id)
                    writeInt(if (base) blue[i].size else strip[i].size)
                }
                if (base && mask != null) {
                    writeShort(-2)
                    writeInt(mask.size)
                }
                writeBytes("8BIM")
                writeBytes(if (base) "norm" else blend)
                writeByte(if (base) 255 else opacity)
                writeByte(0)
                writeByte(if (base) 0 else flags)
                writeByte(0)
                section {
                    if (base && maskDefault != null) {
                        writeInt(20)
                        writeInt(1)
                        writeInt(1)
                        writeInt(2)
                        writeInt(3)
                        writeByte(maskDefault)
                        writeByte(maskFlags)
                        writeShort(0)
                    } else writeInt(0)
                    writeInt(0)
                    if (base) {
                        writeByte(4)
                        writeBytes("Base")
                        write(ByteArray(3))
                    } else {
                        writeByte(3)
                        writeBytes("Ink")
                        writeBytes("8BIMluni")
                        writeInt(12)
                        writeInt(3)
                        writeChars("墨🐈")
                        writeShort(0)
                        writeBytes("8BIMlspf")
                        writeInt(4)
                        writeInt(protection)
                    }
                }
            }
            val data = blue + listOfNotNull(mask) + strip
            data.forEach { write(it) }
            if (data.sumOf { it.size } % 2 != 0) writeByte(0)
        }
        writeInt(0)
        if (patternList) {
            writeBytes("8BIMPatt")
            writeInt(0)
        }
    }
    val merged = listOf(
        List(4) { 16 }, listOf(16, 16, 136, 255),
        List(4) { 144 }, listOf(144, 144, 136, 128),
        List(4) { 238 }, listOf(238, 238, 119, 0),
        List(4) { 255 }, List(4) { 255 },
    )
    write(encodeRows(rle, merged))
}

private fun encodeRows(rle: Boolean, rows: List<List<Int>>): ByteArray = bytes {
    writeShort(if (rle) 1 else 0)
    val data = rows.map { row ->
        bytes {
            if (rle && row.distinct().size == 1) {
                writeByte(1 - row.size)
                writeByte(row.first())
            } else {
                if (rle) writeByte(row.size - 1)
                row.forEach { writeByte(it) }
            }
        }
    }
    if (rle) data.forEach { writeShort(it.size) }
    data.forEach { write(it) }
}

private fun bytes(write: DataOutputStream.() -> Unit): ByteArray {
    val out = ByteArrayOutputStream()
    DataOutputStream(out).use(write)
    return out.toByteArray()
}

private fun DataOutputStream.section(write: DataOutputStream.() -> Unit) {
    val data = bytes(write)
    writeInt(data.size)
    write(data)
}
