// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.thumbFor
import com.reverie.paint.studio.PaintingLayerHitPopup
import com.reverie.paint.studio.PaintingLayerHitRow

@Composable
fun LayerHitPopup(
    vm: PaintViewModel,
    hitIndices: List<Int>,
    anchor: Offset?,
    onDismiss: () -> Unit,
    onSelectLayer: (Int) -> Unit,
    visible: Boolean = true,
) {
    val layers = remember(vm.layers, hitIndices) {
        hitIndices.mapNotNull { idx -> vm.layers.find { it.index == idx } }
    }
    PaintingLayerHitPopup(anchor, layers.size, visible, onDismiss) {
        layers.forEach { layer ->
            val preview = vm.thumbFor(layer)?.takeUnless { it.isRecycled }?.asImageBitmap()
            PaintingLayerHitRow(
                layerDisplayName(layer.name), preview, layer.index == vm.currentLayerIndex, layer.clipped, layer.locked,
            ) { if (visible) onSelectLayer(layer.index) }
        }
    }
}
