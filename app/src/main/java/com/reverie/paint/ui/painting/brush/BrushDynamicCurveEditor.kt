// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import com.reverie.paint.ui.components.SliderReadout
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.PaintingDynamicCurveEditor
import top.reverienook.revo.ui.RevoTheme

@Composable
fun BrushDynamicCurveEditor(
    config: DynamicOptionConfig,
    onConfigChange: (DynamicOptionConfig) -> Unit,
    modifier: Modifier = Modifier,
    liveInput: Float = -1f,
    cardBg: Color = RevoTheme.colors.panel,
    borderCol: Color = RevoTheme.colors.border,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    title: String? = null,
) {
    PaintingDynamicCurveEditor(
        config, onConfigChange, modifier, liveInput, cardBg, borderCol, textMain, textSub, title,
    ) { value, change ->
        SliderReadout(
            "${(value * 100).toInt()}%", value, 0.05f..1f, "%",
            modifier = Modifier.width(36.dp), fontSize = 11.sp, onConfirm = change,
        )
    }
}
