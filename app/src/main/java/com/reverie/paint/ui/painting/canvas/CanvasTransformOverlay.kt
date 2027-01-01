/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.TransformMode
import com.reverie.paint.core.TransformState
import com.reverie.paint.core.TransformHandle
import com.reverie.paint.core.MlsWarp
import com.reverie.paint.core.tfHandles
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.model.Tool
import com.reverie.paint.model.TransformPreviewGeometry
import com.reverie.paint.ui.theme.Morandi

private const val DISTORT_MESH_SUBDIV = 21
private val distortMeshVerts = FloatArray((DISTORT_MESH_SUBDIV + 1) * (DISTORT_MESH_SUBDIV + 1) * 2)
private val distortMlsWeights = DoubleArray(16)
private var cachedDistortSrcBmp: android.graphics.Bitmap? = null
private var cachedDistortBounds: androidx.compose.ui.geometry.Rect = androidx.compose.ui.geometry.Rect.Zero
private var cachedDistortCropBmp: android.graphics.Bitmap? = null

private var cachedPuppetSrcBmp: android.graphics.Bitmap? = null
private var cachedPuppetPaint: Paint? = null
private var puppetVertsBuf = FloatArray(0)
private var puppetTexsBuf = FloatArray(0)
private val puppetWirePath = Path()

private const val DISTORT_LINE_SAMPLES = 21
private val distortGridBorderPath = Path()
private val distortGridInnerPath = Path()
private var cachedSnapDashScale = -1f
private var cachedSnapDashEffect: androidx.compose.ui.graphics.PathEffect? = null

private fun snapGuideDashEffect(dashStepBmp: Float): androidx.compose.ui.graphics.PathEffect {
    val cached = cachedSnapDashEffect
    if (cached != null && kotlin.math.abs(dashStepBmp - cachedSnapDashScale) < 0.05f) {
        return cached
    }
    val step = dashStepBmp.coerceAtLeast(1f)
    return androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(step, step), 0f).also {
        cachedSnapDashScale = dashStepBmp
        cachedSnapDashEffect = it
    }
}

