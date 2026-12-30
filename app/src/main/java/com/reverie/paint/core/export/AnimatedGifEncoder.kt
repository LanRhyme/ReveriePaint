/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.export

import android.graphics.Bitmap
import com.reverie.paint.model.AnimationGifPalette
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 高性能纯 Kotlin GIF89a 动图编码器。
 * 针对移动端大图优化 NeuQuant 采样步长与 15-bit 颜色查找缓存，支持实时取消与透明通道。
 */
internal class AnimatedGifEncoder {
    private var width: Int = 0
    private var height: Int = 0
    private var transparentColor: Int? = null
    private var transparentIndex: Int = -1
    private var repeatCount: Int = 0 // 0 = 无限循环
    private var delayCentiseconds: Int = 8 // 100 / 12fps ≈ 8 (单位: 1/100 秒)
    private var ditherEnabled: Boolean = false
    private var isStarted: Boolean = false
    private var out: OutputStream? = null

    /** 设定帧率 (根据 fps 自动换算百分之一秒延迟) */
    fun setFramerate(fps: Int) {
        val f = fps.coerceIn(1, 100)
        delayCentiseconds = max(1, (100.0 / f).roundToInt())
    }

    /** 设定循环次数 (0 = 循环播放, -1 = 不循环, >0 = 指定次数) */
    fun setRepeat(repeat: Int) {
        repeatCount = repeat
    }

    /** 设定 Floyd–Steinberg 误差扩散抖动 (可选, 改善渐变色彩断层, 代价是压缩率略降) */
    fun setDither(enabled: Boolean) {
        ditherEnabled = enabled
    }

    /** 设定透明色匹配 (ARGB 颜色值, null 表示不启用透明背景) */
    fun setTransparent(color: Int?) {
        transparentColor = color
    }

    /** 开始写入 GIF 流 */
    fun start(outputStream: OutputStream): Boolean {
        out = outputStream
        isStarted = false
        transparentIndex = -1
        return true
    }

    /**
     * 添加单帧位图。
     * @param bitmap 待添加帧位图
     * @param isCancelled 取消状态回调，被触发时立即中断并返回 false
     * @param repeatCount 重复帧数 (默认 1)。大于 1 时 (如结尾定格) 累加单帧延迟，无需重复量化与压缩
     */
    fun addFrame(
        bitmap: Bitmap,
        isCancelled: () -> Boolean = { false },
        repeatCount: Int = 1,
    ): Boolean {
        val stream = out ?: return false
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        if (isCancelled()) return false

        if (!isStarted) {
            width = w
            height = h
            writeHeader(stream)
            writeLogicalScreenDescriptor(stream, w, h)
            if (repeatCount >= 0) {
                writeNetscapeApplicationExtension(stream, repeatCount)
            }
            isStarted = true
        }

        val totalPixels = w * h
        val pixels = IntArray(totalPixels)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        if (isCancelled()) return false

        // 分析透明像素
        var hasAlpha = false
        val checkAlpha = transparentColor != null
        if (checkAlpha) {
            for (p in pixels) {
                if ((p ushr 24) < 128) {
                    hasAlpha = true
                    break
                }
            }
        }

        if (isCancelled()) return false

        val frame = AnimationGifPalette.quantize(pixels, w, h, hasAlpha, ditherEnabled, isCancelled)
            ?: return false
        transparentIndex = if (hasAlpha) 0 else -1
        val effectiveDelay = (delayCentiseconds.toLong() * repeatCount.coerceAtLeast(1))
            .coerceIn(1L, 65535L).toInt()
        writeGraphicControlExtension(stream, hasAlpha, effectiveDelay, transparentIndex)
        writeImageDescriptor(stream, w, h)
        writePalette(stream, frame.palette)
        writePixels(stream, frame.indices, w, h)
        stream.flush()
        return true
    }

