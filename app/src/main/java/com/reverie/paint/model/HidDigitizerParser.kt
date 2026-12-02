/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/** 单帧数位板 HID 解码输出 (可复用结构体, 热路径零堆分配)。 */
class MutableTabletHidFrame {
    var hasPenData: Boolean = false
    var inRange: Boolean = false
    var tipDown: Boolean = false
    var eraser: Boolean = false
    var button1: Boolean = false
    var button2: Boolean = false
    var button3: Boolean = false
    var nx: Float = 0f
    var ny: Float = 0f
    var pressure: Float = 0f
    var tiltXDeg: Float = 0f
    var tiltYDeg: Float = 0f
    var padButtonIndex: Int = 0 // >0 表示板载按键编号

    fun reset() {
        hasPenData = false
        inRange = false
        tipDown = false
        eraser = false
        button1 = false
        button2 = false
        button3 = false
        nx = 0f
        ny = 0f
        pressure = 0f
        tiltXDeg = 0f
        tiltYDeg = 0f
        padButtonIndex = 0
    }
}

data class HidBitField(
    val bitOffset: Int,
    val bitSize: Int,
    val logicalMin: Int,
    val logicalMax: Int,
    val physicalMin: Int = 0,
    val physicalMax: Int = 0,
    val isSigned: Boolean = logicalMin < 0,
) {
    val span: Int get() = (logicalMax - logicalMin).coerceAtLeast(1)

    fun extract(report: ByteArray, startByte: Int): Int {
        var acc = 0
        for (b in 0 until bitSize.coerceAtMost(31)) {
            val totalBit = bitOffset + b
            val byteIdx = startByte + (totalBit ushr 3)
            if (byteIdx !in report.indices) break
            val bitInByte = totalBit and 7
            val bitVal = (report[byteIdx].toInt() ushr bitInByte) and 1
            acc = acc or (bitVal shl b)
        }
        if (isSigned && bitSize in 1..31) {
            val signBit = 1 shl (bitSize - 1)
            if ((acc and signBit) != 0) {
                acc = acc or (-1 shl bitSize)
            }
        }
        return acc
    }
}

data class ParsedDigitizerLayout(
    val reportId: Int,
    val x: HidBitField,
    val y: HidBitField,
    val pressure: HidBitField?,
    val tiltX: HidBitField?,
    val tiltY: HidBitField?,
    val tipSwitch: HidBitField?,
    val barrelSwitch: HidBitField?,
    val secondaryBarrelSwitch: HidBitField?,
    val tertiaryBarrelSwitch: HidBitField?,
    val eraser: HidBitField?,
    val invert: HidBitField?,
    val inRange: HidBitField?,
) {
    val aspectRatio: Float
        get() {
            val pw = (x.physicalMax - x.physicalMin).toFloat()
            val ph = (y.physicalMax - y.physicalMin).toFloat()
            if (pw > 0f && ph > 0f) return (pw / ph).coerceIn(0.25f, 4f)
            return (x.span.toFloat() / y.span.toFloat()).coerceIn(0.25f, 4f)
        }

    fun decode(report: ByteArray, length: Int, out: MutableTabletHidFrame): Boolean {
        if (length <= 0) return false
        val startByte = if (reportId > 0) {
            if ((report[0].toInt() and 0xFF) != reportId) return false
            1
        } else {
            0
        }
        out.reset()
        out.hasPenData = true
        val rawX = x.extract(report, startByte)
        val rawY = y.extract(report, startByte)
        out.nx = ((rawX - x.logicalMin).toFloat() / x.span.toFloat()).coerceIn(0f, 1f)
        out.ny = ((rawY - y.logicalMin).toFloat() / y.span.toFloat()).coerceIn(0f, 1f)

        val rawTip = tipSwitch?.extract(report, startByte) ?: 0
        val rawInRange = inRange?.extract(report, startByte) ?: 1
        val rawEraser = eraser?.extract(report, startByte) ?: 0
        val rawInvert = invert?.extract(report, startByte) ?: 0
        val rawB1 = barrelSwitch?.extract(report, startByte) ?: 0
        val rawB2 = secondaryBarrelSwitch?.extract(report, startByte) ?: 0
        val rawB3 = tertiaryBarrelSwitch?.extract(report, startByte) ?: 0

        out.inRange = rawInRange != 0 || rawTip != 0
        out.tipDown = rawTip != 0
        out.eraser = rawEraser != 0 || rawInvert != 0
        out.button1 = rawB1 != 0
        out.button2 = rawB2 != 0
        out.button3 = rawB3 != 0

        out.pressure = if (pressure != null) {
            val rawP = pressure.extract(report, startByte)
            ((rawP - pressure.logicalMin).toFloat() / pressure.span.toFloat()).coerceIn(0f, 1f)
        } else {
            if (out.tipDown) 1f else 0f
        }

        out.tiltXDeg = if (tiltX != null) {
            val rawTx = tiltX.extract(report, startByte)
            normalizeTiltDegrees(rawTx, tiltX)
        } else 0f

        out.tiltYDeg = if (tiltY != null) {
            val rawTy = tiltY.extract(report, startByte)
            normalizeTiltDegrees(rawTy, tiltY)
        } else 0f

        return true
    }

    private fun normalizeTiltDegrees(raw: Int, field: HidBitField): Float {
        if (field.physicalMax > field.physicalMin && field.physicalMax in 10..90) {
            val norm = (raw - field.logicalMin).toFloat() / field.span.toFloat()
            return field.physicalMin + norm * (field.physicalMax - field.physicalMin)
        }
        return raw.toFloat().coerceIn(-60f, 60f)
    }
}

