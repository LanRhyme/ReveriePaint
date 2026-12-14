/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingWindowClampTest {

    /** 默认父级 2560x1600、把手 400x200、留 48px, 各用例只覆盖自己关心的入参 */
    private fun clamp(
        x: Float,
        y: Float,
        parentW: Float = 2560f,
        parentH: Float = 1600f,
        gripLeft: Float = 0f,
        gripTop: Float = 0f,
        gripW: Float = 400f,
        gripH: Float = 200f,
        keepInsidePx: Float = 48f,
        out: WindowOrigin = WindowOrigin(),
    ): WindowOrigin = clampPlacedWindowOrigin(
        x, y, parentW, parentH, gripLeft, gripTop, gripW, gripH, keepInsidePx, out,
    )

    @Test
    fun `landscape parent lets the window travel past the old portrait width`() {
        val origin = clamp(x = 2000f, y = 100f)
        assertEquals(2000f, origin.x)
        assertEquals(100f, origin.y)
    }

    @Test
    fun `right and bottom keep forty eight pixels of the top handle inside`() {
        val origin = clamp(x = 2700f, y = 1700f)
        assertEquals(2512f, origin.x)
        assertEquals(1552f, origin.y)
    }

    @Test
    fun `left overflow keeps forty eight pixels inside and top handle cannot leave`() {
        val origin = clamp(x = -400f, y = -20f)
        assertEquals(-352f, origin.x)
        assertEquals(0f, origin.y)
    }

    @Test
    fun `non positive parent returns origin unchanged`() {
        val origin = clamp(x = -350f, y = 9999f, parentW = 0f, gripW = 200f, gripH = 100f)
        assertEquals(-350f, origin.x)
        assertEquals(9999f, origin.y)
    }

    @Test
    fun `window smaller than the grip stays fully grabbable`() {
        val origin = clamp(x = -10f, y = 2000f, gripW = 40f, gripH = 30f)
        assertEquals(0f, origin.x)
        assertEquals(1570f, origin.y)
    }

    @Test
    fun `centered pill keeps forty eight pixels of the grip inside`() {
        val right = clamp(x = 3000f, y = 0f, gripLeft = 76f, gripW = 60f, gripH = 16f)
        assertEquals(2436f, right.x)
        assertEquals(0f, right.y)

        val left = clamp(x = -1000f, y = -20f, gripLeft = 76f, gripW = 60f, gripH = 16f)
        assertEquals(-88f, left.x)
        assertEquals(0f, left.y)
    }

    @Test
    fun `narrow left grip stays fully inside the parent`() {
        val left = clamp(x = -500f, y = -100f, gripLeft = 6f, gripTop = 13f, gripW = 14f, gripH = 28f)
        assertEquals(-6f, left.x)
        assertEquals(-13f, left.y)

        val right = clamp(x = 4000f, y = 4000f, gripLeft = 6f, gripTop = 13f, gripW = 14f, gripH = 28f)
        assertEquals(2540f, right.x)
        assertEquals(1559f, right.y)
    }

    @Test
    fun `reused result holder is filled in place without allocating`() {
        val reuse = WindowOrigin()
        val first = clamp(x = 2700f, y = 1700f, out = reuse)
        assertSame(reuse, first)
        assertEquals(2512f, reuse.x)
        assertEquals(1552f, reuse.y)

        // 同一个容器再夹一次: 上次的结果不能残留
        clamp(x = 100f, y = 200f, out = reuse)
        assertEquals(100f, reuse.x)
        assertEquals(200f, reuse.y)
    }

    @Test
    fun `unpositioned sentinel only matches exact minus one pair or non finite coordinates`() {
        assertTrue(isFloatingWindowUnpositioned(FLOATING_WINDOW_UNPOSITIONED, FLOATING_WINDOW_UNPOSITIONED))
        assertFalse(isFloatingWindowPositioned(-1f, -1f))
        assertTrue(isFloatingWindowUnpositioned(Float.NaN, 100f))
        assertTrue(isFloatingWindowUnpositioned(100f, Float.POSITIVE_INFINITY))
    }

    @Test
    fun `negative clamped coordinates on left or top left are treated as positioned`() {
        // 左沿出屏: 仅 X 为负 (包括刚好 x == -1f)
        assertTrue(isFloatingWindowPositioned(-2f, 278f))
        assertTrue(isFloatingWindowPositioned(-352f, 0f))
        assertTrue(isFloatingWindowPositioned(-1f, 200f))
        // 顶沿出屏: 仅 Y 为负 (包括刚好 y == -1f)
        assertTrue(isFloatingWindowPositioned(500f, -12f))
        assertTrue(isFloatingWindowPositioned(200f, -1f))
        // 左上角出屏: 双轴同时为负 (如横向笔刷窗夹取结果 -6f, -13f)
        val topLeft = clamp(x = -500f, y = -100f, gripLeft = 6f, gripTop = 13f, gripW = 14f, gripH = 28f)
        assertTrue(isFloatingWindowPositioned(topLeft.x, topLeft.y))
        assertFalse(isFloatingWindowUnpositioned(topLeft.x, topLeft.y))
    }

    @Test
    fun `captureEdgeAnchor picks nearest edges across all quadrants and ties to top left`() {
        // 左上象限
        val tl = captureEdgeAnchor(x = 24f, y = 36f, panelW = 200f, panelH = 300f, parentW = 2560f, parentH = 1600f)!!
        assertFalse(tl.anchorRight)
        assertFalse(tl.anchorBottom)
        assertEquals(24f, tl.marginX)
        assertEquals(36f, tl.marginY)

        // 右下象限
        val br = captureEdgeAnchor(x = 2300f, y = 1260f, panelW = 200f, panelH = 300f, parentW = 2560f, parentH = 1600f)!!
        assertTrue(br.anchorRight)
        assertTrue(br.anchorBottom)
        assertEquals(60f, br.marginX)
        assertEquals(40f, br.marginY)

        // 右上象限
        val tr = captureEdgeAnchor(x = 2340f, y = 20f, panelW = 200f, panelH = 300f, parentW = 2560f, parentH = 1600f)!!
        assertTrue(tr.anchorRight)
        assertFalse(tr.anchorBottom)
        assertEquals(20f, tr.marginX)
        assertEquals(20f, tr.marginY)

        // 左下象限
        val bl = captureEdgeAnchor(x = 16f, y = 1280f, panelW = 200f, panelH = 300f, parentW = 2560f, parentH = 1600f)!!
        assertFalse(bl.anchorRight)
        assertTrue(bl.anchorBottom)
        assertEquals(16f, bl.marginX)
        assertEquals(20f, bl.marginY)

        // 居中平分时归左/顶
        val center = captureEdgeAnchor(x = 1180f, y = 650f, panelW = 200f, panelH = 300f, parentW = 2560f, parentH = 1600f)!!
        assertFalse(center.anchorRight)
        assertFalse(center.anchorBottom)
        assertEquals(1180f, center.marginX)
        assertEquals(650f, center.marginY)

        // 主动负边距藏边
        val offLeft = captureEdgeAnchor(x = -60f, y = 1400f, panelW = 200f, panelH = 300f, parentW = 2560f, parentH = 1600f)!!
        assertFalse(offLeft.anchorRight)
        assertTrue(offLeft.anchorBottom)
        assertEquals(-60f, offLeft.marginX)
        assertEquals(-100f, offLeft.marginY)

        // 未定位哨兵与非法父尺寸返回 null
        assertNull(captureEdgeAnchor(-1f, -1f, 200f, 300f, 2560f, 1600f))
        assertNull(captureEdgeAnchor(10f, 10f, 200f, 300f, 0f, 1600f))
        assertNull(captureEdgeAnchor(10f, 10f, 200f, 300f, 2560f, -10f))
    }

    @Test
    fun `resolveEdgeAnchor preserves margins across split screen and rotation without drift`() {
        val out = WindowOrigin()
        // 横屏右下角距边 (40, 24)
        val anchor = captureEdgeAnchor(
            x = 2320f, y = 1276f,
            panelW = 200f, panelH = 300f,
            parentW = 2560f, parentH = 1600f,
        )!!

        // 分屏缩窄 (1200x1600): 仍然贴右下保持 40px / 24px
        resolveEdgeAnchor(anchor, 200f, 300f, 1200f, 1600f, 0f, 0f, 200f, 38f, 48f, out)
        assertEquals(960f, out.x)
        assertEquals(1276f, out.y)

        // 退出分屏恢复 2560x1600: 零漂移回到原坐标
        resolveEdgeAnchor(anchor, 200f, 300f, 2560f, 1600f, 0f, 0f, 200f, 38f, 48f, out)
        assertEquals(2320f, out.x)
        assertEquals(1276f, out.y)

        // 旋转到竖屏 1600x2560: 同角落距边
        resolveEdgeAnchor(anchor, 200f, 300f, 1600f, 2560f, 0f, 0f, 200f, 38f, 48f, out)
        assertEquals(1360f, out.x)
        assertEquals(2236f, out.y)
    }

    @Test
    fun `resolveEdgeAnchor keeps positive-margin window inside narrow screen and falls back to grip when oversized or tucked`() {
        val out = WindowOrigin()
        // 原本在屏幕内靠左 500px、靠顶 400px（在 1000x800 下：left=500 vs right=300 -> anchorRight, margin=300? 用 300px 左边距）
        val anchorLeft = FloatingEdgeAnchor(anchorRight = false, anchorBottom = false, marginX = 300f, marginY = 400f)
        // 缩窄到 450x500（面板 200x300）：整窗贴边而不半截掉出屏幕
        resolveEdgeAnchor(anchorLeft, 200f, 300f, 450f, 500f, 0f, 0f, 200f, 38f, 48f, out)
        assertEquals(250f, out.x)
        assertEquals(200f, out.y)

        // 面板本身比窄屏还宽（面板 400x300，屏幕 300x500）：回退按把手夹取
        val oversized = FloatingEdgeAnchor(anchorRight = true, anchorBottom = false, marginX = 20f, marginY = 20f)
        resolveEdgeAnchor(oversized, 400f, 300f, 300f, 500f, 170f, 0f, 60f, 16f, 48f, out)
        assertEquals(-120f, out.x)
        assertEquals(20f, out.y)

        // 面板超宽且边距推向右侧超出范围：把手夹取到右缘留 48px
        val oversizedOverflowRight = FloatingEdgeAnchor(anchorRight = false, anchorBottom = false, marginX = 300f, marginY = 20f)
        resolveEdgeAnchor(oversizedOverflowRight, 400f, 300f, 300f, 500f, 170f, 0f, 60f, 16f, 48f, out)
        assertEquals(82f, out.x)
        assertEquals(20f, out.y)

        // 用户主动负边距藏在右边外，缩窄屏幕后仍保持藏边并留 48px 把手可抓
        val tuckedRight = FloatingEdgeAnchor(anchorRight = true, anchorBottom = false, marginX = -150f, marginY = 50f)
        val first = resolveEdgeAnchor(tuckedRight, 200f, 300f, 800f, 600f, 0f, 0f, 200f, 38f, 48f, out)
        assertSame(out, first)
        assertEquals(750f, out.x)
        assertEquals(50f, out.y)
    }

    @Test
    fun `FloatingEdgeAnchor encode decode roundtrips and rejects malformed input`() {
        val a = FloatingEdgeAnchor(anchorRight = true, anchorBottom = false, marginX = 12.5f, marginY = -30f)
        assertEquals(a, FloatingEdgeAnchor.decode(a.encode()))

        val b = FloatingEdgeAnchor(anchorRight = false, anchorBottom = true, marginX = 0f, marginY = 48.25f)
        assertEquals(b, FloatingEdgeAnchor.decode(b.encode()))

        assertNull(FloatingEdgeAnchor.decode(null))
        assertNull(FloatingEdgeAnchor.decode(""))
        assertNull(FloatingEdgeAnchor.decode("X:10,T:20"))
        assertNull(FloatingEdgeAnchor.decode("L:NaN,T:20"))
        assertNull(FloatingEdgeAnchor.decode("L:10,B:Infinity"))
        assertNull(FloatingEdgeAnchor.decode("L:10"))
    }

    @Test
    fun `resolveCollapseTransitionOrigin pins TOP_GRIP vertical panels to top grip bar and restores origin on expand`() {
        val out = WindowOrigin()
        val hostW = 1280f
        val hostH = 800f
        val snap = 64f
        val oldW = 100f
        val oldH = 400f
        val collapsedW = 212f
        val collapsedH = 84f

        // 右侧贴边靠下：收起时顶部（横条）Y 不变，右缘贴边对齐
        resolveCollapseTransitionOrigin(
            originX = 1150f,
            originY = 300f,
            oldW = oldW,
            oldH = oldH,
            newW = collapsedW,
            newH = collapsedH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.TOP_GRIP,
            out = out,
        )
        assertEquals(300f, out.y)
        assertEquals(1150f + oldW - collapsedW, out.x)

        // 再展开回原尺寸：还原为原本的 (1150f, 300f)
        resolveCollapseTransitionOrigin(
            originX = out.x,
            originY = out.y,
            oldW = collapsedW,
            oldH = collapsedH,
            newW = oldW,
            newH = oldH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.TOP_GRIP,
            out = out,
        )
        assertEquals(1150f, out.x)
        assertEquals(300f, out.y)

        // 左侧贴边：收起时左缘与顶部横条均原地不动
        resolveCollapseTransitionOrigin(
            originX = 24f,
            originY = 250f,
            oldW = oldW,
            oldH = oldH,
            newW = collapsedW,
            newH = collapsedH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.TOP_GRIP,
            out = out,
        )
        assertEquals(24f, out.x)
        assertEquals(250f, out.y)

        // 屏幕中央：收起时顶部横条 Y 保持不变，水平以原中心对称；再展开还原
        resolveCollapseTransitionOrigin(
            originX = 540f,
            originY = 200f,
            oldW = oldW,
            oldH = oldH,
            newW = collapsedW,
            newH = collapsedH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.TOP_GRIP,
            out = out,
        )
        assertEquals(200f, out.y)
        assertEquals(540f + (oldW - collapsedW) / 2f, out.x)
        resolveCollapseTransitionOrigin(
            originX = out.x,
            originY = out.y,
            oldW = collapsedW,
            oldH = collapsedH,
            newW = oldW,
            newH = oldH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.TOP_GRIP,
            out = out,
        )
        assertEquals(540f, out.x)
        assertEquals(200f, out.y)
    }

    @Test
    fun `resolveCollapseTransitionOrigin pins LEFT_GRIP horizontal panels and clamps bottom expansion safely`() {
        val out = WindowOrigin()
        val hostW = 1280f
        val hostH = 800f
        val snap = 64f
        val oldW = 480f
        val oldH = 96f
        val collapsedW = 212f
        val collapsedH = 84f

        // 右半屏横向面板收起：左缘抓握条 X 不变，Y 按原横条中心对称；展开后还原
        resolveCollapseTransitionOrigin(
            originX = 760f,
            originY = 620f,
            oldW = oldW,
            oldH = oldH,
            newW = collapsedW,
            newH = collapsedH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.LEFT_GRIP,
            out = out,
        )
        assertEquals(760f, out.x)
        assertEquals(620f + (oldH - collapsedH) / 2f, out.y)
        resolveCollapseTransitionOrigin(
            originX = out.x,
            originY = out.y,
            oldW = collapsedW,
            oldH = collapsedH,
            newW = oldW,
            newH = oldH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.LEFT_GRIP,
            out = out,
        )
        assertEquals(760f, out.x)
        assertEquals(620f, out.y)

        // 接近底部边缘时展开竖向面板：向上安全夹取不掉出底边
        resolveCollapseTransitionOrigin(
            originX = 1100f,
            originY = 700f,
            oldW = collapsedW,
            oldH = collapsedH,
            newW = 100f,
            newH = 400f,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = snap,
            mode = FloatingCollapseAnchorMode.TOP_GRIP,
            out = out,
        )
        assertEquals(hostH - 400f, out.y)
        assertTrue(out.x in 0f..(hostW - 100f))
    }

    @Test
    fun `resolveCollapseTransitionOrigin centers TOP_CENTER panels at external pill without edge snap`() {
        val out = WindowOrigin()
        val hostW = 1280f
        val hostH = 800f
        val panelW = 212f
        val panelH = 290f
        val ballSize = 46f

        // 贴近左边时收起：依然锚定在面板顶部正中外置横条中心，不吸附到 x=0
        resolveCollapseTransitionOrigin(
            originX = 0f,
            originY = 120f,
            oldW = panelW,
            oldH = panelH,
            newW = ballSize,
            newH = ballSize,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = 0f,
            mode = FloatingCollapseAnchorMode.TOP_CENTER,
            out = out,
        )
        assertEquals((panelW - ballSize) / 2f, out.x)
        assertEquals(120f, out.y)

        // 从该球位置展开：精准还原到原本的 (0f, 120f)
        resolveCollapseTransitionOrigin(
            originX = out.x,
            originY = out.y,
            oldW = ballSize,
            oldH = ballSize,
            newW = panelW,
            newH = panelH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = 0f,
            mode = FloatingCollapseAnchorMode.TOP_CENTER,
            out = out,
        )
        assertEquals(0f, out.x)
        assertEquals(120f, out.y)

        // 贴近右下边界时收起/展开：水平与垂直均安全夹取在宿主范围内
        resolveCollapseTransitionOrigin(
            originX = hostW - 60f,
            originY = hostH - 120f,
            oldW = ballSize,
            oldH = ballSize,
            newW = panelW,
            newH = panelH,
            parentW = hostW,
            parentH = hostH,
            edgeSnapThresholdPx = 0f,
            mode = FloatingCollapseAnchorMode.TOP_CENTER,
            out = out,
        )
        assertEquals(hostW - panelW, out.x)
        assertEquals(hostH - panelH, out.y)
    }
}
