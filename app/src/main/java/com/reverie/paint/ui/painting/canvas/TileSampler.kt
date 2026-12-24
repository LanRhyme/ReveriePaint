// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.canvas

import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import com.reverie.paint.model.CanvasPose
import com.reverie.paint.model.DisplayTileGrid

/** 一个屏幕像素在瓦片纹理中的边长，最多读到相邻瓦片预留的过滤边界。 */
internal fun tileSampleWidth(
    scale: Float,
    sample: Int,
    hardware: Boolean,
    border: Int = DisplayTileGrid.BORDER,
): Float {
    // 前缓冲的局部笔迹在软件 Canvas 上烘焙，必须继续用平台过滤。
    if (!hardware || !scale.isFinite() || scale <= 0f || sample < 1) return 1f
    return (1f / (scale * sample)).coerceAtMost(2f * border)
}

/**
 * 视口变换或瓦片连续更新期间出现慢帧时，暂用平台过滤，避免在两种采样间逐帧跳变。
 * 帧间隔和内容变化间隔分别计时。光标等空刷新不延长等待，也不会让补画自身形成刷新循环。
 */
internal class TileSamplingMotion {
    private var previous: CanvasPose? = null
    private var previousRevision = 0L
    private var lastDrawAt = 0L
    private var changedAt = 0L
    private var settleAt = 0L
    private var redrawAt = 0L
    private var deferred = false

    var redrawDelay = 0L
        private set

    fun defer(pose: CanvasPose?, now: Long, revision: Long = 0L): Boolean {
        val elapsed = now - changedAt
        val moved = pose != previous
        if (moved || revision != previousRevision) {
            // 间隔较长的单次编辑（如撤销）直接高清显示。慢速拖动画布允许更长的帧间隔。
            val continuous = elapsed <= (if (moved) BURST_MS else SETTLE_MS) || (deferred && now < settleAt)
            deferred = previous != null && pose != null && continuous &&
                (deferred || now - lastDrawAt >= SLOW_FRAME_MS)
            // 慢设备上引擎合批后两次发布可能相隔 150 ms 以上，避免在两批笔迹间反复切换过滤。
            if (deferred) settleAt = now + if (moved) SETTLE_MS else EDIT_SETTLE_MS
            previous = pose
            previousRevision = revision
            changedAt = now
        } else if (now >= settleAt) {
            deferred = false
        }
        lastDrawAt = now
        redrawDelay = 0L
        // 绘制中切换到手势，可能需要早于已排队的补画恢复清晰度。
        if (deferred && (now >= redrawAt || settleAt < redrawAt)) {
            redrawAt = settleAt
            redrawDelay = redrawAt - now
        }
        return deferred
    }

    private companion object {
        const val SLOW_FRAME_MS = 25L
        const val SETTLE_MS = 120L
        const val EDIT_SETTLE_MS = 240L
        const val BURST_MS = 300L
    }
}

/**
 * 按需编译三种独立的采样程序，避免 GPU 在普通缩放下承担全部分支的采样成本。
 * 用瓦片局部坐标计算覆盖率，避免奇数尺寸画布的半像素偏移，
 * 也避免大坐标下的精度损失。输入和输出均为预乘颜色，不对透明像素单独锐化。
 */
@RequiresApi(33)
internal class TileSampler {
    private var magnify: RuntimeShader? = null
    private var shrink: RuntimeShader? = null
    private var wide: RuntimeShader? = null
    private var active: RuntimeShader? = null
    // 用无纹理的着色器解绑，避免闲置程序一直持有旧文档或旧窗口的瓦片。
    private val empty = LinearGradient(0f, 0f, 1f, 0f, 0, 0, Shader.TileMode.CLAMP)
    private var lastWidth = 0f

    fun releaseInput() {
        active?.setInputShader("tile", empty)
        active = null
        lastWidth = 0f
    }

    fun bind(bitmap: BitmapShader, matrix: Matrix, width: Float): Shader {
        val shader = when {
            width < 1f -> magnify ?: RuntimeShader(MAGNIFY).also { magnify = it }
            width <= 3f -> shrink ?: RuntimeShader(SHRINK).also { shrink = it }
            else -> wide ?: RuntimeShader(WIDE).also { wide = it }
        }
        if (active !== shader) {
            releaseInput()
            active = shader
        }
        if (width != lastWidth) {
            shader.setFloatUniform("span", width)
            lastWidth = width
        }
        // RuntimeShader 的子着色器默认用最近邻，不继承 Paint 的过滤方式。
        bitmap.filterMode = BitmapShader.FILTER_MODE_LINEAR
        bitmap.setLocalMatrix(null)
        shader.setInputShader("tile", bitmap)
        shader.setLocalMatrix(matrix)
        return shader
    }
}

// 缩小时按像素覆盖面积加权。每个轴上将相邻两个像素的权重合并成一次线性采样：
// 长度 n ∈ [0, 2] 的边段中，靠内像素占 min(1, n)，靠外像素占 max(n - 1, 0)。
// 以整像素边界切分后，常规缩小只需 2×2 次采样，超过三倍缩小才需要 3×3 次。
private const val INPUT = """
    uniform shader tile;
    uniform float span;
"""

private const val MAGNIFY = INPUT + """
    half4 main(float2 p) {
        // 开启放大插值时，逐渐收紧像素中心附近的混色范围，保留连续过渡。
        float2 f = fract(p - 0.5);
        float2 ease = f * f * (3.0 - 2.0 * f);
        return tile.eval(p + (ease - f) * (1.0 - span));
    }
"""

private const val AREA = INPUT + """
    float2 offset(float2 n) {
        return 1.0 - 1.0 / max(n, float2(1.0));
    }
"""

private const val SHRINK = AREA + """
    half4 main(float2 p) {
        float2 edge = floor(p + 0.5);
        float2 a = 0.5 * span + (edge - p);
        float2 b = span - a;
        float2 lo = edge - 0.5 - offset(a);
        float2 hi = edge + 0.5 + offset(b);
        float2 t = b / span;
        return mix(mix(tile.eval(lo), tile.eval(float2(hi.x, lo.y)), t.x),
                   mix(tile.eval(float2(lo.x, hi.y)), tile.eval(hi), t.x), t.y);
    }
"""

private const val WIDE = AREA + """
    half4 main(float2 p) {
        // 中间一个像素完整覆盖，两边各至多两个像素。
        float2 c = floor(p) + 0.5;
        float2 a = 0.5 * (span - 1.0) + (c - p);
        float2 b = span - 1.0 - a;
        float2 lo = c - 1.0 - offset(a);
        float2 hi = c + 1.0 + offset(b);
        float4 top = tile.eval(lo) * a.x + tile.eval(float2(c.x, lo.y)) + tile.eval(float2(hi.x, lo.y)) * b.x;
        float4 mid = tile.eval(float2(lo.x, c.y)) * a.x + tile.eval(c) + tile.eval(float2(hi.x, c.y)) * b.x;
        float4 bot = tile.eval(float2(lo.x, hi.y)) * a.x + tile.eval(float2(c.x, hi.y)) + tile.eval(hi) * b.x;
        return half4((top * a.y + mid + bot * b.y) / (span * span));
    }
"""
