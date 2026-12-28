// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.hsvModelToRgb
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** The quick window has its own tab indices and hides harmony and the main editor's gradient controls. */
@Composable
fun PaintingQuickColorPage(
    tab: Int,
    embedded: Boolean,
    shape: String,
    model: String,
    hue: Float,
    saturation: Float,
    value: Float,
    hex: String,
    compare: Boolean,
    previous: Color,
    onHsvChange: (Float, Float, Float) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    numberInput: @Composable (String, Float, Float, String, (Float) -> Unit, () -> Unit) -> Unit,
    palettes: @Composable () -> Unit,
) {
    val onHue = { h: Float -> onHsvChange(h, saturation, value) }
    @Composable
    fun field(square: Boolean) {
        PaintingColorFieldPicker(
            square, shape, if (!square && shape != "SQUARE") "hsv" else model,
            hue, saturation, value, compare, previous,
            onHue, { s, v -> onHsvChange(hue, s, v) }, onStart, onEnd,
            topOverflowAllowance = 38.dp, compact = true,
        )
    }
    when (tab) {
        0 -> Box(if (embedded) Modifier.aspectRatio(1f) else Modifier.size(180.dp)) { field(false) }
        1 -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.fillMaxWidth().then(if (embedded) Modifier.weight(1f) else Modifier.height(142.dp))) {
                field(true)
            }
            var editing by remember { mutableStateOf(false) }
            PaintingColorSlider(
                "H", hue, 360f, hueSpectrum, onStart, onEnd, onHue,
                unitSuffix = "°", onDirectInput = { editing = true },
            )
            if (editing) numberInput("H", hue, 360f, "°", onHue) { editing = false }
        }
        2 -> palettes()
        else -> Column(
            Modifier.fillMaxWidth().then(if (embedded) Modifier.fillMaxHeight() else Modifier.height(182.dp)),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PaintingHsvSliders(
                hue, saturation, value, onHue,
                { onHsvChange(hue, it, value) }, { onHsvChange(hue, saturation, it) }, onStart, onEnd,
                resolve = { s, v -> Color(hsvModelToRgb(hue, s, v, model)) },
                valueLabel = when (model) {
                    "hsl" -> "L"
                    "hsy" -> "Y'"
                    else -> "V"
                },
                numberInput = numberInput,
            )
            Spacer(Modifier.weight(1f))
            val colors = RevoTheme.colors
            Row(
                Modifier.fillMaxWidth().background(colors.panelHi, RevoSmoothCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("HEX", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.subText)
                Text(hex.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            }
        }
    }
}
