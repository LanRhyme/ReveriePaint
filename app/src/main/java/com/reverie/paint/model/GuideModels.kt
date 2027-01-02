/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.*

/**
 * 绘图参考线与辅助模式
 */
enum class GuideMode {
    OFF,
    GRID_2D,
    ISOMETRIC,
    PERSPECTIVE,
    SYMMETRY,
}

/**
 * 对称镜像模式
 */
enum class SymmetryType {
    VERTICAL,
    HORIZONTAL,
    ROTATIONAL,
    KALEIDOSCOPE,
}

/**
 * QuickShape 识别图元类型
 */
enum class QuickShapeType {
    NONE,
    LINE,
    ARC,
    CIRCLE,
    ELLIPSE,
    RECTANGLE,
    TRIANGLE,
    CONTOUR,
    QUADRILATERAL,
    CURVE,
}

/**
 * 纯 Kotlin 2D 坐标点，隔离 Android 框架依赖以支持单元测试
 */
data class Point2D(val x: Float, val y: Float) {
    fun distanceTo(other: Point2D): Float = hypot(x - other.x, y - other.y)
    operator fun plus(other: Point2D): Point2D = Point2D(x + other.x, y + other.y)
    operator fun minus(other: Point2D): Point2D = Point2D(x - other.x, y - other.y)
    operator fun times(scalar: Float): Point2D = Point2D(x * scalar, y * scalar)
    operator fun div(scalar: Float): Point2D = Point2D(x / scalar, y / scalar)
}

/**
 * 对称绘制镜像笔画采样点
 */
data class SymStrokeSample(val x: Float, val y: Float, val pressure: Double = 1.0)

/**
 * 一个镜像分支的采样点 + 镜像后的笔尖姿态 (倾角与笔杆自转)
 */
data class SymmetricSample(
    val point: Point2D,
    val tiltX: Float,
    val tiltY: Float,
    val rotation: Float,
)

/**
 * QuickShape 几何拟合结果
 */
data class QuickShapeResult(
    val type: QuickShapeType,
    val points: List<Point2D>,
    val center: Point2D = Point2D(0f, 0f),
    val radiusX: Float = 0f,
    val radiusY: Float = 0f,
    val rotationRad: Float = 0f,
    val arcSweepRad: Float = 0f,
    val contourCurved: Boolean = false,
)

const val PERSPECTIVE_RAY_COUNT_MIN = 6
const val PERSPECTIVE_RAY_COUNT_MAX = 36

const val SYMMETRY_RAY_COUNT_MIN = 2
const val SYMMETRY_RAY_COUNT_MAX = 36
const val SYMMETRY_RAY_COUNT_DEFAULT = 8

const val FISHEYE_SNAP_CURVES = 1
const val FISHEYE_SNAP_CENTER_RAY = 3

/**
 * 绘图参考线配置
 */
