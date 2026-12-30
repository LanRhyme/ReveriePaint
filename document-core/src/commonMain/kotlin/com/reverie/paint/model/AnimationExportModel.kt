/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 纯 Kotlin 动画导出参数解析逻辑 (帧范围 / MP4 时长倍增 / GIF 循环次数 / 背景方案 / 底色合成)。
 * 供导出 UI 与帧编码会话共用, 无 Android 依赖, 可单测。
 */
object AnimationExportModel {

    /** Shared by Android and desktop. H.264 uses full 16 px blocks, GIF and PNG retain aspect ratio. */
    fun exportDimensions(baseW: Int, baseH: Int, scale: Float, format: String): Pair<Int, Int> {
        val safeW = max(2, baseW)
        val safeH = max(2, baseH)
        val safeScale = if (scale.isNaN()) 1f else scale.coerceIn(.1f, 1f)
        var targetW = max(2, (safeW * safeScale).roundToInt())
        var targetH = max(2, (safeH * safeScale).roundToInt())

        when (val kind = format.lowercase()) {
            "mp4" -> {
                targetW = max(16, (targetW / 16) * 16)
                targetH = max(16, (targetH / 16) * 16)
                if (targetW > 3840 || targetH > 2160) {
                    val ratio = minOf(3840f / targetW, 2160f / targetH)
                    targetW = max(16, ((targetW * ratio).toInt() / 16) * 16)
                    targetH = max(16, ((targetH * ratio).toInt() / 16) * 16)
                }
            }
            else -> {
                val maxEdge = max(targetW, targetH)
                val cap = if (kind == "gif") 1920 else 3840
                if (maxEdge > cap) {
                    val ratio = cap.toFloat() / maxEdge
                    targetW = max(2, (targetW * ratio).roundToInt())
                    targetH = max(2, (targetH * ratio).roundToInt())
                }
            }
        }
        return targetW to targetH
    }

    /** 导出背景处理方案: 是否隐藏背景层 / GIF 是否启用透明索引 / 每帧铺底颜色 (null = 不铺) */
    data class BackgroundPlan(
        val hideBackgroundLayer: Boolean,
        val gifTransparent: Boolean,
        val fillColor: Int?,
    )

    /**
     * 解析导出帧范围 (0-based 闭区间)。
     * - "all": 整个动画 0..totalFrames-1
     * - "playback": 播放范围 playbackStart..playbackEnd (hold 语义: 范围内每个整数帧都出一帧)
     * - "custom": 自定义范围 (0-based, 允许超出已绘制帧数)
     * 倒置/负数输入安全收敛: start >= 0, end >= start。
     */
    fun resolveFrameRange(
        mode: String,
        totalFrames: Int,
        playbackStart: Int,
        playbackEnd: Int,
        customStart: Int,
        customEnd: Int,
    ): IntRange {
        return when (mode) {
            "playback" -> {
                val s = playbackStart.coerceAtLeast(0)
                s..playbackEnd.coerceAtLeast(s)
            }
            "custom" -> {
                val s = customStart.coerceAtLeast(0)
                s..customEnd.coerceAtLeast(s)
            }
            else -> {
                val total = maxOf(1, totalFrames)
                0..(total - 1)
            }
        }
    }

    /**
     * MP4 短时长循环倍增: 帧数不足 1 秒 (framerate 帧) 时整段重复帧序列至至少 1 秒,
     * 保证生成合法可播时长。framerate <= 0 或空列表原样返回。
     */
    fun expandFramesForMp4MinDuration(frameList: List<Int>, framerate: Int): List<Int> {
        if (framerate <= 0 || frameList.isEmpty() || frameList.size >= framerate) return frameList
        val repeatTimes = (framerate + frameList.size - 1) / frameList.size
        val expanded = ArrayList<Int>(repeatTimes * frameList.size)
        repeat(repeatTimes) { expanded.addAll(frameList) }
        return expanded
    }

    /**
     * GIF 循环次数归一化 (Netscape 扩展语义):
     * - null: 跟随播放循环开关 (循环 → 0 无限, 否则 → -1 不循环)
     * - 0: 无限循环
     * - 正数: 指定循环次数, 上限 65535 (GIF 扩展 16 位无符号限制)
     * - 负数: -1 不循环
     */
    fun normalizeGifRepeatCount(requested: Int?, loopPlayback: Boolean): Int {
        if (requested == null) return if (loopPlayback) 0 else -1
        if (requested == 0) return 0
        if (requested < 0) return -1
        return requested.coerceAtMost(65535)
    }

    /**
     * 解析导出背景方案:
     * - MP4 不支持 Alpha, 透明请求被忽略
     * - 指定背景色 (强制不透明) 时优先于透明模式: 隐藏背景层并逐帧铺底色
     * - 透明模式隐藏背景层; GIF 额外启用透明索引
     */
    fun resolveBackgroundPlan(
        format: String,
        transparentBg: Boolean,
        backgroundColor: Int?,
    ): BackgroundPlan {
        val fmt = format.lowercase()
        val fillColor = backgroundColor?.let { it or (0xFF shl 24) }
        val transparent = transparentBg && fmt != "mp4" && fillColor == null
        return BackgroundPlan(
            hideBackgroundLayer = transparent || fillColor != null,
            gifTransparent = transparent && fmt == "gif",
            fillColor = fillColor,
        )
    }

    /**
     * SRC_OVER 底色合成 (纯整数运算, 语义与 Canvas.drawColor(bg) + drawBitmap(src) 一致):
     * 把 src 像素叠加到不透明底色 bg 上, 输出恒为不透明。
     */
    fun compositeOverBackground(src: Int, bg: Int): Int {
        val a = src ushr 24
        if (a == 255) return src
        if (a == 0) return bg or (0xFF shl 24)
        val invA = 255 - a
        val sr = (src shr 16) and 0xFF
        val sg = (src shr 8) and 0xFF
        val sb = src and 0xFF
        val br = (bg shr 16) and 0xFF
        val bgc = (bg shr 8) and 0xFF
        val bb = bg and 0xFF
        val r = (sr * a + br * invA + 127) / 255
        val g = (sg * a + bgc * invA + 127) / 255
        val b = (sb * a + bb * invA + 127) / 255
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}