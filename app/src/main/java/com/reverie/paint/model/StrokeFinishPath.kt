// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToLong

/** 只在 UI 线程复用。真实输入、滤波输出和已经进入笔画队列的样本可能是三个不同的位置。 */
internal class StrokeContact {
    var x = 0f
    var y = 0f
    var pressure = 1.0
    var tiltX = 0.0
    var tiltY = 0.0
    var rotation = 0.0
    var time = 0L

    fun set(x: Float, y: Float, p: Double, tx: Double, ty: Double, r: Double, ms: Long) {
        this.x = x
        this.y = y
        pressure = p
        tiltX = tx
        tiltY = ty
        rotation = r
        time = ms
    }

    fun copyFrom(s: StrokeContact) = set(s.x, s.y, s.pressure, s.tiltX, s.tiltY, s.rotation, s.time)
    fun distance(s: StrokeContact) = hypot(x - s.x, y - s.y)
}

/** 已转换到文档坐标的抬笔事件。0 压力是常见的离开感应面信号，不能当作真实接触压力。 */
internal data class StrokeLift(
    val x: Float,
    val y: Float,
    val pressure: Float,
    val tiltX: Double,
    val tiltY: Double,
    val rotation: Double,
    val time: Long,
) {
    fun validAfter(lastX: Float, lastY: Float, lastMs: Long, docToDp: Float): Boolean {
        if (!x.isFinite() || !y.isFinite() || time < lastMs || lastMs < 0) return false
        if (!docToDp.isFinite() || docToDp <= 0f) return false
        // 部分驱动会在离开感应面时跳回屏幕原点。按屏幕距离判断，缩放不改变门限。
        val elapsed = (time - lastMs).coerceIn(0, 50)
        return hypot(x - lastX, y - lastY) * docToDp.coerceAtLeast(.0005f) <= 96f + elapsed * 6f
    }

    val hasPressure get() = pressure.isFinite() && pressure > 0f
}

/**
 * 最近真实轨迹的环形缓冲。只在抬笔时查找接回点，MOVE 不搜索、不分配。
 * 开启尾锋时最多暂留一个滤波点，否则同位置 UP 时已落墨的最后一段无法再收细。
 */
internal class StrokeFinishPath {
    private val history = Array(128) { StrokeContact() }
    private var next = 0
    private var used = 0
    private val pending = StrokeContact()
    private var deferred = false
    val sent = StrokeContact()
    val last get() = history[(next + history.lastIndex) % history.size]
    val points = Array(17) { StrokeContact() }
    private val arc = FloatArray(points.size)
    var count = 0
        private set

    fun begin(x: Float, y: Float, p: Double, tx: Double, ty: Double, r: Double, ms: Long) {
        used = 0
        next = 0
        count = 0
        deferred = false
        record(x, y, p, tx, ty, r, ms)
        sent.copyFrom(last)
    }

    fun record(x: Float, y: Float, p: Double, tx: Double, ty: Double, r: Double, ms: Long) {
        if (!x.isFinite() || !y.isFinite()) return
        val time = if (used == 0) ms else max(ms, last.time)
        val same = used > 0 && last.x == x && last.y == y
        val dst = if (same) last else history[next]
        val previous = if (used > 0) last else null
        val pressure = if (p.isFinite() && p > 0.0) p.coerceAtMost(1.0) else previous?.pressure ?: 1.0
        dst.set(
            x, y, pressure,
            if (tx.isFinite()) tx else previous?.tiltX ?: 0.0,
            if (ty.isFinite()) ty else previous?.tiltY ?: 0.0,
            if (r.isFinite()) r else previous?.rotation ?: 0.0,
            time,
        )
        if (!same) {
            next = (next + 1) % history.size
            if (used < history.size) used++
        }
    }

    /** 每次最多发出一条，调用方只把 sent 交给主笔和镜像。 */
    fun emit(x: Float, y: Float, p: Double, tx: Double, ty: Double, r: Double, ms: Long, taper: Boolean): Boolean {
        if (!x.isFinite() || !y.isFinite() || !p.isFinite()) return false
        val sendPending = deferred
        if (sendPending) sent.copyFrom(pending)
        deferred = taper || sendPending
        if (deferred) pending.set(x, y, p, tx, ty, r, ms) else sent.set(x, y, p, tx, ty, r, ms)
        return sendPending || !deferred
    }