data class DrawingGuideConfig(
    val mode: GuideMode = GuideMode.OFF,
    val assistedDrawing: Boolean = false,
    val gridSize: Float = 48f,
    val gridOffsetX: Float = 0.5f, // 归一化网格参考原点 X (0..1)
    val gridOffsetY: Float = 0.5f, // 归一化网格参考原点 Y (0..1)
    val gridRotationDeg: Float = 0f, // 网格参考线旋转角度 (0°..180°)
    val opacity: Float = 0.5f,
    val colorHex: String = "#88A0B0",
    val symmetryType: SymmetryType = SymmetryType.VERTICAL,
    val symmetryCenterX: Float = 0.5f, // 归一化画布相对坐标
    val symmetryCenterY: Float = 0.5f,
    val symmetryRotationDeg: Float = 0f, // 对称轴旋转角度 (度数)
    val symmetryRayCount: Int = SYMMETRY_RAY_COUNT_DEFAULT, // 径向分度数 / 轴数 (2..36, 默认 8)
    val symmetryRotational: Boolean = true, // 径向模式下: true = 旋转对称 (纯旋转, 陀螺/风扇刚需), false = 万花筒镜像 (轴反射)
    val perspectiveVanishingPoints: List<Point2D> = emptyList(), // 1~3 点透视点 (画布物理坐标)
    val perspectiveRayCount: Int = 16, // 透视灭点放射线密度 (PERSPECTIVE_RAY_COUNT_MIN ~ PERSPECTIVE_RAY_COUNT_MAX, 支持自由定义)
    val perspective3d: Boolean = false, // 启用 3D 空间透视网格模式 (自由旋转视角)
    val perspectiveYawDeg: Float = 45f, // 3D 偏航角 (-180°..180°)
    val perspectivePitchDeg: Float = -20f, // 3D 俯仰角 (-85°..85°, 0° 为两点透视平视)
    val perspectiveRollDeg: Float = 0f, // 3D 相机倾斜角 (-90°..90°, 仅滑块调节)
    val perspectiveFovDeg: Float = 60f, // 3D 透视焦距 FOV (20°..110°)
    val perspectiveShowGround: Boolean = true, // 是否显示地面网格 (XZ 面)
    val perspectiveShowCube: Boolean = true, // 是否显示原点参考立方体 (提供 Z/Y 轴立体深度)
    val perspectiveGridDensity: Int = 12, // 地面网格分度 (4..24)
    val perspectiveFisheye: Boolean = false, // 五点鱼眼透视网格
    val fisheyeCenterX: Float = 0.5f, // 球心归一化坐标
    val fisheyeCenterY: Float = 0.5f,
    val fisheyeRadius: Float = 0.42f, // 半径占画布短边的比例
    val fisheyeHorizontalCount: Int = 11, // 横向曲线数, 包含中间直径, 不含边界圆
    val fisheyeVerticalCount: Int = 11, // 纵向曲线数, 包含中间直径, 不含边界圆
    val fisheyeRayCount: Int = 24, // 中心放射线数量 (始终显示)
    val fisheyeSnapTarget: Int = FISHEYE_SNAP_CURVES, // 吸附: 连续鱼眼弧线 / 中心射线
) {
    internal val canAssistDrawing: Boolean
        get() = mode != GuideMode.OFF && !(mode == GuideMode.PERSPECTIVE && perspective3d)

    internal fun toggleAssistance(): DrawingGuideConfig =
        if (canAssistDrawing) copy(assistedDrawing = !assistedDrawing) else this

    /**
     * 计算输入点对应的对称镜像分支点列表 (支持对称轴任意角度旋转)
     */
    fun computeSymmetricPoints(docPt: Point2D, docWidth: Int, docHeight: Int): List<Point2D> {
        if (mode != GuideMode.SYMMETRY) return emptyList()
        if (!docPt.x.isFinite() || !docPt.y.isFinite()) return emptyList()
        val scX = symmetryCenterX.takeIf { it.isFinite() }?.coerceIn(0.01f, 0.99f) ?: 0.5f
        val scY = symmetryCenterY.takeIf { it.isFinite() }?.coerceIn(0.01f, 0.99f) ?: 0.5f
        val cx = docWidth * scX
        val cy = docHeight * scY

        val rotRad = (symmetryRotationDeg % 360f) * (PI.toFloat() / 180f)
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        // 旋转至对称轴局部对齐坐标系 (绕中心点逆时针旋转 -rotRad)
        val dx = docPt.x - cx
        val dy = docPt.y - cy
        val lx = dx * cosR + dy * sinR
        val ly = -dx * sinR + dy * cosR

        val localBranches = symmetryBranchOffsets(lx, ly)

        // 旋转回文档坐标系 (绕中心点顺时针旋转 +rotRad)
        return localBranches.map { lp ->
            val wx = cx + (lp.x * cosR - lp.y * sinR)
            val wy = cy + (lp.x * sinR + lp.y * cosR)
            Point2D(wx, wy)
        }.filter { it.x.isFinite() && it.y.isFinite() }
    }

    /**
     * 写入式计算输入点对应的对称镜像分支点 (零分配)
     * 返回写入个数，不超过 min(outX.size, outY.size)。
     */
    fun writeSymmetricPoints(
        docX: Float,
        docY: Float,
        docWidth: Int,
        docHeight: Int,
        outX: FloatArray,
        outY: FloatArray,
    ): Int {
        if (mode != GuideMode.SYMMETRY) return 0
        if (!docX.isFinite() || !docY.isFinite()) return 0
        val cap = minOf(outX.size, outY.size)
        if (cap <= 0) return 0

        val scX = symmetryCenterX.takeIf { it.isFinite() }?.coerceIn(0.01f, 0.99f) ?: 0.5f
        val scY = symmetryCenterY.takeIf { it.isFinite() }?.coerceIn(0.01f, 0.99f) ?: 0.5f
        val cx = docWidth * scX
        val cy = docHeight * scY

        val rotRad = (symmetryRotationDeg % 360f) * (PI.toFloat() / 180f)
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        // 旋转至对称轴局部对齐坐标系 (绕中心点逆时针旋转 -rotRad)
        val dx = docX - cx
        val dy = docY - cy
        val lx = dx * cosR + dy * sinR
        val ly = -dx * sinR + dy * cosR

        return when (symmetryType) {
            SymmetryType.VERTICAL -> {
                val wx = cx + (-lx * cosR - ly * sinR)
                val wy = cy + (-lx * sinR + ly * cosR)
                if (wx.isFinite() && wy.isFinite()) {
                    outX[0] = wx
                    outY[0] = wy
                    1
                } else 0
            }
            SymmetryType.HORIZONTAL -> {
                val wx = cx + (lx * cosR - (-ly) * sinR)
                val wy = cy + (lx * sinR + (-ly) * cosR)
                if (wx.isFinite() && wy.isFinite()) {
                    outX[0] = wx
                    outY[0] = wy
                    1
                } else 0
            }
            SymmetryType.ROTATIONAL -> {
                val rays = symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
                val step = 2f * PI.toFloat() / rays.toFloat()
                var count = 0
                for (k in 1 until rays) {
                    if (count >= cap) break
                    val cosA = cos(k * step)
                    val sinA = sin(k * step)
                    val bx = lx * cosA - ly * sinA
                    val by = lx * sinA + ly * cosA
                    val wx = cx + (bx * cosR - by * sinR)
                    val wy = cy + (bx * sinR + by * cosR)
                    if (wx.isFinite() && wy.isFinite()) {
                        outX[count] = wx
                        outY[count] = wy
                        count++
                    }
                }
                count
            }
            SymmetryType.KALEIDOSCOPE -> {
                val rays = symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
                val step = 2f * PI.toFloat() / rays.toFloat()
                var count = 0
                // 1. 纯旋转分支
                for (k in 1 until rays) {
                    if (count >= cap) break
                    val cosA = cos(k * step)
                    val sinA = sin(k * step)
                    val bx = lx * cosA - ly * sinA
                    val by = lx * sinA + ly * cosA
                    val wx = cx + (bx * cosR - by * sinR)
                    val wy = cy + (bx * sinR + by * cosR)
                    if (wx.isFinite() && wy.isFinite()) {
                        outX[count] = wx
                        outY[count] = wy
                        count++
                    }
                }
                // 2. 镜像反射分支: 沿对称主轴反射后旋转 k * step
                val mlx = -lx
                val mly = ly
                for (k in 0 until rays) {
                    if (count >= cap) break
                    val cosA = cos(k * step)
                    val sinA = sin(k * step)
                    val bx = mlx * cosA - mly * sinA
                    val by = mlx * sinA + mly * cosA
                    val wx = cx + (bx * cosR - by * sinR)
                    val wy = cy + (bx * sinR + by * cosR)
                    if (wx.isFinite() && wy.isFinite()) {
                        outX[count] = wx
                        outY[count] = wy
                        count++
                    }
                }
                count
            }
        }
    }

    /**
     * 当前对称设置产生的镜像分支数量 (不含主落笔点本身), 与 [writeSymmetricPoints] 写入数一致。
     */
    fun symmetryBranchCount(): Int {
        if (mode != GuideMode.SYMMETRY) return 0
        return when (symmetryType) {
            SymmetryType.VERTICAL, SymmetryType.HORIZONTAL -> 1
            SymmetryType.ROTATIONAL ->
                symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX) - 1
            SymmetryType.KALEIDOSCOPE ->
                2 * symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX) - 1
        }
    }

    /**
     * 第 [branchIndex] 个对称分支是否包含镜像反射 (行列式 -1, 会翻转手性), 顺序与
     * [writeSymmetricPoints] 严格对齐。
     */
    fun isSymmetricBranchReflected(branchIndex: Int): Boolean {
        if (mode != GuideMode.SYMMETRY || branchIndex < 0) return false
        return when (symmetryType) {
            SymmetryType.VERTICAL, SymmetryType.HORIZONTAL -> branchIndex == 0
            SymmetryType.ROTATIONAL -> false
            SymmetryType.KALEIDOSCOPE -> {
                val rays = symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
                branchIndex >= rays - 1
            }
        }
    }

    /**
     * 对称分支在**局部坐标系**里的线性变换: 点与倾角向量共用同一套。
     *
     * 反射分支的线性部分对向量和点完全一致; RADIAL 的旋转与反射同样使用 2D 旋转矩阵。
     * 共用它可保证点与姿态不会各写一份几何而漂移。
     */
    private fun symmetryBranchOffsets(lx: Float, ly: Float): List<Point2D> = when (symmetryType) {
        SymmetryType.VERTICAL -> listOf(Point2D(-lx, ly))
        SymmetryType.HORIZONTAL -> listOf(Point2D(lx, -ly))
        SymmetryType.ROTATIONAL -> {
            val rays = symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
            val step = 2f * PI.toFloat() / rays.toFloat()
            val branches = ArrayList<Point2D>(rays - 1)
            for (k in 1 until rays) {
                val cosA = cos(k * step)
                val sinA = sin(k * step)
                branches.add(Point2D(lx * cosA - ly * sinA, lx * sinA + ly * cosA))
            }
            branches
        }
        SymmetryType.KALEIDOSCOPE -> {
            val rays = symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
            val step = 2f * PI.toFloat() / rays.toFloat()
            val branches = ArrayList<Point2D>(2 * rays - 1)
            // 1. 纯旋转分支
            for (k in 1 until rays) {
                val cosA = cos(k * step)
                val sinA = sin(k * step)
                branches.add(Point2D(lx * cosA - ly * sinA, lx * sinA + ly * cosA))
            }
            // 2. 镜像反射分支: 沿对称主轴反射后旋转 k * step
            val mlx = -lx
            val mly = ly
            for (k in 0 until rays) {
                val cosA = cos(k * step)
                val sinA = sin(k * step)
                branches.add(Point2D(mlx * cosA - mly * sinA, mlx * sinA + mly * cosA))
            }
            branches
        }
    }

    /**
     * 与 [computeSymmetricPoints] 几何完全一致, 但每个分支额外带出镜像后的笔尖姿态。
     *
     * 倾角向量先随点一起做局部旋转 (与点同一套 [cosR]/[sinR]), 在局部坐标里按分支变换,
     * 再转回文档坐标。rotation (笔杆自转, 度) 按分支直接变换: 反射取负, 径向加旋转角。
     */
    fun computeSymmetricSamples(
        docPt: Point2D,
        tiltX: Float,
        tiltY: Float,
        rotation: Float,
        docWidth: Int,
        docHeight: Int,
    ): List<SymmetricSample> {
        if (mode != GuideMode.SYMMETRY) return emptyList()
        if (!docPt.x.isFinite() || !docPt.y.isFinite()) return emptyList()
        // 传感器数值非有限值过滤: 个别硬件驱动偶发返回 NaN, 须在扩散前归零。
        val safeTiltX = tiltX.takeIf { it.isFinite() } ?: 0f
        val safeTiltY = tiltY.takeIf { it.isFinite() } ?: 0f
        val safeRotation = rotation.takeIf { it.isFinite() } ?: 0f
        val scX = symmetryCenterX.takeIf { it.isFinite() }?.coerceIn(0.01f, 0.99f) ?: 0.5f
        val scY = symmetryCenterY.takeIf { it.isFinite() }?.coerceIn(0.01f, 0.99f) ?: 0.5f
        val cx = docWidth * scX
        val cy = docHeight * scY

        val rotRad = (symmetryRotationDeg % 360f) * (PI.toFloat() / 180f)
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        val dx = docPt.x - cx
        val dy = docPt.y - cy
        val lx = dx * cosR + dy * sinR
        val ly = -dx * sinR + dy * cosR
        // 倾角向量: 同一套局部旋转 (与上面的点变换逐字一致)
        val ltx = safeTiltX * cosR + safeTiltY * sinR
        val lty = -safeTiltX * sinR + safeTiltY * cosR

        val offsets = symmetryBranchOffsets(lx, ly)
        val tiltOffsets = symmetryBranchOffsets(ltx, lty)

        val out = ArrayList<SymmetricSample>(offsets.size)
        for (i in offsets.indices) {
            val lp = offsets[i]
            val wx = cx + (lp.x * cosR - lp.y * sinR)
            val wy = cy + (lp.x * sinR + lp.y * cosR)
            if (!wx.isFinite() || !wy.isFinite()) continue
            val lt = tiltOffsets[i]
            val wtx = lt.x * cosR - lt.y * sinR
            val wty = lt.x * sinR + lt.y * cosR
            val branchRotation = when (symmetryType) {
                SymmetryType.VERTICAL, SymmetryType.HORIZONTAL -> -safeRotation
                SymmetryType.ROTATIONAL -> {
                    val rays = symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
                    safeRotation + (i + 1) * (360f / rays)
                }
                SymmetryType.KALEIDOSCOPE -> {
                    val rays = symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
                    if (i < rays - 1) {
                        safeRotation + (i + 1) * (360f / rays)
                    } else {
                        val k = i - (rays - 1)
                        -safeRotation - k * (360f / rays)
                    }
                }
            }
            out.add(SymmetricSample(Point2D(wx, wy), wtx, wty, branchRotation))
        }
        return out
    }
}

