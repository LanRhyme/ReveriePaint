/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 智能色板提取器：中位切分法 (Median Cut) 与感知去重色彩聚类算法
 */
object ColorQuantizer {

    private data class VBox(
        var rMin: Int, var rMax: Int,
        var gMin: Int, var gMax: Int,
        var bMin: Int, var bMax: Int,
        val pixels: MutableList<Int>,
    ) {
        val volume: Int get() = (rMax - rMin + 1) * (gMax - gMin + 1) * (bMax - bMin + 1)
        val count: Int get() = pixels.size

        fun updateBounds() {
            if (pixels.isEmpty()) return
            rMin = 255; rMax = 0
            gMin = 255; gMax = 0
            bMin = 255; bMax = 0
            for (p in pixels) {
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                rMin = minOf(rMin, r); rMax = maxOf(rMax, r)
                gMin = minOf(gMin, g); gMax = maxOf(gMax, g)
                bMin = minOf(bMin, b); bMax = maxOf(bMax, b)
            }
        }

        fun averageColor(): Int {
            if (pixels.isEmpty()) return 0
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            for (p in pixels) {
                sumR += (p shr 16) and 0xFF
                sumG += (p shr 8) and 0xFF
                sumB += p and 0xFF
            }
            val n = pixels.size
            return ((sumR / n).toInt() shl 16) or ((sumG / n).toInt() shl 8) or (sumB / n).toInt()
        }
    }

    /**
     * 从像素数组提取 30 个具有高感知表现力的主题色
     */
    fun extractPalette(pixels: IntArray, targetCount: Int = 30): List<String> {
        val validPixels = ArrayList<Int>(minOf(pixels.size, 10000))
        val step = maxOf(1, pixels.size / 10000)
        for (i in pixels.indices step step) {
            val p = pixels[i]
            val a = (p shr 24) and 0xFF
            if (a >= 64) {
                validPixels.add(p and 0xFFFFFF)
            }
        }
        if (validPixels.isEmpty()) return emptyList()

        val initialBox = VBox(0, 255, 0, 255, 0, 255, validPixels).apply { updateBounds() }
        val boxes = java.util.PriorityQueue<VBox>(targetCount) { a, b ->
            b.count.compareTo(a.count)
        }
        boxes.add(initialBox)

        while (boxes.size < targetCount) {
            val box = boxes.poll() ?: break
            if (box.count <= 1 || box.volume <= 1) {
                boxes.add(box)
                break
            }

            val rRange = box.rMax - box.rMin
            val gRange = box.gMax - box.gMin
            val bRange = box.bMax - box.bMin
            val maxRange = maxOf(rRange, gRange, bRange)

            // 按最长轴排序并从中位处分割
            when (maxRange) {
                rRange -> box.pixels.sortBy { (it shr 16) and 0xFF }
                gRange -> box.pixels.sortBy { (it shr 8) and 0xFF }
                else -> box.pixels.sortBy { it and 0xFF }
            }

            val mid = box.pixels.size / 2
            val p1 = box.pixels.subList(0, mid).toMutableList()
            val p2 = box.pixels.subList(mid, box.pixels.size).toMutableList()

            val box1 = VBox(0, 255, 0, 255, 0, 255, p1).apply { updateBounds() }
            val box2 = VBox(0, 255, 0, 255, 0, 255, p2).apply { updateBounds() }

            boxes.add(box1)
            boxes.add(box2)
        }

        // 聚类均值提炼与色彩去重
        val rawColors = boxes.map { it.averageColor() }
        val distinctColors = mutableListOf<Int>()

        for (c in rawColors) {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            var isDistinct = true
            for (exist in distinctColors) {
                val er = (exist shr 16) and 0xFF
                val eg = (exist shr 8) and 0xFF
                val eb = exist and 0xFF
                // 欧几里得感知色差阈值
                val dist = (r - er) * (r - er) + (g - eg) * (g - eg) + (b - eb) * (b - eb)
                if (dist < 220) { // 过于接近的颜色进行合并过滤
                    isDistinct = false
                    break
                }
            }
            if (isDistinct) {
                distinctColors.add(c)
            }
        }

        // 按色相 (Hue) 与明度 (Luminance) 排序，呈现 Procreate 式渐变美感色板
        return distinctColors.sortedBy { c ->
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val delta = max - min
            var h = 0f
            if (delta > 0.0001f) {
                h = when (max) {
                    r -> ((g - b) / delta) % 6f
                    g -> (b - r) / delta + 2f
                    else -> (r - g) / delta + 4f
                } * 60f
                if (h < 0f) h += 360f
            }
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            h * 10f + luma
        }.map { String.format("#%06X", it and 0xFFFFFF) }
    }
}