/**
 * 标准 USB HID Report Descriptor 解析器 (Usage Page 0x0D Digitizers + 0x01 Generic Desktop)。
 * 自动定位带有 X / Y 绝对坐标的 Pen 采集报告并生成 [ParsedDigitizerLayout]。
 */
object HidReportDescriptorParser {
    private const val PAGE_GENERIC_DESKTOP = 0x01
    private const val PAGE_BUTTON = 0x09
    private const val PAGE_DIGITIZER = 0x0D

    private const val USAGE_DIGITIZER = 0x01
    private const val USAGE_PEN = 0x02
    private const val USAGE_X = 0x30
    private const val USAGE_Y = 0x31

    private const val USAGE_TIP_PRESSURE = 0x30
    private const val USAGE_IN_RANGE = 0x32
    private const val USAGE_INVERT = 0x3C
    private const val USAGE_X_TILT = 0x3D
    private const val USAGE_Y_TILT = 0x3E
    private const val USAGE_TIP_SWITCH = 0x42
    private const val USAGE_BARREL_SWITCH = 0x44
    private const val USAGE_ERASER = 0x45
    private const val USAGE_SECONDARY_BARREL = 0x5A

    private data class GlobalState(
        var usagePage: Int = 0,
        var logicalMin: Int = 0,
        var logicalMax: Int = 0,
        var physicalMin: Int = 0,
        var physicalMax: Int = 0,
        var reportSize: Int = 0,
        var reportCount: Int = 0,
        var reportId: Int = 0,
    )

    private class ReportBuilder(val reportId: Int) {
        var bitOffset = 0
        var inPenCollection = false
        var x: HidBitField? = null
        var y: HidBitField? = null
        var pressure: HidBitField? = null
        var tiltX: HidBitField? = null
        var tiltY: HidBitField? = null
        var tipSwitch: HidBitField? = null
        var barrelSwitch: HidBitField? = null
        var secondaryBarrel: HidBitField? = null
        var tertiaryBarrel: HidBitField? = null
        var eraser: HidBitField? = null
        var invert: HidBitField? = null
        var inRange: HidBitField? = null
    }

