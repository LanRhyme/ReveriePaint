// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.StudioPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image

internal data class LoadedPreset(val preset: StudioPreset, val size: Float, val opacity: Float)

internal fun loadDesktopPreset(filename: String): LoadedPreset? {
    if (filename !in Core.presetNames) return null
    val settings = Core.loadKritaPreset(filename) ?: return null
    val angle = ((settings[3] % 360f + 540f) % 360f) - 180f
    val spacing = if (settings[4] > 0f) settings[4].coerceIn(.05f, 2f) else 0f
    return LoadedPreset(
        StudioPreset(filename, settings[2].coerceIn(0f, 1f), angle, spacing),
        settings[0].coerceIn(1f, 512f), settings[1].coerceIn(.01f, 1f),
    )
}

internal suspend fun presetThumbnail(filename: String): ImageBitmap? = withContext(Dispatchers.IO) {
    if (filename !in Core.presetNames) return@withContext null
    val image = if (filename.endsWith(".myb")) filename.removeSuffix(".myb") + "_prev.png" else filename
    val bytes = Core.javaClass.getResourceAsStream("/krita/paintoppresets/$image")?.use { it.readBytes() }
        ?: return@withContext null
    Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }
}