    /** 结束并写入文件尾部标识符 */
    fun finish(): Boolean {
        val stream = out ?: return false
        return try {
            stream.write(0x3B) // ';' GIF Trailer
            stream.flush()
            isStarted = false
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun writeHeader(os: OutputStream) {
        os.write("GIF89a".toByteArray(Charsets.US_ASCII))
    }

    private fun writeLogicalScreenDescriptor(os: OutputStream, w: Int, h: Int) {
        writeShort(os, w)
        writeShort(os, h)
        os.write(0x70) // packed fields: 0 (no GCT), 7 (8 bits resolution), 0, 0
        os.write(0)    // background color index
        os.write(0)    // pixel aspect ratio
    }

    private fun writeNetscapeApplicationExtension(os: OutputStream, loop: Int) {
        os.write(0x21)
        os.write(0xFF)
        os.write(11)
        os.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        os.write(3)
        os.write(1)
        writeShort(os, loop)
        os.write(0)
    }

    private fun writeGraphicControlExtension(
        os: OutputStream,
        hasAlpha: Boolean,
        delayCs: Int,
        transIndex: Int,
    ) {
        os.write(0x21)
        os.write(0xF9)
        os.write(4)
        val transp = if (hasAlpha) 1 else 0
        val disp = if (hasAlpha) 2 else 1 // 2 = 恢复为背景色; 1 = 不处置
        val packed = (disp shl 2) or transp
        os.write(packed)
        writeShort(os, delayCs)
        os.write(if (hasAlpha) transIndex and 0xFF else 0)
        os.write(0)
    }

    private fun writeImageDescriptor(os: OutputStream, w: Int, h: Int) {
        os.write(0x2C)
        writeShort(os, 0)
        writeShort(os, 0)
        writeShort(os, w)
        writeShort(os, h)
        os.write(0x87)
    }

    private fun writePalette(os: OutputStream, palette: ByteArray) {
        os.write(palette, 0, palette.size)
        val remaining = 768 - palette.size
        if (remaining > 0) {
            os.write(ByteArray(remaining))
        }
    }

    private fun writePixels(os: OutputStream, pixels: ByteArray, w: Int, h: Int) {
        val encoder = LzwEncoder(w, h, pixels, 8)
        encoder.encode(os)
    }

    private fun writeShort(os: OutputStream, value: Int) {
        os.write(value and 0xFF)
        os.write((value shr 8) and 0xFF)
    }
}

/**
 * GIF 专用 LZW 压缩器。
 */
private class LzwEncoder(
    private val imgW: Int,
    private val imgH: Int,
    private val pixAry: ByteArray,
    private val initCodeSize: Int,
) {
    private var curPixel = 0
    private var maxbits = 12
    private var maxmaxcode = 1 shl maxbits
    private var htab = IntArray(5003)
    private var codetab = IntArray(5003)
    private var hsize = 5003
    private var freeEnt = 0
    private var clearFlg = false
    private var nBits = 0
    private var maxcode = 0
    private var clearCode = 0
    private var eofCode = 0

    private var curAccum = 0
    private var curBits = 0
    private val accum = ByteArray(256)
    private var aCount = 0

    fun encode(os: OutputStream) {
        os.write(initCodeSize)
        curPixel = 0
        compress(initCodeSize + 1, os)
        os.write(0) // 块结束
    }

    private fun nextPixel(): Int {
        if (curPixel >= pixAry.size) return -1
        return pixAry[curPixel++].toInt() and 0xFF
    }

    private fun compress(initBits: Int, os: OutputStream) {
        nBits = initBits
        maxcode = (1 shl nBits) - 1
        clearCode = 1 shl (initBits - 1)
        eofCode = clearCode + 1
        freeEnt = clearCode + 2
        aCount = 0

        var ent = nextPixel()
        var hshift = 0
        var fcode = hsize
        while (fcode < 65536) {
            hshift++
            fcode *= 2
        }
        hshift = 8 - hshift
        clearHash()
        output(clearCode, os)

        var c = nextPixel()
        while (c != -1) {
            fcode = (c shl maxbits) + ent
            var i = (c shl hshift) xor ent
            if (htab[i] == fcode) {
                ent = codetab[i]
                c = nextPixel()
                continue
            } else if (htab[i] >= 0) {
                var disp = hsize - i
                if (i == 0) disp = 1
                var hit = false
                while (true) {
                    i -= disp
                    if (i < 0) i += hsize
                    if (htab[i] == fcode) {
                        ent = codetab[i]
                        hit = true
                        break
                    }
                    if (htab[i] < 0) break
                }
                if (hit) {
                    c = nextPixel()
                    continue
                }
            }
            output(ent, os)
            ent = c
            if (freeEnt < maxmaxcode) {
                codetab[i] = freeEnt++
                htab[i] = fcode
            } else {
                clearHash()
                freeEnt = clearCode + 2
                clearFlg = true
                output(clearCode, os)
            }
            c = nextPixel()
        }
        output(ent, os)
        output(eofCode, os)
    }

    private fun clearHash() {
        for (i in 0 until hsize) htab[i] = -1
    }

    private fun output(code: Int, os: OutputStream) {
        curAccum = curAccum or (code shl curBits)
        curBits += nBits

        while (curBits >= 8) {
            charOut((curAccum and 0xFF).toByte(), os)
            curAccum = curAccum ushr 8
            curBits -= 8
        }

        if (freeEnt > maxcode || clearFlg) {
            if (clearFlg) {
                nBits = initCodeSize + 1
                maxcode = (1 shl nBits) - 1
                clearFlg = false
            } else {
                nBits++
                maxcode = if (nBits == maxbits) maxmaxcode else (1 shl nBits) - 1
            }
        }

        if (code == eofCode) {
            while (curBits > 0) {
                charOut((curAccum and 0xFF).toByte(), os)
                curAccum = curAccum ushr 8
                curBits -= 8
            }
            flushChar(os)
        }
    }

    private fun charOut(c: Byte, os: OutputStream) {
        accum[aCount++] = c
        if (aCount >= 254) {
            flushChar(os)
        }
    }

    private fun flushChar(os: OutputStream) {
        if (aCount > 0) {
            os.write(aCount)
            os.write(accum, 0, aCount)
            aCount = 0
        }
    }
}