internal fun DrawScope.drawTransformPreview(
    vm: PaintViewModel,
    tool: Tool,
    tfState: TransformState,
    bmpWidth: Float,
    bmpHeight: Float,
    previewSrcQuad: FloatArray,
    previewDstQuad: FloatArray,
    previewMatrix: Matrix,
    previewClipPath: AndroidPath,
    previewSrcRect: Rect,
    previewDstRectF: RectF,
    previewBitmapPaint: Paint,
) {
    val bmp = object {
        val width = bmpWidth.toInt()
        val height = bmpHeight.toInt()
    }
                // Draw transform preview
                val previewBmp = vm.transformSession.previewBitmap
                @Suppress("UNUSED_VARIABLE")
                val puppetVer = tfState.puppetMeshVersion
                if (tool != Tool.TRANSFORM || !tfState.active || tfState.mode != TransformMode.DISTORT || previewBmp == null) {
                    cachedDistortCropBmp = null
                    cachedDistortSrcBmp = null
                    cachedDistortBounds = androidx.compose.ui.geometry.Rect.Zero
                }
                if (tool != Tool.TRANSFORM || !tfState.active || tfState.mode != TransformMode.PUPPET || previewBmp == null) {
                    cachedPuppetSrcBmp = null
                    cachedPuppetPaint = null
                }
                if (tool == Tool.TRANSFORM && tfState.active && previewBmp != null) {
                    val scX = if (vm.docWidth > 0) bmp.width.toFloat() / vm.docWidth else 1f
                    val scY = if (vm.docHeight > 0) bmp.height.toFloat() / vm.docHeight else 1f
                    val area = vm.transformSession.previewArea
                    val originX = area?.get(0)?.toFloat() ?: 0f
                    val originY = area?.get(1)?.toFloat() ?: 0f
                    val sourceW = area?.get(2) ?: vm.docWidth
                    val sourceH = area?.get(3) ?: vm.docHeight
                    val puppetMesh = if (tfState.mode == TransformMode.PUPPET) tfState.puppetMesh else null
                    val puppetDeformed = tfState.puppetDeformedVerts
                    if (puppetMesh != null && puppetDeformed.size >= puppetMesh.numVerts * 2 && puppetMesh.numTris > 0) {
                        val nativeCanvas = drawContext.canvas.nativeCanvas
                        val aBmp = previewBmp.asAndroidBitmap()
                        if (aBmp.width > 0 && aBmp.height > 0 && !aBmp.isRecycled) {
                            if (cachedPuppetSrcBmp !== aBmp || cachedPuppetPaint == null) {
                                cachedPuppetPaint = Paint().apply {
                                    isFilterBitmap = true
                                    isAntiAlias = true
                                    shader = BitmapShader(aBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                                }
                                cachedPuppetSrcBmp = aBmp
                            }
                            val paint = cachedPuppetPaint
                            if (paint != null) {
                                val nt = puppetMesh.numTris
                                val needed = nt * 6
                                if (puppetVertsBuf.size < needed) {
                                    puppetVertsBuf = FloatArray(needed)
                                    puppetTexsBuf = FloatArray(needed)
                                }
                                val halfBmpW = bmp.width / 2f
                                val halfBmpH = bmp.height / 2f
                                val texScaleX = aBmp.width.toFloat() / sourceW.coerceAtLeast(1)
                                val texScaleY = aBmp.height.toFloat() / sourceH.coerceAtLeast(1)
                                val restVerts = puppetMesh.restVerts
                                val tris = puppetMesh.triIndices
                                val order = tfState.puppetTriOrder
                                val hasOrder = order.size >= nt

                                var outIdx = 0
                                for (oi in 0 until nt) {
                                    val ti = if (hasOrder) order[oi] else oi
                                    val tBase = ti * 3
                                    for (k in 0 until 3) {
                                        val v = tris[tBase + k] * 2
                                        puppetVertsBuf[outIdx] = puppetDeformed[v] * scX - halfBmpW
                                        puppetVertsBuf[outIdx + 1] = puppetDeformed[v + 1] * scY - halfBmpH
                                        puppetTexsBuf[outIdx] = (restVerts[v] - originX) * texScaleX
                                        puppetTexsBuf[outIdx + 1] = (restVerts[v + 1] - originY) * texScaleY
                                        outIdx += 2
                                    }
                                }
                                nativeCanvas.drawVertices(
                                    android.graphics.Canvas.VertexMode.TRIANGLES,
                                    needed,
                                    puppetVertsBuf,
                                    0,
                                    puppetTexsBuf,
                                    0,
                                    null,
                                    0,
                                    null,
                                    0,
                                    0,
                                    paint,
                                )
                            }
                        }
                    } else if (tool == Tool.TRANSFORM && tfState.mode == TransformMode.DISTORT) {
                        // Moving Least Squares (MLS) 2D Rigid Warp continuous GPU mesh
                        val nativeCanvas = drawContext.canvas.nativeCanvas
                        val aBmp = previewBmp.asAndroidBitmap()
                        val b = tfState.bounds
                        val p = previewBitmapPaint

                        if (b.width > 0f && b.height > 0f && aBmp.width > 0 && aBmp.height > 0) {
                            if (cachedDistortSrcBmp !== aBmp || cachedDistortBounds != b || cachedDistortCropBmp == null || cachedDistortCropBmp?.isRecycled == true) {
                                // 裁剪框在文档空间, 直接按文档→预览位图比例换算, 不受显示缓冲降采样影响
                                val crop = TransformPreviewGeometry.docBoundsToPreviewCrop(
                                    left = b.left - originX,
                                    top = b.top - originY,
                                    right = b.right - originX,
                                    bottom = b.bottom - originY,
                                    docWidth = sourceW,
                                    docHeight = sourceH,
                                    previewWidth = aBmp.width,
                                    previewHeight = aBmp.height,
                                )
                                cachedDistortCropBmp = android.graphics.Bitmap.createBitmap(
                                    aBmp,
                                    crop.left,
                                    crop.top,
                                    crop.width,
                                    crop.height,
                                )
                                cachedDistortSrcBmp = aBmp
                                cachedDistortBounds = b
                            }
                            val cropBmp = cachedDistortCropBmp
                            if (cropBmp != null && !cropBmp.isRecycled) {
                                val halfBmpW = bmp.width / 2f
                                val halfBmpH = bmp.height / 2f
                                val origPts = tfState.origMeshPoints
                                val transfPts = tfState.meshPoints
                                val cropLeft = cachedDistortBounds.left
                                val cropTop = cachedDistortBounds.top
                                val cropW = cachedDistortBounds.width
                                val cropH = cachedDistortBounds.height

                                var vertIdx = 0
                                for (v in 0..DISTORT_MESH_SUBDIV) {
                                    val vFrac = v.toFloat() / DISTORT_MESH_SUBDIV
                                    val srcY = cropTop + vFrac * cropH
                                    for (u in 0..DISTORT_MESH_SUBDIV) {
                                        val uFrac = u.toFloat() / DISTORT_MESH_SUBDIV
                                        val srcX = cropLeft + uFrac * cropW
                                        val pt = MlsWarp.evaluate(srcX, srcY, origPts, transfPts, alpha = 1.0f, weights = distortMlsWeights)
                                        distortMeshVerts[vertIdx++] = pt.x * scX - halfBmpW
                                        distortMeshVerts[vertIdx++] = pt.y * scY - halfBmpH
                                    }
                                }
                                nativeCanvas.drawBitmapMesh(
                                    cropBmp,
                                    DISTORT_MESH_SUBDIV,
                                    DISTORT_MESH_SUBDIV,
                                    distortMeshVerts,
                                    0,
                                    null,
                                    0,
                                    p,
                                )
                            }
                        }
                    } else if (tfState.usesQuad ||
                        (tfState.hasFrame && (tfState.shape.shearX != 0f || tfState.shape.shearY != 0f))
                    ) {
                        // Projective / Perspective Matrix Mapping using Android nativeCanvas
                        val nativeCanvas = drawContext.canvas.nativeCanvas
                        val aBmp = previewBmp.asAndroidBitmap()
                        val b = tfState.bounds
                        val src = previewSrcQuad
                        src[0] = b.left * scX - bmp.width / 2f
                        src[1] = b.top * scY - bmp.height / 2f
                        src[2] = b.right * scX - bmp.width / 2f
                        src[3] = b.top * scY - bmp.height / 2f
                        src[4] = b.right * scX - bmp.width / 2f
                        src[5] = b.bottom * scY - bmp.height / 2f
                        src[6] = b.left * scX - bmp.width / 2f
                        src[7] = b.bottom * scY - bmp.height / 2f
                        val (c0, c1, c2, c3) = tfHandles(tfState)
                        val dst = previewDstQuad
                        dst[0] = c0.x * scX - bmp.width / 2f
                        dst[1] = c0.y * scY - bmp.height / 2f
                        dst[2] = c1.x * scX - bmp.width / 2f
                        dst[3] = c1.y * scY - bmp.height / 2f
                        dst[4] = c2.x * scX - bmp.width / 2f
                        dst[5] = c2.y * scY - bmp.height / 2f
                        dst[6] = c3.x * scX - bmp.width / 2f
                        dst[7] = c3.y * scY - bmp.height / 2f
                        val m = previewMatrix
                        if (m.setPolyToPoly(src, 0, dst, 0, 4)) {
                            nativeCanvas.save()
                            nativeCanvas.concat(m)
                            val p = previewBitmapPaint
                            if (!tfState.usesQuad) {
                                // Affine shears must include any selected pixels outside the content bounds.
                                previewDstRectF.set(
                                    originX * scX - bmp.width / 2f, originY * scY - bmp.height / 2f,
                                    (originX + sourceW) * scX - bmp.width / 2f,
                                    (originY + sourceH) * scY - bmp.height / 2f,
                                )
                                nativeCanvas.drawBitmap(aBmp, null, previewDstRectF, p)
                                nativeCanvas.restore()
                                return
                            }
                            val srcRect = previewSrcRect
                            // srcRect 是"从预览位图里取哪块" ⇒ 文档→预览位图比例换算;
                            // 下面的 dstRect / 四边形顶点都是画布空间, 不乘。
                            val crop = TransformPreviewGeometry.docBoundsToPreviewCrop(
                                left = b.left - originX,
                                top = b.top - originY,
                                right = b.right - originX,
                                bottom = b.bottom - originY,
                                docWidth = sourceW,
                                docHeight = sourceH,
                                previewWidth = aBmp.width,
                                previewHeight = aBmp.height,
                            )
                            srcRect.set(crop.left, crop.top, crop.right, crop.bottom)
                            val dstRect = previewDstRectF
                            dstRect.set(
                                b.left * scX - bmp.width / 2f,
                                b.top * scY - bmp.height / 2f,
                                b.right * scX - bmp.width / 2f,
                                b.bottom * scY - bmp.height / 2f
                            )
                            nativeCanvas.drawBitmap(aBmp, srcRect, dstRect, p)
                            nativeCanvas.restore()
                        }
                    } else {
                        // Standard / Free / Move Affine Transform
                        val c = tfState.bounds.center
                        withTransform({
                            translate((c.x + tfState.tx) * scX - bmp.width / 2f, (c.y + tfState.ty) * scY - bmp.height / 2f)
                            rotate(tfState.rotation, pivot = Offset.Zero)
                            scale(tfState.scaleX, tfState.scaleY, pivot = Offset.Zero)
                            translate(-c.x * scX, -c.y * scY)
                        }) {
                            if (area != null) {
                                previewDstRectF.set(
                                    originX * scX, originY * scY,
                                    (originX + sourceW) * scX, (originY + sourceH) * scY,
                                )
                                drawContext.canvas.nativeCanvas.drawBitmap(
                                    previewBmp.asAndroidBitmap(), null, previewDstRectF, previewBitmapPaint,
                                )
                                return@withTransform
                            }
                            // 整张预览位图都要画: 预览位图 = 画布尺寸、里面只有"这次要被
                            // 变换的内容"(有选区时引擎只抠了选区内的像素)。以前只画变换框
                            // (tfState.bounds) 那一块, 而框是 contentBounds() = 目标层像素
                            // 包围盒 ∩ 选区 —— 内容没铺满选区时框比内容小, 框外的已抠内容
                            // 在预览里根本不显示, 但要按 Done 后它们会照着变换结果出现:
                            // 用户看到的就是"选区的东西凭空漂移"(翻转时最明显, 因为内容
                            // 会翻到框的另一侧)。整图绘制后预览与引擎提交逐像素一致。
                            val srcOffset = androidx.compose.ui.unit.IntOffset(0, 0)
                            val srcSize = androidx.compose.ui.unit.IntSize(
                                previewBmp.width.coerceAtLeast(1),
                                previewBmp.height.coerceAtLeast(1),
                            )
                            val dstOffset = androidx.compose.ui.unit.IntOffset(0, 0)
                            // 预览位图可能小于画布 (TransformPreviewPolicy) ⇒ 目标尺寸按**显示缓冲空间**
                            val (dstW, dstH) = TransformPreviewGeometry.affineDestinationSize(bmp.width, bmp.height)
                            val dstSize = androidx.compose.ui.unit.IntSize(
                                dstW,
                                dstH,
                            )
                            drawImage(
                                image = previewBmp,
                                srcOffset = srcOffset,
                                srcSize = srcSize,
                                dstOffset = dstOffset,
                                dstSize = dstSize,
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                            )
                        }
                    }
                }
}

internal fun DrawScope.drawTransformHandles(
    frameContrast: TransformFrameContrast?,
    vm: PaintViewModel,
    tool: Tool,
    tfState: TransformState,
    bmpWidth: Float,
    bmpHeight: Float,
    zoom: Float,
    fitScale: Float,
) {
    val bmp = object {
        val width = bmpWidth.toInt()
        val height = bmpHeight.toInt()
    }
                // Transform tool rubber band (bitmap space, origin at the image centre)
                if (tool == Tool.TRANSFORM && tfState.active) {
                    val scX = if (vm.docWidth > 0) bmp.width.toFloat() / vm.docWidth else 1f
                    val scY = if (vm.docHeight > 0) bmp.height.toFloat() / vm.docHeight else 1f
                    val bx = { p: Offset -> Offset(p.x * scX - bmp.width / 2f, p.y * scY - bmp.height / 2f) }
                    val handles = when (tfState.mode) {
                        TransformMode.DISTORT, TransformMode.PERSPECTIVE -> tfHandles(tfState).map { bx(it) }
                        else -> emptyList()
                    }
                    val currentScale = zoom * fitScale

                    if (tfState.handle >= 0) {
                        val docW = vm.docWidth.toFloat().coerceAtLeast(1f)
                        val docH = vm.docHeight.toFloat().coerceAtLeast(1f)
                        val guideColor = Morandi.accent.copy(alpha = 0.85f)
                        val guideStrokeW = 1.dp.toPx() / maxOf(0.01f, currentScale)
                        val guideDash = snapGuideDashEffect(6.dp.toPx() / maxOf(0.01f, currentScale))
                        if (tfState.snapCenterX) {
                            drawLine(
                                color = guideColor,
                                start = bx(Offset(docW / 2f, 0f)),
                                end = bx(Offset(docW / 2f, docH)),
                                strokeWidth = guideStrokeW,
                                pathEffect = guideDash,
                            )
                        }
                        if (tfState.snapCenterY) {
                            drawLine(
                                color = guideColor,
                                start = bx(Offset(0f, docH / 2f)),
                                end = bx(Offset(docW, docH / 2f)),
                                strokeWidth = guideStrokeW,
                                pathEffect = guideDash,
                            )
                        }
                        val guideOrigin = tfState.snapGuideOrigin
                        val guideAxisDeg = tfState.snapGuideAxisDeg
                        if (guideOrigin != null && guideAxisDeg != null) {
                            val rad = Math.toRadians(guideAxisDeg.toDouble())
                            val dir = Offset(kotlin.math.cos(rad).toFloat(), kotlin.math.sin(rad).toFloat())
                            val span = kotlin.math.hypot(docW, docH)
                            drawLine(
                                color = guideColor,
                                start = bx(guideOrigin - dir * span),
                                end = bx(guideOrigin + dir * span),
                                strokeWidth = guideStrokeW,
                                pathEffect = guideDash,
                            )
                        }
                    }

                    if (tfState.mode == TransformMode.PUPPET) {
                        @Suppress("UNUSED_VARIABLE")
                        val puppetVer = tfState.puppetMeshVersion
                        val mesh = tfState.puppetMesh
                        val defVerts = tfState.puppetDeformedVerts
                        if (tfState.puppetShowMesh && mesh != null && defVerts.size >= mesh.numVerts * 2 && mesh.numTris > 0) {
                            puppetWirePath.reset()
                            val halfW = bmp.width / 2f
                            val halfH = bmp.height / 2f
                            val tris = mesh.triIndices
                            for (ti in 0 until mesh.numTris) {
                                val i0 = tris[ti * 3] * 2
                                val i1 = tris[ti * 3 + 1] * 2
                                val i2 = tris[ti * 3 + 2] * 2
                                val x0 = defVerts[i0] * scX - halfW
                                val y0 = defVerts[i0 + 1] * scY - halfH
                                val x1 = defVerts[i1] * scX - halfW
                                val y1 = defVerts[i1 + 1] * scY - halfH
                                val x2 = defVerts[i2] * scX - halfW
                                val y2 = defVerts[i2 + 1] * scY - halfH
                                puppetWirePath.moveTo(x0, y0)
                                puppetWirePath.lineTo(x1, y1)
                                puppetWirePath.lineTo(x2, y2)
                                puppetWirePath.close()
                            }
                            drawPath(
                                puppetWirePath,
                                color = Color(0x30181B22),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.4.dp.toPx() / currentScale),
                            )
                            drawPath(
                                puppetWirePath,
                                color = Color(0x66AAB3C2),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.8.dp.toPx() / currentScale),
                            )
                        }

                        // Draw pushpins + rotation ring on selected pin
                        val pinR = 7.dp.toPx() / currentScale
                        val rotRingR = PuppetWarpGeometry.ROT_RING_RADIUS_DP.dp.toPx() / currentScale
                        tfState.puppetPins.forEachIndexed { idx, pin ->
                            val center = bx(Offset(pin.curX, pin.curY))
                            val isSelected = idx == tfState.selectedPuppetPin
                            if (isSelected) {
                                drawCircle(
                                    color = Morandi.accent.copy(alpha = 0.25f),
                                    radius = rotRingR,
                                    center = center,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx() / currentScale),
                                )
                                drawCircle(
                                    color = Morandi.accent.copy(alpha = 0.85f),
                                    radius = rotRingR,
                                    center = center,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.0.dp.toPx() / currentScale),
                                )
                                val ang = pin.rotationRad.toDouble()
                                val knobCenter = Offset(
                                    center.x + (rotRingR * kotlin.math.cos(ang)).toFloat(),
                                    center.y + (rotRingR * kotlin.math.sin(ang)).toFloat(),
                                )
                                val knobR = 4.5.dp.toPx() / currentScale
                                drawLine(
                                    color = Morandi.accent.copy(alpha = 0.7f),
                                    start = center,
                                    end = knobCenter,
                                    strokeWidth = 1.dp.toPx() / currentScale,
                                )
                                drawCircle(Morandi.accent, radius = knobR, center = knobCenter)
                                drawCircle(Color.White, radius = knobR * 0.45f, center = knobCenter)
                            }
                            val fillCol = when {
                                pin.depth > 0 -> Color(0xFFDCE7DC)
                                pin.depth < 0 -> Color(0xFFE8D8D8)
                                else -> Color(0xFFD8DEE8)
                            }
                            drawCircle(
                                Color(0x55181B22),
                                radius = pinR,
                                center = center,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx() / currentScale),
                            )
                            drawCircle(fillCol, radius = pinR, center = center)
                            drawCircle(
                                if (isSelected) Morandi.accent else Color(0xFFE8ECF2),
                                radius = pinR,
                                center = center,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.4.dp.toPx() / currentScale),
                            )
                            drawCircle(
                                if (isSelected) Morandi.accent else Color(0xFF2B313C),
                                radius = pinR * 0.36f,
                                center = center,
                            )
                        }
                    } else if (tfState.mode == TransformMode.DISTORT) {
                        // 3x3 Mesh Grid with continuous MLS curved lines + 16 Control Handles
                        if (handles.size == 16 && tfState.origMeshPoints.size == 16) {
                            distortGridBorderPath.reset()
                            distortGridInnerPath.reset()
                            val b = tfState.bounds
                            val origPts = tfState.origMeshPoints
                            val transfPts = tfState.meshPoints

                            // 1. Horizontal grid lines (rows 0..3)
                            for (r in 0..3) {
                                val targetPath = if (r == 0 || r == 3) distortGridBorderPath else distortGridInnerPath
                                val py = b.top + b.height * (r / 3f)
                                for (s in 0..DISTORT_LINE_SAMPLES) {
                                    val px = b.left + b.width * (s.toFloat() / DISTORT_LINE_SAMPLES)
                                    val pt = MlsWarp.evaluate(px, py, origPts, transfPts, alpha = 1.0f, weights = distortMlsWeights)
                                    val screenPt = bx(pt)
                                    if (s == 0) {
                                        targetPath.moveTo(screenPt.x, screenPt.y)
                                    } else {
                                        targetPath.lineTo(screenPt.x, screenPt.y)
                                    }
                                }
                            }

                            // 2. Vertical grid lines (cols 0..3)
                            for (c in 0..3) {
                                val targetPath = if (c == 0 || c == 3) distortGridBorderPath else distortGridInnerPath
                                val px = b.left + b.width * (c / 3f)
                                for (s in 0..DISTORT_LINE_SAMPLES) {
                                    val py = b.top + b.height * (s.toFloat() / DISTORT_LINE_SAMPLES)
                                    val pt = MlsWarp.evaluate(px, py, origPts, transfPts, alpha = 1.0f, weights = distortMlsWeights)
                                    val screenPt = bx(pt)
                                    if (s == 0) {
                                        targetPath.moveTo(screenPt.x, screenPt.y)
                                    } else {
                                        targetPath.lineTo(screenPt.x, screenPt.y)
                                    }
                                }
                            }

                            // Draw inner grid lines
                            drawPath(
                                distortGridInnerPath,
                                color = Color(0x38181B22),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx() / currentScale),
                            )
                            drawPath(
                                distortGridInnerPath,
                                color = Color(0x66AAB3C2),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.9.dp.toPx() / currentScale),
                            )

                            // Draw border grid lines
                            frameContrast?.drawImagePath(this, distortGridBorderPath.asAndroidPath(), currentScale)

                            // 3. Draw 16 Control Handles
                            handles.forEachIndexed { idx, h ->
                                val isCorner = (idx == 0 || idx == 3 || idx == 12 || idx == 15)
                                val isActive = (tfState.handle == idx)
                                val hr = (if (isCorner) 7.5.dp.toPx() else 5.5.dp.toPx()) / currentScale
                                drawCircle(Color(if (isActive) 0x80D8DEE8 else 0x55C8CFD8), radius = hr, center = h)
                                drawCircle(
                                    Color(0x44181B22),
                                    radius = hr,
                                    center = h,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx() / currentScale),
                                )
                                drawCircle(
                                    if (isCorner || isActive) Morandi.accent.copy(alpha = 0.85f) else Color(0xAAAAB3C2),
                                    radius = hr,
                                    center = h,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.1.dp.toPx() / currentScale),
                                )
                                drawCircle(Color(0xDCE8ECF2), radius = (if (isCorner) 2.5.dp.toPx() else 1.8.dp.toPx()) / currentScale, center = h)
                            }
                        }
                    } else if (tfState.mode == TransformMode.PERSPECTIVE) {
                        // 4-Point Quad Frame
                        if (handles.size == 4) {
                            val quadPath = androidx.compose.ui.graphics.Path().apply {
                                moveTo(handles[0].x, handles[0].y)
                                lineTo(handles[1].x, handles[1].y)
                                lineTo(handles[2].x, handles[2].y)
                                lineTo(handles[3].x, handles[3].y)
                                close()
                            }
                            frameContrast?.drawImagePath(this, quadPath.asAndroidPath(), currentScale)
                            val handleRadius = 8.dp.toPx() / currentScale
                            handles.forEachIndexed { idx, h ->
                                val isActive = (tfState.handle == idx)
                                drawCircle(Color(if (isActive) 0x80D8DEE8 else 0x55C8CFD8), radius = handleRadius, center = h)
                                drawCircle(Color(0x44181B22), radius = handleRadius, center = h, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx() / currentScale))
                                drawCircle(Morandi.accent.copy(alpha = if (isActive) 0.95f else 0.85f), radius = handleRadius, center = h, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.1.dp.toPx() / currentScale))
                                drawCircle(Color(0xDCE8ECF2), radius = 2.5.dp.toPx() / currentScale, center = h)
                            }
                        }
                    }
                }
}

