/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.StrokeFilterOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 试画板流线平滑 [ScratchpadSmoothSession] 的行为验证：
 * s<=0.001 恒等直通；中间值单调收敛；clamp 生效时直达目标。
 */
class ScratchpadStreamlineTest {

    private val session = ScratchpadSmoothSession()

    @Test
    fun `brush overrides snap pixels and suppress delayed points without inheriting streamline`() {
        val origin = ScratchPoint(1.1f, 3.8f, .5f)
        val pixel = session.begin(origin, BrushSmoothing(BrushSmoothing.PIXEL))
        assertEquals(1.5f, pixel.x, 0f)
        assertEquals(3.5f, pixel.y, 0f)
        assertEquals(null, session.tailPoint())
        val neighbor = origin.copy(x = 2.2f)
        assertEquals(null, session.sample(neighbor, 1.0, 1f))
        assertEquals(neighbor.copy(x = 2.5f, y = 3.5f), session.tailPoint())
        val delayed = BrushSmoothing(
            BrushSmoothing.STABILIZER, options = StrokeFilterOptions(delay = 15.0, finishCurve = false),
        )
        session.begin(origin, delayed)
        val next = origin.copy(x = 8f)
        assertEquals(null, session.sample(next, .8, 1f))
        assertEquals(null, session.tailPoint())
        session.begin(origin, BrushSmoothing(BrushSmoothing.OFF))
        assertEquals(next, session.sample(next, 1.0, 1f))
    }

    private fun singleStep(
        s: Double,
        sx: Double,
        sy: Double,
        tx: Float,
        ty: Float,
        pxToDp: Float = 1f,
    ): Pair<Double, Double> {
        session.start(sx.toFloat(), sy.toFloat())
        session.move(ScratchPoint(tx, ty, 0.8f), s, pxToDp)
        return session.sx to session.sy
    }

    @Test
    fun `session preserves raw endpoint and sensors while following the main stroke`() {
        val path = com.reverie.paint.model.StrokeStreamline()
        session.start(100f, 75f)
        path.begin(100f, 75f)
        repeat(100) {
            val raw = ScratchPoint(115f + 15 * it, 75f + it % 3, .7f, 5f, -4f, 21f, it * 8L)
            val result = session.move(raw, 0.85, 0.5f)
            path.move(raw.x, raw.y, 0.85, 0.5f)
            assertEquals(raw.copy(x = path.x.toFloat(), y = path.y.toFloat()), result)
            assertEquals(raw, session.lastRaw)
        }
        session.reset()
        assertEquals(null, session.lastRaw)
    }

    // =========================================================================
    // 1. s <= 0.001 恒等直通
    // =========================================================================

    @Test
    fun `s zero returns target exactly`() {
        val (x, y) = singleStep(0.0, 12.0, 34.0, 56f, 78f)
        assertEquals(56.0, x, 0.0)
        assertEquals(78.0, y, 0.0)
    }

    @Test
    fun `s at passthrough threshold returns target exactly`() {
        val (x, y) = singleStep(0.001, -100.0, 250.0, -3f, 7f)
        assertEquals(-3.0, x, 0.0)
        assertEquals(7.0, y, 0.0)
    }

    @Test
    fun `passthrough is identical from any smoothed state`() {
        for (s in listOf(0.0, 0.0005, 0.001)) {
            val (x, y) = singleStep(s, 999.0, -999.0, 1f, 2f)
            assertEquals(1.0, x, 0.0)
            assertEquals(2.0, y, 0.0)
        }
    }

    // =========================================================================
    // 2. 中间强度：单调趋近并收敛
    // =========================================================================

    @Test
    fun `mid strength moves toward target but not past it`() {
        val (x, _) = singleStep(0.5, 0.0, 0.0, 100f, 0f)
        assertTrue(x > 0.0 && x < 100.0)
    }

    @Test
    fun `mid strength output is monotonic toward target`() {
        session.start(0f, 0f)
        var prevDist = hypot(100.0, 50.0)
        repeat(50) {
            session.move(ScratchPoint(100f, 50f, 1f), 0.5, 1f)
            val d = hypot(100.0 - session.sx, 50.0 - session.sy)
            assertTrue(d <= prevDist)
            prevDist = d
        }
    }

    @Test
    fun `repeated application converges to target`() {
        session.start(0f, 0f)
        repeat(2000) {
            session.move(ScratchPoint(300f, -120f, 1f), 0.4, 1f)
        }
        assertTrue(abs(session.sx - 300.0) < 0.01)
        assertTrue(abs(session.sy + 120.0) < 0.01)
    }

    @Test
    fun `higher strength lags more in a single step`() {
        // 流线越强平滑越强，单步向目标移动越少（滞后更多）
        val (weakX, _) = singleStep(0.3, 0.0, 0.0, 100f, 0f)
        val (strongX, _) = singleStep(0.9, 0.0, 0.0, 100f, 0f)
        assertTrue(weakX > strongX)
    }

    @Test
    fun `fast diagonal strokes leave the same small visible gap on denser scratchpads`() {
        val (x, y) = singleStep(0.85, 0.0, 0.0, 120f, -160f)
        val (xx, yy) = singleStep(0.85, 0.0, 0.0, 240f, -320f, pxToDp = 0.5f)
        assertEquals(x, xx / 2, 1e-4)
        assertEquals(y, yy / 2, 1e-4)
        assertTrue(hypot(x - 120, y + 160) < 24.0)
    }

    // =========================================================================
    // 3. clamp：极小非零强度 + 远距离时 adaptiveBoost 把 alpha 推过 1.0，一步直达目标
    // =========================================================================

    @Test
    fun `tiny nonzero strength snaps to target via alpha clamp`() {
        // s=0.002: baseAlpha ~= 0.99; distToTarget >= 150 时 boost=0.015, alpha clamp 到 1.0
        val (x, y) = singleStep(0.002, 0.0, 0.0, 200f, 0f)
        assertEquals(200.0, x, 0.0)
        assertEquals(0.0, y, 0.0)
    }

    // =========================================================================
    // 4. 负值/超界强度被 coerce，不产生 NaN 或发散
    // =========================================================================

    @Test
    fun `out of range strength behaves like mid strength without nan`() {
        for (s in listOf(-1.0, 2.0, 100.0)) {
            val (x, y) = singleStep(s, 0.0, 0.0, 80f, 60f)
            assertTrue(!x.isNaN() && !y.isNaN())
            assertTrue(x in 0.0..80.0 && y in 0.0..60.0)
        }
    }

    @Test
    fun `real lift bypasses preview threshold but duplicate does not draw twice`() {
        val down = ScratchPoint(2f, 3f, .4f)
        val lift = ScratchPoint(2.01f, 3f, .7f, 3f, -5f, 120f, 8L)
        for (smoothing in listOf(null, BrushSmoothing(BrushSmoothing.OFF))) {
            session.begin(down, smoothing)
            assertEquals(lift, session.tailPoint(lift))
            assertEquals(null, session.tailPoint(lift.copy(x = 2f)))
        }
    }

    @Test
    fun `real lift respects pixel centers and disabled stabilizer finish`() {
        val down = ScratchPoint(2f, 3f, .4f)
        val lift = down.copy(x = 4.1f, y = 7.9f)
        session.begin(down, BrushSmoothing(BrushSmoothing.PIXEL))
        assertEquals(lift.copy(x = 4.5f, y = 7.5f), session.tailPoint(lift))
        val options = StrokeFilterOptions(finishCurve = false)
        session.begin(down, BrushSmoothing(BrushSmoothing.STABILIZER, options = options))
        assertEquals(null, session.tailPoint(lift))
    }
}
