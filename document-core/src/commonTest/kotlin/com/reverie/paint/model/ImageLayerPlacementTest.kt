// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ImageLayerPlacementTest {
    @Test
    fun `placement keeps original size and centers if within maxRatio`() {
        val docW = 1000
        val docH = 1000
        // 80% boundary is 800 x 800
        val imgW = 600
        val imgH = 400

        val placement = imageLayerPlacement(docW, docH, imgW, imgH, maxRatio = 0.8f)
        assertEquals(600, placement.targetW)
        assertEquals(400, placement.targetH)
        assertEquals(200, placement.x) // (1000 - 600) / 2
        assertEquals(300, placement.y) // (1000 - 400) / 2
    }

    @Test
    fun `placement scales down proportionally and centers if oversized`() {
        val docW = 1000
        val docH = 1000
        // 80% boundary is 800 x 800
        val imgW = 1600
        val imgH = 800

        val placement = imageLayerPlacement(docW, docH, imgW, imgH, maxRatio = 0.8f)
        // Scaled by 800 / 1600 = 0.5
        assertEquals(800, placement.targetW)
        assertEquals(400, placement.targetH)
        assertEquals(100, placement.x) // (1000 - 800) / 2
        assertEquals(300, placement.y) // (1000 - 400) / 2
    }

    @Test
    fun `placement handles tall vertical image`() {
        val docW = 1000
        val docH = 1000
        // 80% boundary is 800 x 800
        val imgW = 500
        val imgH = 2000

        val placement = imageLayerPlacement(docW, docH, imgW, imgH, maxRatio = 0.8f)
        // Scaled by 800 / 2000 = 0.4
        assertEquals(200, placement.targetW)
        assertEquals(800, placement.targetH)
        assertEquals(400, placement.x) // (1000 - 200) / 2
        assertEquals(100, placement.y) // (1000 - 800) / 2
    }

    @Test
    fun `canvas-sized images preserve pixels and align to origin`() {
        for ((w, h) in listOf(1000 to 1000, 1920 to 1080, 1080 to 1920, 1001 to 777)) {
            val placement = imageLayerPlacement(w, h, w, h, maxRatio = 0.8f)
            assertEquals(ImageLayerPlacement(0, 0, w, h), placement)
        }
    }

    @Test
    fun `canvas-sized image bypasses default margin`() {
        assertEquals(
            ImageLayerPlacement(0, 0, 2048, 1024),
            imageLayerPlacement(2048, 1024, 2048, 1024, maxRatio = 0.8f),
        )
    }

    @Test
    fun `matching only one dimension still uses existing fit rule`() {
        assertEquals(
            ImageLayerPlacement(100, 300, 800, 400),
            imageLayerPlacement(1000, 1000, 1000, 500, maxRatio = 0.8f),
        )
        assertEquals(
            ImageLayerPlacement(300, 100, 400, 800),
            imageLayerPlacement(1000, 1000, 500, 1000, maxRatio = 0.8f),
        )
    }

    @Test
    fun `matching aspect ratio alone does not bypass scaling`() {
        assertEquals(
            ImageLayerPlacement(100, 50, 800, 400),
            imageLayerPlacement(1000, 500, 2000, 1000, maxRatio = 0.8f),
        )
    }

    @Test
    fun `invalid matching dimensions do not bypass input guard`() {
        assertEquals(
            ImageLayerPlacement(0, 0, 1, 1),
            imageLayerPlacement(0, 0, 0, 0, maxRatio = 0.8f),
        )
    }

    @Test
    fun fitUsesTheWholeCanvasAndCropKeepsOddOffsetsTowardZero() {
        assertEquals(ImageLayerPlacement(0, 99, 720, 281), imageLayerPlacement(720, 480, 1025, 400))
        assertEquals(ImageLayerPlacement(-152, 40, 1025, 400), imageLayerPlacement(720, 480, 1025, 400, fit = false))
        assertEquals(ImageLayerPlacement(-1, -2, 723, 485), imageLayerPlacement(720, 480, 723, 485, fit = false))
    }

    @Test
    fun thinImagesRemainVisibleAndSmallImagesAreNeverEnlarged() {
        assertEquals(ImageLayerPlacement(3, 0, 1, 8), imageLayerPlacement(8, 8, 1, 8192))
        assertEquals(ImageLayerPlacement(249, 164, 221, 151), imageLayerPlacement(720, 480, 221, 151))
    }
}
