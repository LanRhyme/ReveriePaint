/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 摄影机关键帧 (播放与导出级): 文档坐标系的平移/缩放/旋转, 随时间线性插值。
 * 作用于播放预览与导出成片, 不改变文档像素与作画坐标 (animatics 语义)。
 */
data class CameraKey(
    var time: Int,
    var tx: Float = 0f,
    var ty: Float = 0f,
    var scale: Float = 1f,
    var rotDeg: Float = 0f,
)

object AnimationCameraModel {
    const val ASSET_NAME = "reverie.anim.camera"
    const val MAX_KEYS = 256

    /** 紧凑文本: `time,tx,ty,scale,rot;...` */
    fun encode(keys: List<CameraKey>): String =
        keys.joinToString(";") { "${it.time},${it.tx},${it.ty},${it.scale},${it.rotDeg}" }

    fun decode(text: String?): List<CameraKey> {
        if (text.isNullOrBlank()) return emptyList()
        val out = ArrayList<CameraKey>()
        for (part in text.split(';')) {
            val f = part.split(',')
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
    fun interpolate(keys: List<CameraKey>, time: Int): CameraKey {
        if (keys.isEmpty()) return CameraKey(time)
        if (time <= keys.first().time) return keys.first().copy(time = time)
        if (time >= keys.last().time) return keys.last().copy(time = time)
        var lo = 0
        while (lo + 1 < keys.size && keys[lo + 1].time <= time) lo++
        val a = keys[lo]
        val b = keys[lo + 1]
        val span = (b.time - a.time).coerceAtLeast(1)
        val t = (time - a.time).toFloat() / span
        return CameraKey(
            time = time,
            tx = a.tx + (b.tx - a.tx) * t,
            ty = a.ty + (b.ty - a.ty) * t,
            scale = a.scale + (b.scale - a.scale) * t,
            rotDeg = a.rotDeg + (b.rotDeg - a.rotDeg) * t,
        )
    }

    fun isIdentity(k: CameraKey): Boolean =
        k.tx == 0f && k.ty == 0f && k.scale == 1f && k.rotDeg == 0f
}