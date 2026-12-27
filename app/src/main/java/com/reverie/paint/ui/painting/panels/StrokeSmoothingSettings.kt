/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import com.reverie.paint.core.*
import com.reverie.paint.studio.PaintingBrushSmoothing
import com.reverie.paint.studio.PaintingGlobalSmoothing

@Composable
internal fun StrokeSmoothingSettings(vm: PaintViewModel) {
    val id = vm.sliderBrushId
    val custom = id?.let { vm.brushInputProfiles[it]?.smoothing }
    PaintingGlobalSmoothing(vm.globalSmoothing, custom, vm::updateGlobalSmoothing) {
        if (id != null) vm.setBrushSmoothing(id, null)
    }
}

@Composable
internal fun BrushSmoothingSettings(vm: PaintViewModel, id: String) {
    PaintingBrushSmoothing(vm.globalSmoothing, vm.brushInputProfiles[id]?.smoothing) {
        vm.setBrushSmoothing(id, it)
    }
}
