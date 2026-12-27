// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.reverie.paint.core.*
import com.reverie.paint.studio.EncloseFillOptions
import com.reverie.paint.studio.PaintingEncloseFillPanel
import dev.chrisbanes.haze.HazeState

@Composable
fun EncloseFillPanel(
    vm: PaintViewModel,
    closeGap: Int = vm.encloseFillCloseGap,
    onCloseGap: (Int) -> Unit = { vm.updateEncloseFillCloseGap(it) },
    tolerance: Int = vm.encloseFillTolerance,
    onTolerance: (Int) -> Unit = { vm.updateEncloseFillTolerance(it) },
    sampleLayers: Int = vm.encloseFillSampleLayers,
    onSampleLayers: (Int) -> Unit = { vm.updateEncloseFillSampleLayers(it) },
    erase: Boolean = vm.encloseFillErase,
    onErase: (Boolean) -> Unit = { vm.updateEncloseFillErase(it) },
    expand: Int = vm.encloseFillExpand,
    onExpand: (Int) -> Unit = { vm.updateEncloseFillExpand(it) },
    feather: Int = vm.encloseFillFeather,
    onFeather: (Int) -> Unit = { vm.updateEncloseFillFeather(it) },
    hazeState: HazeState? = null,
) {
    val settings = EncloseFillOptions(
        tolerance, sampleLayers, expand, feather, closeGap, vm.encloseFillRegionMode,
        vm.encloseFillSpecificColor, vm.encloseFillIncludeContour, erase,
    ).normalized()
    val color = remember(vm.brushColor) { runCatching { android.graphics.Color.parseColor(vm.brushColor) }.getOrNull() }
    ToolFloatPanel(vm = vm, hazeState = hazeState) {
        PaintingEncloseFillPanel(
            options = settings,
            onChange = { next ->
                when {
                    next.closeGap != settings.closeGap -> onCloseGap(next.closeGap)
                    next.tolerance != settings.tolerance -> onTolerance(next.tolerance)
                    next.sampleLayers != settings.sampleLayers -> onSampleLayers(next.sampleLayers)
                    next.erase != settings.erase -> onErase(next.erase)
                    next.expand != settings.expand -> onExpand(next.expand)
                    next.feather != settings.feather -> onFeather(next.feather)
                    next.regionMode != settings.regionMode -> vm.updateEncloseFillRegionMode(next.regionMode)
                    next.specificColor != settings.specificColor ->
                        vm.updateEncloseFillSpecificColor(next.specificColor)
                    next.includeContour != settings.includeContour ->
                        vm.updateEncloseFillIncludeContour(next.includeContour)
                }
            },
            brushColor = color ?: settings.specificColor,
        )
    }
}