    /** 返回离锚点最近线段的终点序号。倒序搜索使交叉处优先选最近一圈，避免沿旧弧回勾。 */
    private fun resumeIndex(anchor: StrokeContact): Int {
        var best = Float.POSITIVE_INFINITY
        var resume = used - 1
        for (i in used - 1 downTo 1) {
            val a = at(i - 1)
            val b = at(i)
            val dx = b.x - a.x
            val dy = b.y - a.y
            val length2 = dx * dx + dy * dy
            if (length2 <= 0f) continue
            val t = (((anchor.x - a.x) * dx + (anchor.y - a.y) * dy) / length2).coerceIn(0f, 1f)
            val d = hypot(a.x + t * dx - anchor.x, a.y + t * dy - anchor.y)
            if (d + .001f >= best) continue
            best = d
            resume = if (t >= .9999f) i + 1 else i
        }
        // 若滤波点在旧轨迹外、环形历史已截断或真实终点就是锚点，直接连接终点。
        if (resume >= used || best > max(.5f, .2f * anchor.distance(last)) ||
            (used == history.size && resume == 1) || anchor.distance(last) == 0f
        ) return used - 1
        // 旧轨迹偶然交叉时，最近投影也可能出现在很早的一圈。放弃不可靠的长绕行。
        val maxArc = 3f * anchor.distance(last)
        var length = anchor.distance(at(resume))
        for (i in resume + 1 until used) {
            length += at(i - 1).distance(at(i))
            if (length > maxArc) return used - 1
        }
        return resume
    }

    private fun at(i: Int) = history[(next + history.size - used + i) % history.size]

    private fun add(s: StrokeContact) {
        if (count > 0 && points[count - 1].distance(s) == 0f) {
            points[count - 1].copyFrom(s)
        } else {
            points[count++].copyFrom(s)
        }
    }

    // 稀疏输入的最后一段可能长达几百像素。先在现有线段上切出收尖起点，
    // 避免画笔引擎把终压从上一采样点开始线性插值，导致整段提前变细。
    private fun splitTaperStart(distance: Float) {
        if (distance <= 0f || count == points.size) return
        for (i in 0 until count) {
            if (arc[i] < distance) continue
            val start = if (i == 0) 0f else arc[i - 1]
            if (distance <= start || distance >= arc[i]) return
            val a = if (i == 0) sent else points[i - 1]
            val fraction = (distance - start) / (arc[i] - start)
            for (j in count downTo i + 1) {
                points[j].copyFrom(points[j - 1])
                arc[j] = arc[j - 1]
            }
            val b = points[i + 1]
            val angle = (b.rotation - a.rotation + 540.0) % 360.0 - 180.0
            val rotation = (a.rotation + angle * fraction + 540.0) % 360.0 - 180.0
            points[i].set(
                a.x + (b.x - a.x) * fraction, a.y + (b.y - a.y) * fraction, a.pressure,
                a.tiltX + (b.tiltX - a.tiltX) * fraction, a.tiltY + (b.tiltY - a.tiltY) * fraction,
                rotation, a.time,
            )
            arc[i] = distance
            count++
            return
        }
    }

    /** 调用前已将合法 UP 写入 history。仅最后一点为终采样，时间不晚于 UP。 */
    fun finish(
        follow: Boolean, pixel: Boolean, taperLength: Float,
        finishCurve: Boolean = true, taper: Double = 0.0,
    ) {
        count = 0
        if (used == 0 || !finishCurve) {
            deferred = false
            return
        }
        val anchor = if (deferred) pending else sent
        if (deferred) add(pending)
        deferred = false
        if (follow && !pixel && used > 1) {
            val first = resumeIndex(anchor)
            val available = used - 1 - first
            val budget = points.lastIndex - count - if (taperLength > 0f) 1 else 0
            val steps = minOf(available, budget)
            for (i in 0 until steps) add(at(first + i * available / steps))
        }
        add(last)
        var total = 0f
        for (i in 0 until count) {
            val prev = if (i == 0) sent else points[i - 1]
            total += prev.distance(points[i])
            arc[i] = total
        }
        if (total <= 0f || pixel) return
        // 沿剩余弧长过渡，不从速度推算坐标。最多每个画笔直径衰减固定比例，微移不会突变。
        val endP = last.pressure
        val fadeLength = minOf(taperLength, total)
        if (fadeLength > 0f) splitTaperStart(total - fadeLength)
        val maxSlope = if (taperLength > 0f) minOf(.12, 1.5 * taper / taperLength) else .12
        var previous = sent
        for (i in 0 until count) {
            val point = points[i]
            val fraction = arc[i].toDouble() / total
            val remaining = total - arc[i]
            val fade = if (fadeLength > 0f) {
                .7 * taper * ((fadeLength - remaining).coerceAtLeast(0f) / taperLength)
            } else 0.0
            val target = (sent.pressure + (endP - sent.pressure) * fraction) * (1.0 - fade)
            val limit = (.04 + point.distance(previous) * maxSlope).coerceAtMost(1.0)
            point.pressure = target.coerceIn(previous.pressure - limit, previous.pressure + limit)
                .coerceIn(minOf(.05, sent.pressure, endP), 1.0)
            if (i < count - 1) {
                point.time = sent.time + ((last.time - sent.time).coerceAtLeast(0L) * fraction).roundToLong()
                point.time = point.time.coerceIn(previous.time, max(previous.time, last.time))
            }
            previous = point
        }
    }
}
