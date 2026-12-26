// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.Closeable
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/** Big-endian ABR input shared by Android's own sources and the desktop file reader. */
interface AbrSampleInput : Closeable {
    val size: Long

    fun get(pos: Long): Byte
    fun u8(pos: Long): Int = get(pos).toInt() and 0xFF
    fun u16(pos: Long): Int
    fun i16(pos: Long): Short
    fun i32(pos: Long): Int
    fun u32(pos: Long): Long = i32(pos).toLong() and 0xFFFFFFFFL
    fun i64(pos: Long): Long
    fun f64(pos: Long): Double = Double.fromBits(i64(pos))

    /** 将 [pos, pos + len) 区间拷贝到目标数组 [dst] 的 [dstOffset] 处 */
    fun copyTo(pos: Long, dst: ByteArray, dstOffset: Int = 0, len: Int = dst.size - dstOffset)

    /** 仅在按需提取单个笔尖/字符串时分配小数组 */
    fun sliceBytes(pos: Long, len: Int): ByteArray {
        if (len < 0 || pos < 0L || pos > size || len > size - pos) {
            throw EOFException("sliceBytes out of bounds: pos=$pos len=$len size=$size")
        }
        if (len == 0) return ByteArray(0)
        return ByteArray(len).also { copyTo(pos, it, 0, len) }
    }

    fun readString(pos: Long, byteLen: Int, charset: Charset): String {
        if (byteLen <= 0 || pos < 0L || pos > size || byteLen > size - pos) return ""
        return String(sliceBytes(pos, byteLen), charset)
    }

    override fun close() {}

    companion object {
        fun paged(channel: FileChannel, size: Long, pageSize: Int = 64 * 1024): AbrSampleInput =
            PagedInput(channel, size, pageSize)
    }
}

/**
 * 64KB 滑动页缓存 FileChannel 实现：
 * - Java 堆占用恒定为 64KB（pageBuf）；
 * - 支持任意 >2GB 文件（全 Long 寻址）；
 * - 无任何 DirectByteBuffer / mmap 句柄残留，Windows 单测与 Android 真机 100% 立即删除临时文件。
 */
private class PagedInput(
    private val channel: FileChannel,
    override val size: Long,
    pageSize: Int = 64 * 1024,
) : AbrSampleInput {
    private val pageBuf = ByteArray(pageSize)
    private val byteBuf = ByteBuffer.wrap(pageBuf).order(ByteOrder.BIG_ENDIAN)
    private var pageStart: Long = -1L
    private var pageValidLen: Int = 0

    private fun checkBounds(pos: Long, n: Int) {
        if (pos < 0L || n < 0 || pos > size || n > size - pos) {
            throw EOFException("PagedChannelSource EOF: pos=$pos need=$n size=$size")
        }
    }

    /** 确保 [pos, pos + n) 落在当前缓存页内（n <= 8） */
    private fun ensureWindow(pos: Long, n: Int): Int {
        checkBounds(pos, n)
        if (pageStart >= 0L && pos >= pageStart && (pos + n) <= (pageStart + pageValidLen)) {
            return (pos - pageStart).toInt()
        }
        val alignedStart = (pos and -4096L).let { if (pos + n <= it + pageBuf.size) it else pos }
        byteBuf.clear()
        var totalRead = 0
        val maxRead = minOf(pageBuf.size.toLong(), size - alignedStart).toInt()
        byteBuf.limit(maxRead)
        while (totalRead < maxRead) {
            val r = channel.read(byteBuf, alignedStart + totalRead)
            if (r <= 0) break
            totalRead += r
        }
        if (alignedStart + totalRead < pos + n) {
            throw EOFException("Unexpected short read from FileChannel at $pos")
        }
        pageStart = alignedStart
        pageValidLen = totalRead
        return (pos - pageStart).toInt()
    }

    override fun get(pos: Long): Byte = pageBuf[ensureWindow(pos, 1)]
    override fun u16(pos: Long): Int = byteBuf.getShort(ensureWindow(pos, 2)).toInt() and 0xFFFF
    override fun i16(pos: Long): Short = byteBuf.getShort(ensureWindow(pos, 2))
    override fun i32(pos: Long): Int = byteBuf.getInt(ensureWindow(pos, 4))
    override fun i64(pos: Long): Long = byteBuf.getLong(ensureWindow(pos, 8))

    override fun copyTo(pos: Long, dst: ByteArray, dstOffset: Int, len: Int) {
        if (len == 0) return
        checkBounds(pos, len)
        if (pageStart >= 0L && pos >= pageStart && (pos + len) <= (pageStart + pageValidLen)) {
            System.arraycopy(pageBuf, (pos - pageStart).toInt(), dst, dstOffset, len)
            return
        }
        val targetBuf = ByteBuffer.wrap(dst, dstOffset, len)
        var readSoFar = 0
        while (readSoFar < len) {
            val r = channel.read(targetBuf, pos + readSoFar)
            if (r <= 0) throw EOFException("Unexpected EOF during bulk read at ${pos + readSoFar}")
            readSoFar += r
        }
    }

    override fun close() {
        runCatching { channel.close() }
    }
}
