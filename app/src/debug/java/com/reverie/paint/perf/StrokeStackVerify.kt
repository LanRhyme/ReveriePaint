/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.perf

import android.util.Log
import androidx.core.graphics.createBitmap
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge as Core
import com.reverie.paint.core.runCore
import java.io.File

/**
 * Debug-only stroke workload for ReplayVerifyReceiver on a disposable 1200x900 document.
 * Pass --es path x --es newcanvas 1 --es strokeperf 1 --es out <dir> and read <dir>/strokes.txt.
 * firstFrame and nextFrame time projection preparation only, excluding display upload and presentation.
 */
internal object StrokeStackVerify {
    fun run(vm: PaintViewModel, out: File) {
        vm.runCore {
            val report = File(out, "strokes.txt")
            report.writeText("")
            fun note(text: String) {
                Log.i("RP-StrokeStack", text)
                report.appendText(text + "\n")
            }
            try {
                check(Core.docWidth() == 1200 && Core.docHeight() == 900)
                val preset = (0 until Core.brushPresetCount()).first { "Basic-2_Opacity" in Core.brushPresetName(it) }
                check(Core.loadBrushPreset(preset))
                Core.setToolMode(0)
                Core.setPresetIsEraser(false)
                Core.setBrushCompositeOp("normal")
                Core.setBrushOpacity(1.0)
                Core.setBrushSize(24.0)
                val points = FloatArray(12)
                val dirty = IntArray(32)
                val thumb = createBitmap(1080, 810)
                val canvas = createBitmap(1200, 900)
                val reference = createBitmap(1200, 900)
                fun move(x: Int, y: Int): Boolean {
                    for (i in 0..3) {
                        points[i * 3] = (x + i * 6).toFloat()
                        points[i * 3 + 1] = y.toFloat()
                        points[i * 3 + 2] = 1f
                    }
                    return Core.touchStrokeMoveBatch(points, 4)
                }
                fun stroke(y: Int, samples: LongArray) {
                    val start = System.nanoTime()
                    Core.touchStrokeStart(200.0, y.toDouble(), 1.0)
                    val started = move(206, y)
                    val first = System.nanoTime()
                    val firstCount = Core.beginRenderTiles(dirty)
                    val shown = System.nanoTime()
                    val continued = move(230, y)
                    val moved = System.nanoTime()
                    val nextCount = Core.beginRenderTiles(dirty)
                    val last = System.nanoTime()
                    Core.touchStrokeEnd()
                    val up = System.nanoTime()
                    val endCount = Core.beginRenderTiles(dirty)
                    val end = System.nanoTime()
                    check(started && continued && firstCount > 0 && nextCount > 0 && endCount > 0) {
                        "Empty stroke sample at y=$y ($firstCount, $nextCount, $endCount)"
                    }
                    samples[0] = first - start
                    samples[1] = shown - first
                    samples[2] = moved - shown
                    samples[3] = last - moved
                    samples[4] = up - last
                    samples[5] = end - up
                }
                val times = LongArray(6)
                fun batch(name: String, n: Int) {
                    val series = Array(times.size) { LongArray(n) }
                    repeat(n + 5) { i ->
                        Core.setBrushColor(if (i % 2 == 0) "#e71114" else "#142aff")
                        stroke(195 + i % 15 * 9, times)
                        if (i >= 5) for (k in series.indices) series[k][i - 5] = times[k]
                    }
                    val labels = listOf("startMove", "firstFrame", "move", "nextFrame", "up", "endFrame")
                    val text = series.mapIndexed { i, a ->
                        a.sort()
                        "${labels[i]}=${a[n / 2] / 1000}/${a[n * 95 / 100] / 1000}"
                    }.joinToString(" ")
                    val t = System.nanoTime()
                    repeat(3) { check(Core.renderDocumentThumb(thumb)) }
                    val averageThumbUs = (System.nanoTime() - t) / 3000
                    note("$name n=$n undo=${Core.undoCount()} us(p50/p95) $text thumbMean=$averageThumbUs")
                }
                check(Core.renderToBuffer(canvas, true))
                check(Core.currentLayerIndex() == 1)
                batch("early", 40)
                repeat(300) { stroke(200 + it % 25, times) }
                batch("late", 40)
                fun addStack(goal: Int) {
                    while (Core.currentLayerIndex() < goal) {
                        val index = Core.currentLayerIndex()
                        Core.setBrushColor(if (index % 2 == 0) "#464e8d" else "#6eb854")
                        Core.fillLayer(index)
                        Core.setLayerOpacity(index, .42)
                        Core.addLayer("Layer ${index + 1}")
                        check(Core.currentLayerIndex() > index)
                    }
                    check(Core.renderToBuffer(canvas, true))
                }
                addStack(9)
                batch("over8", 32)
                addStack(25)
                batch("over24", 32)
                val top = Core.currentLayerIndex()
                fun compare(stage: String) {
                    Core.renderToBuffer(canvas)
                    check(Core.renderToBuffer(reference, true))
                    check(canvas.sameAs(reference)) { "pixel mismatch at $stage" }
                }
                check(Core.renderToBuffer(canvas, true))
                fun checkStroke(name: String, color: String, y: Int) {
                    Core.setBrushColor(color)
                    Core.touchStrokeStart(200.0, y.toDouble(), 1.0)
                    try {
                        check(move(206, y))
                        compare("$name in progress")
                    } finally {
                        Core.touchStrokeEnd()
                    }
                    check(Core.renderToBuffer(canvas))
                    check(Core.pickColorAt(212, y, true) == color) { name }
                }
                checkStroke("top", "#33aa33", 100)
                checkStroke("same", "#bb3311", 155)
                compare("same")
                Core.setCurrentLayer(top - 1)
                checkStroke("lower", "#7700ff", 380)
                Core.setCurrentLayer(top)
                checkStroke("return", "#11aa44", 396)
                compare("switch")
                Core.undo()
                check(Core.pickColorAt(212, 396, true) != "#11aa44")
                compare("undo")
                Core.redo()
                check(Core.pickColorAt(212, 396, true) == "#11aa44")
                compare("redo")
                Core.setLayerVisible(top - 1, false)
                check(!Core.layerVisible(top - 1))
                checkStroke("visibility", "#b13477", 342)
                compare("visibility")
                Core.setLayerVisible(top - 1, true)
                Core.setLayerClipped(top, true)
                check(Core.layerVisible(top - 1) && Core.layerClipped(top))
                checkStroke("clipped", "#384522", 424)
                checkStroke("clipped repeat", "#ba7733", 438)
                compare("clipped")
                note("pixels pass")
                note("done")
            } catch (e: Throwable) {
                note(Log.getStackTraceString(e))
            }
        }
    }
}