/** Screen-space controls keep the same size and hit position at every zoom level. */
internal fun DrawScope.drawTransformControls(
    frame: TransformFrame,
    active: Int,
    frameContrast: TransformFrameContrast?,
) {
    val accent = Morandi.accent
    val shadow = Color(0x55181B22)
    val light = Color(0xDCE8ECF2)
    val thin = 1.dp.toPx()
    val thick = 2.dp.toPx()
    val corners = frame.corners
    frameContrast?.drawQuad(this, corners, active)

    val reference = frame.reference ?: frame.center
    val pivot = minOf(7.dp.toPx(), frame.cornerRadius)
    drawCircle(shadow, pivot, reference, style = Stroke(thick))
    drawCircle(if (active == TransformHandle.PIVOT) accent else light, pivot, reference, style = Stroke(thin))
    for (i in 0..1) {
        val axis = if (i == 0) Offset(pivot, 0f) else Offset(0f, pivot)
        drawLine(shadow, reference - axis, reference + axis, thick)
        drawLine(accent, reference - axis, reference + axis, thin)
    }

    val radius = frame.cornerRadius
    for (i in 0..3) {
        val h = corners[i]
        drawCircle(if (active == i) accent else Color(0x55C8CFD8), radius, h)
        drawCircle(shadow, radius, h, style = Stroke(thick))
        drawCircle(light, radius, h, style = Stroke(thin))
        if (radius < 5.dp.toPx()) continue
        val middle = frame.midpoint(i)
        val edgeRadius = radius * 0.62f
        drawCircle(if (active == i + 4) accent else light, edgeRadius, middle)
        drawCircle(shadow, edgeRadius, middle, style = Stroke(thin))
        val diagonal = frame.center - h
        val arrow = diagonal * (radius * 0.68f / diagonal.getDistance())
        val cross = Offset(-arrow.y, arrow.x) * 0.4f
        drawLine(shadow, h - arrow, h + arrow, thick)
        drawLine(light, h - arrow, h + arrow, thin)
        for (sign in -1..1 step 2) {
            val tip = h + arrow * sign.toFloat()
            val base = h + arrow * (0.6f * sign)
            drawLine(light, tip, base + cross, thin)
            drawLine(light, tip, base - cross, thin)
        }
    }

    val knob = frame.rotationCenter
    val r = 11.dp.toPx()
    drawLine(shadow, frame.rotationAnchor, knob, thick)
    drawLine(light, frame.rotationAnchor, knob, thin)
    drawCircle(shadow, r + thin, knob)
    drawCircle(if (active == frame.rotationHandle) accent else light, r, knob)
    val ink = if (active == frame.rotationHandle) light else Morandi.accent
    val arc = r * 0.52f
    drawArc(
        ink, 0f, 270f, false, knob - Offset(arc, arc), Size(arc * 2, arc * 2),
        style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round),
    )
    val tip = knob + Offset(0f, -arc)
    val wing = arc * 0.47f
    drawLine(ink, tip, tip + Offset(-wing, -wing), thick, StrokeCap.Round)
    drawLine(ink, tip, tip + Offset(-wing, wing), thick, StrokeCap.Round)
}
