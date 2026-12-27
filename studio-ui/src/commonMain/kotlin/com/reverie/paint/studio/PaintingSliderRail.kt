// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun PaintingSliderRail(
    contentModifier: Modifier,
    isHorizontal: Boolean,
    lanes: Int,
    color: @Composable () -> Unit,
    sizeSlider: @Composable () -> Unit,
    secondary: @Composable () -> Unit,
) {
    if (isHorizontal) {
        Row(contentModifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            color()
            Spacer(Modifier.width(6.dp))
            if (lanes == 1) {
                Box(Modifier.weight(1f, fill = false)) { sizeSlider() }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f, fill = false)) { secondary() }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    sizeSlider()
                    secondary()
                }
            }
        }
    } else {
        Column(contentModifier.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            color()
            Spacer(Modifier.height(6.dp))
            if (lanes == 1) {
                Box(Modifier.weight(1f, fill = false)) { sizeSlider() }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.weight(1f, fill = false)) { secondary() }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    sizeSlider()
                    secondary()
                }
            }
        }
    }
}
