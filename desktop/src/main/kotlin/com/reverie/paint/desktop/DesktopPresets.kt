// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.DesktopNativeLibrary
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.BrushCopyInput
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.InitialBrush
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.StudioPresetSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image

internal data class LoadedPreset(val preset: StudioPreset, val defaults: StudioPresetSettings)

/** Run on the engine queue, after the bundled paintops and assets are ready. */
internal fun loadInitialBrush(names: List<String>): LoadedPreset? =
    InitialBrush.candidates.firstNotNullOfOrNull { stem ->
        names.firstOrNull { it.substringBeforeLast('.') == stem }?.let { loadDesktopPreset(it) }
    }

internal fun loadDesktopPreset(
    filename: String,
    saved: StudioPreset? = null,
    customPatterns: Set<String> = emptySet(),
    customTips: Set<String> = emptySet(),
    source: String = filename,
    base: BrushCopyInput? = null,
): LoadedPreset? {
    // Local copies may only reference bundled paintops. Never hand the user-facing id to Krita.
    if (source !in Core.presetNames) return null
    val settings = Core.loadKritaPreset(source) ?: return null
    if (settings.size < 5 || settings.any { !it.isFinite() }) return null
    val angle = ((settings[3] % 360f + 540f) % 360f) - 180f
    val previous = saved?.takeIf { it.filename == filename }
    val native = Core.presetDynamics()
    val dynamics = PresetDynamics.load(native)
    val spacing = if (settings[4] > 0f) settings[4].toDouble().coerceIn(dynamics.spacingRange).toFloat() else 0f
    val preset = StudioPreset(
        filename, settings[2].coerceIn(0f, 1f), angle, spacing, dynamics,
        streamline = base?.streamline ?: 0f, taper = base?.taper ?: 0f, smoothing = base?.smoothing,
        pressure = base?.let { BrushPressure(it.pressureEnabled, it.pressureCurve) },
    )
    val minimum = base?.minSizeLimit?.toFloat() ?: 1f
    val maximum = base?.maxSizeLimit?.toFloat()?.coerceAtMost(512f) ?: 512f
    val defaults = StudioPresetSettings(preset, settings[0].coerceIn(minimum, maximum), settings[1].coerceIn(.01f, 1f))
    val restored = previous?.let {
        val edits = PresetDynamics.load(
            native, previous.dynamics,
            DesktopNativeLibrary.patterns + customPatterns, DesktopNativeLibrary.maskTips + customTips,
        )
        val step = previous.spacing.takeIf { spacing > 0f && it > 0f } ?: spacing
        previous.copy(
            spacing = if (step > 0f) step.toDouble().coerceIn(edits.spacingRange).toFloat() else 0f,
            dynamics = edits,
            pressure = previous.pressure ?: preset.pressure,
        )
    }
    return LoadedPreset(restored ?: preset, defaults)
}

internal suspend fun presetThumbnail(filename: String): ImageBitmap? = withContext(Dispatchers.IO) {
    if (filename !in Core.presetNames) return@withContext null
    val image = if (filename.endsWith(".myb")) filename.removeSuffix(".myb") + "_prev.png" else filename
    val bytes = Core.javaClass.getResourceAsStream("/krita/paintoppresets/$image")?.use { it.readBytes() }
        ?: return@withContext null
    Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }
}
