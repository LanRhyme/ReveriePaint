// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import android.graphics.Bitmap
import android.view.Choreographer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/** This palette lives across document changes, without borrowing the project's paint device or undo stack. */
internal class MixingPaletteState(private val vm: PaintViewModel) {
    companion object {
        const val WIDTH = 384
        const val HEIGHT = 256
        // Layout shared with MixingPalette::Command and processMixingPalette.
        const val REFRESH = 0
        const val PAINT = 1
        const val BLEND = 2
        const val MOVE = 3
        const val FINISH = 4
        const val CANCEL = 5
        const val CLEAR = 6
        const val UNDO = 7
        const val REDO = 8
        const val PICK = 9
        private const val STRIDE = 6
        private const val CAPACITY = 256
    }

    var pigment by mutableStateOf(vm.prefs.getBoolean("mixing_palette_pigment", true))
        private set
    var tool by mutableIntStateOf(PAINT)
    var radius by mutableFloatStateOf(vm.prefs.getFloat("mixing_palette_radius", 24f).coerceIn(3f, 56f))
    var widthDp by mutableFloatStateOf(vm.prefs.getFloat("mixing_palette_width", 308f).coerceIn(260f, 560f))
    var collapsed by mutableStateOf(vm.prefs.getBoolean("mixing_palette_collapsed", false))
    var xFraction by mutableFloatStateOf(vm.prefs.getFloat("mixing_palette_x", .76f).coerceIn(0f, 1f))
    var yFraction by mutableFloatStateOf(vm.prefs.getFloat("mixing_palette_y", .4f).coerceIn(0f, 1f))
    var flags by mutableIntStateOf(0)
        private set
    var front by mutableStateOf<Bitmap?>(null)
        private set

    fun chooseMode(enabled: Boolean) {
        pigment = enabled
        vm.prefs.edit { putBoolean("mixing_palette_pigment", enabled) }
    }

    fun saveLayout() {
        vm.prefs.edit {
            putBoolean("mixing_palette_collapsed", collapsed)
            putFloat("mixing_palette_x", xFraction)
            putFloat("mixing_palette_y", yFraction)
            putFloat("mixing_palette_width", widthDp)
            putFloat("mixing_palette_radius", radius)
        }
    }

    fun chooseColor(hex: String) {
        vm.updateBrushColor(hex)
        vm.addRecentColor(vm.brushColor)
        tool = PAINT
    }

    // Keep one command batch in flight. The UI never writes the worker buffer
    // and the render thread never writes the displayed or just-retired bitmap.
    private val frames = Array(3) { Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888) }
    private var nextFrame = 0
    private var input = FloatArray(STRIDE * CAPACITY)
    private var batch = FloatArray(STRIDE * CAPACITY)
    private var count = 0
    private var submitted = 0
    private var busy = false
    private var result = 0L
    private val publish = Runnable {
        busy = false
        if (result >= 0) {
            front = frames[nextFrame]
            nextFrame = (nextFrame + 1) % frames.size
            flags = (result ushr 32).toInt()
            val picked = result.toInt()
            if (picked != 0 && vm.mixingPaletteOpen && tool == PICK) {
                chooseColor("#" + (picked and 0xffffff).toString(16).padStart(6, '0').uppercase())
            }
        } else {
            android.util.Log.w("MixingPalette", "Palette batch failed")
        }
        if (count > 0) schedule()
    }
    private val render = Runnable {
        result = try {
            ReverieCoreBridge.processMixingPalette(batch, submitted, frames[nextFrame])
        } catch (e: Exception) {
            android.util.Log.e("MixingPalette", "Could not render palette", e)
            -1L
        }
        vm.mainHandler.post(publish)
    }
    private val flush = Choreographer.FrameCallback {
        val tmp = batch
        batch = input
        input = tmp
        submitted = count
        count = 0
        if (vm.renderHandler?.post(render) != true) busy = false
    }

    private fun schedule() {
        if (busy) return
        busy = true
        Choreographer.getInstance().postFrameCallback(flush)
    }

    fun send(command: Int, x: Float = 0f, y: Float = 0f, argb: Int = 0) {
        // Preserve pen-up and undo even when a busy engine delays a frame.
        if (command == MOVE && count >= CAPACITY - 8) {
            if (input[(count - 1) * STRIDE].toInt() != MOVE) return
            count--
        }
        if (count == CAPACITY) {
            // Only reachable after hundreds of taps without a single render.
            count = 0
            send(CANCEL)
        }
        val offset = count++ * STRIDE
        input[offset] = command.toFloat()
        input[offset + 1] = x
        input[offset + 2] = y
        input[offset + 3] = radius
        input[offset + 4] = (argb and 0xffffff).toFloat()
        input[offset + 5] = if (pigment) 1f else 0f
        schedule()
    }
}
