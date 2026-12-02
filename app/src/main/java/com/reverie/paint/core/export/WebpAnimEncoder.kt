/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.export

import android.graphics.Bitmap
import com.reverie.paint.core.ReverieCoreBridge

/**
 * 动画 WebP 编码会话 (引擎侧 vendored libwebp)。逐帧串行调用, 收尾返回完整文件字节。
 * 支持无损 (含 alpha) 与有损质量档, 循环次数语义同 GIF (0=无限)。
 */
internal class WebpAnimEncoder {
    private var started = false

    fun start(w: Int, h: Int, lossless: Boolean, quality: Int, loopCount: Int): Boolean {
        started = ReverieCoreBridge.webpAnimStart(w, h, lossless, quality, loopCount)
        return started
    }

    fun addFrame(bitmap: Bitmap, durationMs: Int, isCancelled: () -> Boolean): Boolean {
        if (!started) return false
        if (isCancelled()) {
            ReverieCoreBridge.webpAnimCancel()
            return false
        }
        return ReverieCoreBridge.webpAnimAddFrame(bitmap, durationMs)
    }

    /** 收尾返回 WebP 文件字节; 取消或失败返回 null */
    fun finish(isCancelled: () -> Boolean): ByteArray? {
        if (!started) return null
        if (isCancelled()) {
            ReverieCoreBridge.webpAnimCancel()
        }
        val bytes = ReverieCoreBridge.webpAnimFinish()
        started = false
        return bytes?.takeIf { it.isNotEmpty() }
    }

    fun abort() {
        if (started) {
            ReverieCoreBridge.webpAnimCancel()
            ReverieCoreBridge.webpAnimFinish()
            started = false
        }
    }
}