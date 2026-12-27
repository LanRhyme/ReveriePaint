// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Device-independent slider arithmetic only. These are not ICC profile conversions. */
internal data class InkChannels(val cyan: Float, val magenta: Float, val yellow: Float, val black: Float) {
    fun rgb(): Int {
        fun channel(ink: Float) = (255 * (1f - ink) * (1f - black)).roundToInt().coerceIn(0, 255)
        return Color(channel(cyan), channel(magenta), channel(yellow)).toArgb()
    }

    companion object {
        fun from(r: Int, g: Int, b: Int): InkChannels {
            val light = maxOf(r, g, b)
            if (light == 0) return InkChannels(0f, 0f, 0f, 1f)
            fun ink(channel: Int) = 1f - channel.toFloat() / light
            return InkChannels(ink(r), ink(g), ink(b), 1f - light / 255f)
        }
    }
}

/** RGB and CMYK share the same source color. The host provides clipboard and text input. */
@Composable
fun PaintingColorChannels(
    rgb: Int,
    onRgb: (Int) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    numberInput: @Composable (String, Float, Float, String, (Float) -> Unit, () -> Unit) -> Unit,
    hexRow: @Composable () -> Unit,
) {
    val r = (rgb ushr 16) and 255
    val g = (rgb ushr 8) and 255
    val b = rgb and 255
    val ink = InkChannels.from(r, g, b)
    var editing by remember { mutableStateOf<String?>(null) }

    @Composable
    fun Slider(name: String, value: Float, color: Color, percent: Boolean, change: (Float) -> Unit) {
        val max = if (percent) 100f else 255f
        val suffix = if (percent) "%" else ""
        val from = if (name == "K") Color.Red else Color.Black
        PaintingColorSlider(
            name, value, max, listOf(from, color), onStart, onEnd, change,
            unitSuffix = suffix, onDirectInput = { editing = name }, trackShape = RoundedCornerShape(50),
        )
        if (editing == name) numberInput(name, value, max, suffix, change) { editing = null }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Slider("R", r.toFloat(), Color.Red, false) { onRgb(Color(it.roundToInt(), g, b).toArgb()) }
        Slider("G", g.toFloat(), Color.Green, false) { onRgb(Color(r, it.roundToInt(), b).toArgb()) }
        Slider("B", b.toFloat(), Color.Blue, false) { onRgb(Color(r, g, it.roundToInt()).toArgb()) }
        hexRow()
        Slider("C", ink.cyan * 100, Color.Cyan, true) { onRgb(ink.copy(cyan = it / 100).rgb()) }
        Slider("M", ink.magenta * 100, Color.Magenta, true) { onRgb(ink.copy(magenta = it / 100).rgb()) }
        Slider("Y", ink.yellow * 100, Color.Yellow, true) { onRgb(ink.copy(yellow = it / 100).rgb()) }
        Slider("K", ink.black * 100, Color.Black, true) { onRgb(ink.copy(black = it / 100).rgb()) }
    }
}
