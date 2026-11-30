/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import com.reverie.paint.ui.painting.brush.BRUSH_BLEND_ALL
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * issue #260: 画笔层不能直接使用 Porter-Duff 类混合模式。
 *
 * Krita 的画笔合成以 dab 矩形为作用域, copy / destination-in / destination-atop 会把矩形内
 * 笔尖以外的像素一起改写 (方形清空)。目录仍镜像 Krita 全量 op 以便显示旧预设, 但下发引擎前
 * 必须经 [BrushCompositeIds.forStroke] 降级为等价安全模式。
 */
class BrushStrokeCompositeSafetyTest {

    @Test
    fun `unsafe porter-duff ids are downgraded to equivalent safe modes`() {
        assertEquals("normal", BrushCompositeIds.forStroke("copy"))
        assertEquals("behind", BrushCompositeIds.forStroke("destination-atop"))
        assertEquals("normal", BrushCompositeIds.forStroke("destination-in"))
    }

    @Test
    fun `no unsafe id can reach the engine after canonicalisation plus downgrade`() {
        val unsafe = BrushCompositeIds.STROKE_UNSUPPORTED
        assertTrue("应覆盖三种 Porter-Duff 模式", unsafe.containsAll(setOf("copy", "destination-in", "destination-atop")))
        for (id in unsafe) {
            val sent = BrushCompositeIds.forStroke(BrushCompositeIds.canonical(id))
            assertFalse("unsafe id leaked to engine: $id", sent in unsafe)
        }
    }

    @Test
    fun `regular modes pass through untouched`() {
        for (id in listOf("normal", "multiply", "behind", "alphadarken", "diff", "luminize", "erase")) {
            assertEquals(id, BrushCompositeIds.forStroke(id))
        }
    }

    @Test
    fun `unsafe porter-duff ids carry the not-for-brush badge, genuine ones keep the brush badge`() {
        val unsafe = BRUSH_BLEND_ALL.filter { it.id in BrushCompositeIds.STROKE_UNSUPPORTED }
        assertTrue("应覆盖三种 Porter-Duff 模式", unsafe.map { it.id }.toSet() ==
            setOf("copy", "destination-in", "destination-atop"))
        assertTrue(
            "画笔层不可用的模式必须标「画笔不适用」: ${unsafe.filterNot { it.isBrushUnsupported }.map { it.id }}",
            unsafe.all { it.isBrushUnsupported },
        )
        assertTrue(
            "画笔层不可用的模式不得标「笔刷专用」: ${unsafe.filter { it.isBrushSpecial }.map { it.id }}",
            unsafe.none { it.isBrushSpecial },
        )

        // 真正只对画笔有意义的模式仍保留「笔刷专用」徽标 (Krita 文档明确说明的四种)
        val genuine = BRUSH_BLEND_ALL.filter { it.isBrushSpecial }.map { it.id }.toSet()
        assertEquals(setOf("behind", "greater", "alphadarken", "marker"), genuine)
    }

    @Test
    fun `engine boundary actually applies the downgrade`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val apply = File(root, "com/reverie/paint/core/brushstore/BrushApply.kt").readText()
        assertTrue(
            "BrushApply 下发引擎前必须经过 forStroke 降级",
            apply.contains("BrushCompositeIds.forStroke(BrushCompositeIds.canonical(op))"),
        )
    }
}