    fun parsePenLayout(descriptor: ByteArray): ParsedDigitizerLayout? {
        var global = GlobalState()
        val stack = ArrayList<GlobalState>()
        val usages = ArrayList<Int>()
        var usageMin = 0
        var usageMax = 0
        var hasRange = false
        var topIsPen = false
        var collectionDepth = 0

        val builders = LinkedHashMap<Int, ReportBuilder>()
        fun builder(reportId: Int): ReportBuilder =
            builders.getOrPut(reportId) { ReportBuilder(reportId) }

        var i = 0
        while (i < descriptor.size) {
            val prefix = descriptor[i].toInt() and 0xFF
            i++
            if (prefix == 0xFE) {
                if (i + 1 >= descriptor.size) break
                val dataLen = descriptor[i].toInt() and 0xFF
                i += 2 + dataLen
                continue
            }
            val sizeCode = prefix and 0x03
            val dataLen = when (sizeCode) {
                3 -> 4
                else -> sizeCode
            }
            val type = (prefix ushr 2) and 0x03
            val tag = (prefix ushr 4) and 0x0F
            if (i + dataLen > descriptor.size) break

            val unsignedVal = readUnsigned(descriptor, i, dataLen)
            val signedVal = readSigned(descriptor, i, dataLen)
            i += dataLen

            when (type) {
                0 -> { // Main
                    when (tag) {
                        0x0A -> { // Collection
                            if (collectionDepth == 0) {
                                val firstUsage = usages.firstOrNull() ?: if (hasRange) usageMin else 0
                                val fullUsage = if ((firstUsage ushr 16) != 0) firstUsage else (global.usagePage shl 16) or firstUsage
                                topIsPen = fullUsage == ((PAGE_DIGITIZER shl 16) or USAGE_PEN) ||
                                    fullUsage == ((PAGE_DIGITIZER shl 16) or USAGE_DIGITIZER)
                            }
                            collectionDepth++
                            usages.clear()
                            hasRange = false
                        }
                        0x0C -> { // End Collection
                            if (collectionDepth > 0) collectionDepth--
                            if (collectionDepth == 0) topIsPen = false
                            usages.clear()
                            hasRange = false
                        }
                        0x08 -> { // Input
                            val isConst = (unsignedVal and 0x01) != 0
                            val b = builder(global.reportId)
                            if (topIsPen) b.inPenCollection = true
                            val count = global.reportCount.coerceAtLeast(0)
                            val size = global.reportSize.coerceAtLeast(0)

                            if (!isConst && topIsPen && count > 0 && size > 0) {
                                for (k in 0 until count) {
                                    val rawUsage = when {
                                        usages.isNotEmpty() -> usages[k.coerceAtMost(usages.lastIndex)]
                                        hasRange -> (usageMin + k).coerceAtMost(usageMax)
                                        else -> 0
                                    }
                                    val page = if ((rawUsage ushr 16) != 0) rawUsage ushr 16 else global.usagePage
                                    val usage = rawUsage and 0xFFFF
                                    val field = HidBitField(
                                        bitOffset = b.bitOffset + k * size,
                                        bitSize = size,
                                        logicalMin = global.logicalMin,
                                        logicalMax = global.logicalMax,
                                        physicalMin = global.physicalMin,
                                        physicalMax = global.physicalMax,
                                    )
                                    assignField(b, page, usage, field)
                                }
                            }
                            b.bitOffset += count * size
                            usages.clear()
                            hasRange = false
                        }
                        0x09, 0x0B -> { // Output / Feature
                            usages.clear()
                            hasRange = false
                        }
                    }
                }
                1 -> { // Global
                    when (tag) {
                        0x00 -> global.usagePage = unsignedVal
                        0x01 -> global.logicalMin = signedVal
                        0x02 -> global.logicalMax = if (global.logicalMin >= 0 && signedVal < 0) unsignedVal else signedVal
                        0x03 -> global.physicalMin = signedVal
                        0x04 -> global.physicalMax = if (global.physicalMin >= 0 && signedVal < 0) unsignedVal else signedVal
                        0x07 -> global.reportSize = unsignedVal
                        0x08 -> global.reportId = unsignedVal
                        0x09 -> global.reportCount = unsignedVal
                        0x0A -> stack.add(global.copy())
                        0x0B -> if (stack.isNotEmpty()) global = stack.removeAt(stack.lastIndex)
                    }
                }
                2 -> { // Local
                    when (tag) {
                        0x00 -> usages.add(unsignedVal)
                        0x01 -> {
                            usageMin = unsignedVal
                            hasRange = true
                        }
                        0x02 -> {
                            usageMax = unsignedVal
                            hasRange = true
                        }
                    }
                }
            }
        }

        val best = builders.values.firstOrNull {
            it.inPenCollection && it.x != null && it.y != null && (it.pressure != null || it.tipSwitch != null)
        } ?: builders.values.firstOrNull { it.inPenCollection && it.x != null && it.y != null }
            ?: return null
        val xField = best.x ?: return null
        val yField = best.y ?: return null
        if (xField.span <= 1 || yField.span <= 1) return null

        return ParsedDigitizerLayout(
            reportId = best.reportId,
            x = xField,
            y = yField,
            pressure = best.pressure,
            tiltX = best.tiltX,
            tiltY = best.tiltY,
            tipSwitch = best.tipSwitch,
            barrelSwitch = best.barrelSwitch,
            secondaryBarrelSwitch = best.secondaryBarrel,
            tertiaryBarrelSwitch = best.tertiaryBarrel,
            eraser = best.eraser,
            invert = best.invert,
            inRange = best.inRange,
        )
    }