/**
 * 画布内富文本排版配置
 */
data class TypographyConfig(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String = "",
    val fontFamilyName: String = "bundled:lxgw_wenkai",
    val fontPath: String? = null,
    val fontSize: Float = 48f,
    val letterSpacingSp: Float = 0f, // Kerning / 字间距
    val lineHeightMultiplier: Float = 1.2f, // Leading / 行间距倍数
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val isUnderline: Boolean = false,
    val isAllCaps: Boolean = false,
    val alignment: Int = 0, // 0: 左对齐, 1: 居中, 2: 右对齐
    val textColor: String = "#FFFFFF",
    val posX: Float = 100f,
    val posY: Float = 100f,
    val boxWidth: Float = 400f,
    val boxHeight: Float = 0f,
    val rotationDeg: Float = 0f,
    val snapEnabled: Boolean = true,
    val isVertical: Boolean = false,
    val verticalRtl: Boolean = true, // 竖排换列方向: true 为从右向左 (传统中文), false 为从左向右
)

/**
 * QuickShape 算法引擎：基于离散采样点的高精度几何图元拟合
 */
object QuickShapeFitter {
    fun fit(rawPoints: List<Point2D>, recognizeArcs: Boolean = false, relaxed: Boolean = false,
            recognizeQuadrilaterals: Boolean = false, recognizeCurves: Boolean = false): QuickShapeResult? =
        QuickShapeRecognition.fit(rawPoints, recognizeArcs, relaxed, recognizeQuadrilaterals, recognizeCurves)
}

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
