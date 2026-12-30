/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 摄影机关键帧 (播放与导出级): 文档坐标系的平移/缩放/旋转, 随时间线性插值。
 * 作用于播放预览与导出成片, 不改变文档像素与作画坐标 (animatics 语义)。
 */
data class CameraKey(
    val time: Int,
    val tx: Float = 0f,
    val ty: Float = 0f,
    val scale: Float = 1f,
    val rotDeg: Float = 0f,
)

object AnimationCameraModel {
    const val ASSET_NAME = "reverie.anim.camera"
    const val MAX_KEYS = 256
    private const val MAX_COMPONENT = 1_000_000f

    /** Strict editor and archive limits. The Android legacy decoder below can also repair old lists. */
    fun valid(keys: List<CameraKey>): Boolean {
        if (keys.size > MAX_KEYS) return false
        var previous = -1
        for (key in keys) {
            if (key.time <= previous || key.time > AnimationCycleModel.MAX_TIME ||
                !(key.scale > 0.05f && key.scale <= 20f) ||
                key.tx !in -MAX_COMPONENT..MAX_COMPONENT || key.ty !in -MAX_COMPONENT..MAX_COMPONENT ||
                key.rotDeg !in -MAX_COMPONENT..MAX_COMPONENT
            ) return false
            previous = key.time
        }
        return true
    }

    /** 紧凑文本: `time,tx,ty,scale,rot;...` */
    fun encode(keys: List<CameraKey>): String =
        keys.joinToString(";") { "${it.time},${it.tx},${it.ty},${it.scale},${it.rotDeg}" }

    fun decode(text: String?): List<CameraKey> {
        if (text.isNullOrBlank()) return emptyList()
        val out = ArrayList<CameraKey>()
        for (part in text.splitToSequence(';')) {
            val f = part.split(',', limit = 6)
            if (f.size != 5) continue
            val t = f[0].trim().toIntOrNull() ?: continue
            val tx = f[1].trim().toFloatOrNull() ?: continue
            val ty = f[2].trim().toFloatOrNull() ?: continue
            val s = f[3].trim().toFloatOrNull() ?: continue
            val r = f[4].trim().toFloatOrNull() ?: continue
            if (t < 0 || !s.isFinite() || s <= 0.05f || s > 20f) continue
            if (!tx.isFinite() || !ty.isFinite() || !r.isFinite()) continue
            out += CameraKey(t, tx, ty, s, r)
            if (out.size >= MAX_KEYS) break
        }
        return normalize(out)
    }

    /** 按时间排序, 同时间去重 (保留后者) */
    fun normalize(keys: List<CameraKey>): List<CameraKey> =
        keys.sortedBy { it.time }.fold(mutableListOf<CameraKey>()) { acc, k ->
            if (acc.isNotEmpty() && acc.last().time == k.time) acc[acc.lastIndex] = k else acc.add(k)
            acc
        }

    /** 时间 [time] 处的插值摄影机参数; 空列表返回单位变换; 区间外夹到端点 */
    fun interpolate(keys: List<CameraKey>, time: Int): CameraKey =
        sample(keys, time) { tx, ty, scale, rotation -> CameraKey(time, tx, ty, scale, rotation) }

    /** Sample in original document time. The inline callback can write into a reusable draw buffer. */
    inline fun <T> sample(
        keys: List<CameraKey>, time: Int, result: (tx: Float, ty: Float, scale: Float, rotDeg: Float) -> T,
    ): T {
        if (keys.isEmpty()) return result(0f, 0f, 1f, 0f)
        var lo = 0
        var hi = keys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[mid].time <= time) lo = mid + 1 else hi = mid
        }
        val a = keys[(lo - 1).coerceAtLeast(0)]
        if (lo == 0 || lo == keys.size || a.time == time) return result(a.tx, a.ty, a.scale, a.rotDeg)
        val b = keys[lo]
        val t = (time - a.time).toFloat() / (b.time - a.time)
        return result(
            a.tx + (b.tx - a.tx) * t,
            a.ty + (b.ty - a.ty) * t,
            a.scale + (b.scale - a.scale) * t,
            a.rotDeg + (b.rotDeg - a.rotDeg) * t,
        )
    }

    fun isIdentity(k: CameraKey): Boolean =
        k.tx == 0f && k.ty == 0f && k.scale == 1f && k.rotDeg == 0f
}