    private fun assignField(b: ReportBuilder, page: Int, usage: Int, field: HidBitField) {
        when (page) {
            PAGE_GENERIC_DESKTOP -> when (usage) {
                USAGE_X -> if (b.x == null) b.x = field
                USAGE_Y -> if (b.y == null) b.y = field
            }
            PAGE_DIGITIZER -> when (usage) {
                USAGE_TIP_PRESSURE -> if (b.pressure == null) b.pressure = field
                USAGE_IN_RANGE -> if (b.inRange == null) b.inRange = field
                USAGE_INVERT -> if (b.invert == null) b.invert = field
                USAGE_X_TILT -> if (b.tiltX == null) b.tiltX = field
                USAGE_Y_TILT -> if (b.tiltY == null) b.tiltY = field
                USAGE_TIP_SWITCH -> if (b.tipSwitch == null) b.tipSwitch = field
                USAGE_BARREL_SWITCH -> if (b.barrelSwitch == null) b.barrelSwitch = field
                USAGE_ERASER -> if (b.eraser == null) b.eraser = field
                USAGE_SECONDARY_BARREL -> if (b.secondaryBarrel == null) b.secondaryBarrel = field
            }
            PAGE_BUTTON -> when (usage) {
                1 -> if (b.barrelSwitch == null && b.tipSwitch != null) b.barrelSwitch = field
                2 -> if (b.secondaryBarrel == null) b.secondaryBarrel = field
                3 -> if (b.tertiaryBarrel == null) b.tertiaryBarrel = field
            }
        }
    }

    private fun readUnsigned(buf: ByteArray, offset: Int, len: Int): Int {
        var r = 0
        for (k in 0 until len.coerceAtMost(4)) {
            r = r or ((buf[offset + k].toInt() and 0xFF) shl (8 * k))
        }
        return r
    }

    private fun readSigned(buf: ByteArray, offset: Int, len: Int): Int {
        if (len <= 0) return 0
        var r = readUnsigned(buf, offset, len)
        if (len < 4) {
            val signBit = 1 shl (len * 8 - 1)
            if ((r and signBit) != 0) r = r or (-1 shl (len * 8))
        }
        return r
    }
}

/** 主流 USB 数位板厂商识别与厂商报告兜底解码 (当描述符为 Vendor-Defined 0xFFxx 时启用)。 */
enum class TabletVendorFamily(val displayName: String) {
    UGEE_XPPEN("UGEE / XP-Pen"),
    HUION_UCLOGIC("Huion / Gaomon / UC-Logic"),
    WACOM("Wacom"),
    VEIKK("Veikk"),
    GENERIC_HID("Standard HID Digitizer"),
}

data class UcLogicDeviceBounds(
    val maxX: Int,
    val maxY: Int,
    val maxPressure: Int,
) {
    val aspectRatio: Float get() = if (maxY > 0) (maxX.toFloat() / maxY.toFloat()).coerceIn(0.25f, 4f) else 1.6f
}

