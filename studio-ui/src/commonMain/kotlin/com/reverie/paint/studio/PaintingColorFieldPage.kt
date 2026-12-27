// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.hsvModelToRgb

/** The wheel and square fill the space left by the actual channel controls and swatch rows. */
@Composable
fun PaintingColorFieldPage(
    embedded: Boolean,
    square: Boolean,
    hue: Float,
    saturation: Float,
    value: Float,
    colorModel: String,
    onHue: (Float) -> Unit,
    onSaturation: (Float) -> Unit,
    onValue: (Float) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    numberInput: @Composable (String, Float, Float, String, (Float) -> Unit, () -> Unit) -> Unit,
    picker: @Composable BoxScope.() -> Unit,
    swatches: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val docked = embedded && constraints.hasBoundedHeight
        val height = maxHeight.coerceAtLeast(280.dp)
        val size = if (docked && maxHeight < height) {
            Modifier.verticalScroll(rememberScrollState()).height(height)
        } else Modifier
        Column(Modifier.fillMaxWidth().then(size), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val field = if (docked) Modifier.weight(1f) else Modifier.height(if (square) 175.dp else 205.dp)
            Box(Modifier.fillMaxWidth().then(field), contentAlignment = Alignment.Center, content = picker)
            PaintingHsvSliders(
                hue, saturation, value, onHue, onSaturation, onValue, onStart, onEnd,
                resolve = { s, v -> Color(hsvModelToRgb(hue, s, v, colorModel)) },
                numberInput = numberInput,
            )
            // Long user palettes scroll independently without shrinking the picker out of view.
            val limit = if (docked) (height - 190.dp).coerceAtLeast(72.dp) else 160.dp
            Box(Modifier.fillMaxWidth().heightIn(max = limit).verticalScroll(rememberScrollState())) { swatches() }
        }
    }
}
