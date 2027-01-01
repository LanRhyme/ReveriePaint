/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.BrushStrokePreviewCache
import com.reverie.paint.core.BrushThumbCache
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.loadOrRenderBrushStrokePreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

typealias BrushThumbCache = com.reverie.paint.core.BrushThumbCache

@Composable
fun rememberPresetThumb(preset: BrushPresetInfo?): Bitmap? {
    if (preset == null) return null
    val key = preset.id.ifEmpty { preset.name }
    return rememberPresetThumb(key = key, filePath = preset.filePath, thumbVersion = preset.thumbVersion)
}

@Composable
fun rememberPresetThumb(key: String, filePath: String, thumbVersion: Long = 0L): Bitmap? {
    if (key.isBlank()) return null
    val assets = LocalResources.current.assets
    val cached = BrushThumbCache.getFast(key)
    var bmp by remember(key, filePath, thumbVersion) { mutableStateOf(cached) }
    if (cached != null && bmp !== cached) {
        bmp = cached
    }
    LaunchedEffect(key, filePath, thumbVersion) {
        val fast = BrushThumbCache.getFast(key)
        if (fast != null) {
            bmp = fast
        } else if (filePath.isNotBlank() && !BrushThumbCache.isMarkedEmpty(key)) {
            val decoded = withContext(Dispatchers.IO) {
                BrushThumbCache.getFromFile(key, filePath, openAsset = assets::open)
            }
            bmp = decoded
        }
    }
    return bmp
}

@Composable
fun rememberPresetStrokePreview(vm: PaintViewModel, preset: BrushPresetInfo): Bitmap? {
    val epoch = vm.brushModifiedEpoch
    val fast = BrushStrokePreviewCache.getFast(preset.id)
    var bmp by remember(preset.id) { mutableStateOf(fast) }
    if (fast != null && bmp !== fast) {
        bmp = fast
    }
    LaunchedEffect(preset.id, preset.index, epoch) {
        val currentFast = BrushStrokePreviewCache.getFast(preset.id)
        if (currentFast != null) {
            bmp = currentFast
        } else {
            bmp = vm.loadOrRenderBrushStrokePreview(preset.index, preset.id)
        }
    }
    return bmp
}