object TabletVendorRegistry {
    private const val VID_UGEE_XPPEN = 0x28BD
    private const val VID_HUION = 0x256C
    private const val VID_UCLOGIC = 0x5543
    private const val VID_WACOM = 0x056A
    private const val VID_VEIKK = 0x2FEB

    fun isKnownTabletVendor(vendorId: Int): Boolean =
        vendorId == VID_UGEE_XPPEN ||
            vendorId == VID_HUION ||
            vendorId == VID_UCLOGIC ||
            vendorId == VID_WACOM ||
            vendorId == VID_VEIKK

    fun friendlyProductName(vendorId: Int, productId: Int, rawName: String?): String? {
        val known: String? = when (vendorId) {
            VID_UGEE_XPPEN -> when (productId) {
                0x0075 -> "XP-Pen Star 03"
                0x0905 -> "XP-Pen Deco 01 V2"
                0x090D -> "XP-Pen Artist 15.6 Pro"
                0x0914 -> "XP-Pen Star G640"
                0x091F -> "XP-Pen Artist 12 Pro"
                0x0920 -> "XP-Pen Artist 13.3 Pro"
                0x0928 -> "XP-Pen Deco Mini 7"
                0x0934 -> "XP-Pen Deco Fun XS"
                0x0935 -> "XP-Pen Deco Fun S"
                0x0936 -> "XP-Pen Deco Fun L"
                else -> null
            }
            else -> null
        }
        return known ?: rawName?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun classifyVendor(vendorId: Int, productName: String?): TabletVendorFamily = when (vendorId) {
        VID_UGEE_XPPEN -> TabletVendorFamily.UGEE_XPPEN
        VID_HUION, VID_UCLOGIC -> TabletVendorFamily.HUION_UCLOGIC
        VID_WACOM -> TabletVendorFamily.WACOM
        VID_VEIKK -> TabletVendorFamily.VEIKK
        else -> {
            val n = productName?.lowercase() ?: ""
            when {
                n.contains("ugee") || n.contains("xp-pen") || n.contains("xppen") -> TabletVendorFamily.UGEE_XPPEN
                n.contains("huion") || n.contains("gaomon") -> TabletVendorFamily.HUION_UCLOGIC
                n.contains("wacom") -> TabletVendorFamily.WACOM
                n.contains("veikk") -> TabletVendorFamily.VEIKK
                else -> TabletVendorFamily.GENERIC_HID
            }
        }
    }

    /**
     * 解析 UC-Logic / UGEE / XP-Pen / Huion 固件 String Descriptor 0x64 (100) 返回的 12 字节参数:
     * 格式: `maxX (u24/u16 LE)`, `maxY (u24/u16 LE)`, `maxPressure (u16 LE)`, ...
     */
    fun parseUcLogicParams(raw: ByteArray): UcLogicDeviceBounds? {
        if (raw.size < 10) return null
        fun u16(off: Int): Int = (raw[off].toInt() and 0xFF) or ((raw[off + 1].toInt() and 0xFF) shl 8)
        fun u24(off: Int): Int =
            u16(off) or ((raw[off + 2].toInt() and 0xFF) shl 16)

        val maxX3 = u24(0)
        val maxY3 = u24(3)
        if (maxX3 in 1000..400000 && maxY3 in 1000..400000) {
            val maxP = u16(8).takeIf { it in 127..65535 } ?: 8191
            return UcLogicDeviceBounds(maxX3, maxY3, maxP)
        }
        val maxX2 = u16(0)
        val maxY2 = u16(2)
        if (maxX2 in 1000..65535 && maxY2 in 1000..65535) {
            val maxP = u16(6).takeIf { it in 127..65535 } ?: 8191
            return UcLogicDeviceBounds(maxX2, maxY2, maxP)
        }
        return null
    }

    /**
     * 当厂商接口使用私有 HID (无标准 0x0D 描述符) 时的通用兜底解码:
     * 适配常见的 8/10/12 字节 `[reportId=0x02/0x07/0x08/0x0A] [flags] [xL xH] [yL yH] [pL pH] [tx ty]`.
     */
    fun decodeVendorFallbackReport(
        family: TabletVendorFamily,
        report: ByteArray,
        length: Int,
        bounds: UcLogicDeviceBounds,
        out: MutableTabletHidFrame,
    ): Boolean {
        if (length < 8) return false
        val reportId = report[0].toInt() and 0xFF
        val flags = report[1].toInt() and 0xFF

        // UGEE / XP-Pen / Huion 板载按键包特征: flags == 0xF0 或 0xE0
        if ((flags and 0xF0) == 0xF0 || (flags and 0xF0) == 0xE0) {
            if (length >= 6) {
                val mask = ((report[4].toInt() and 0xFF) or ((report[5].toInt() and 0xFF) shl 8))
                out.reset()
                if (mask != 0) {
                    out.padButtonIndex = Integer.numberOfTrailingZeros(mask) + 1
                }
                return true
            }
            return false
        }

        // 标准笔报告 ID: UGEE/XP-Pen 常见 0x02 / 0x07, Huion 常见 0x08 / 0x0A, Wacom 常见 0x02 / 0x10
        val validPenId = when (family) {
            TabletVendorFamily.UGEE_XPPEN, TabletVendorFamily.VEIKK -> reportId == 0x02 || reportId == 0x07
            TabletVendorFamily.HUION_UCLOGIC -> reportId == 0x08 || reportId == 0x0A || reportId == 0x02
            TabletVendorFamily.WACOM -> reportId == 0x02 || reportId == 0x10
            TabletVendorFamily.GENERIC_HID -> reportId == 0x02 || reportId == 0x07 || reportId == 0x08
        }
        if (!validPenId) return false

        // 0x80 / 0xA0 常表示 in-range (悬停), 无此位或 flags == 0xC0 表示离开
        val inRange = (flags and 0x80) != 0 && flags != 0xC0
        var rawX = (report[2].toInt() and 0xFF) or ((report[3].toInt() and 0xFF) shl 8)
        var rawY = (report[4].toInt() and 0xFF) or ((report[5].toInt() and 0xFF) shl 8)
        val rawP = (report[6].toInt() and 0xFF) or ((report[7].toInt() and 0xFF) shl 8)

        // Huion / 新版 UGEE v2 在 byte 8/9 扩展第 3 字节高精坐标 (若 max > 65535)
        if (length >= 12 && (bounds.maxX > 65535 || bounds.maxY > 65535)) {
            rawX = rawX or ((report[8].toInt() and 0xFF) shl 16)
            rawY = rawY or ((report[9].toInt() and 0xFF) shl 16)
        }

        out.reset()
        out.hasPenData = true
        out.inRange = inRange || rawP > 0
        out.tipDown = (flags and 0x01) != 0 || rawP > 0
        out.button1 = (flags and 0x02) != 0
        out.button2 = (flags and 0x04) != 0
        out.button3 = (flags and 0x08) != 0
        out.eraser = (flags and 0x10) != 0

        val maxX = bounds.maxX.coerceAtLeast(1).toFloat()
        val maxY = bounds.maxY.coerceAtLeast(1).toFloat()
        val maxP = bounds.maxPressure.coerceAtLeast(1).toFloat()
        out.nx = (rawX.toFloat() / maxX).coerceIn(0f, 1f)
        out.ny = (rawY.toFloat() / maxY).coerceIn(0f, 1f)
        out.pressure = if (out.tipDown) (rawP.toFloat() / maxP).coerceIn(0.01f, 1f) else 0f

        if (length >= 10 && bounds.maxX <= 65535 && bounds.maxY <= 65535) {
            out.tiltXDeg = report[8].toInt().toFloat().coerceIn(-60f, 60f)
            out.tiltYDeg = report[9].toInt().toFloat().coerceIn(-60f, 60f)
        } else if (length >= 12) {
            out.tiltXDeg = report[10].toInt().toFloat().coerceIn(-60f, 60f)
            out.tiltYDeg = report[11].toInt().toFloat().coerceIn(-60f, 60f)
        }
        return true
    }
}
