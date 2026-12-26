// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorMatrixColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.ReferenceViewport
import com.reverie.paint.model.crosshairContrastMatrix
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.min

/** Isolate view changes from the image layer and its downsampling effect. */
@Composable
internal fun ReferenceViewportOverlay(vm: PaintViewModel, bitmap: Bitmap, imageRevision: Long) {
    val viewport = remember(vm) { ReferenceViewport() }
    DisposableEffect(vm, viewport) {
        vm.referenceViewport = viewport
        vm.canvasHost?.requestCanvasInvalidate()
        onDispose {
            if (vm.referenceViewport === viewport) vm.referenceViewport = null
        }
    }
    val path = remember { Path() }
    val density = LocalDensity.current
    val matrix = remember { Matrix() }
    val background = Morandi.canvasBg.toArgb()
    val filter = remember { ColorMatrixColorFilter(crosshairContrastMatrix()) }
    // Sample just the stroke on the GPU, including the panel background under transparent pixels.
    val line = remember(bitmap, background, density) {
        val backdrop = LinearGradient(0f, 0f, 1f, 0f, background, background, Shader.TileMode.CLAMP)
        val image = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = with(density) { 1.dp.toPx() }
            shader = ComposeShader(backdrop, image, PorterDuff.Mode.SRC_OVER)
            colorFilter = filter
        }
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        @Suppress("UNUSED_VARIABLE")
        val revision = vm.referenceViewportRevision
        @Suppress("UNUSED_VARIABLE")
        val frame = imageRevision
        if (bitmap.isRecycled) return@Canvas
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val scale = min(size.width / w, size.height / h) * 0.95f * vm.referenceCanvasZoom
        val sx = if (vm.referenceIsFlipped) -scale else scale
        val cx = center.x + vm.referenceCanvasPanX
        val cy = center.y + vm.referenceCanvasPanY
        val rotation = vm.referenceCanvasRotation
        viewport.project(cx, cy, w * sx, h * scale, rotation)
        if (viewport.count < 3) return@Canvas
        path.reset()
        path.moveTo(viewport.x(0), viewport.y(0))
        for (i in 1 until viewport.count) path.lineTo(viewport.x(i), viewport.y(i))
        path.close()
        matrix.setTranslate(-w / 2f, -h / 2f)
        matrix.postScale(sx, scale)
        matrix.postRotate(rotation)
        matrix.postTranslate(cx, cy)
        line.shader.setLocalMatrix(matrix)
        drawIntoCanvas { it.nativeCanvas.drawPath(path, line) }
    }
}
