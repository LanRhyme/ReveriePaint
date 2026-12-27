// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import com.reverie.paint.desktop.files.readRecentPreview
import com.reverie.paint.studio.home.FallbackAtmosphereCanvas
import com.reverie.paint.studio.home.HomeAtmosphere
import com.reverie.paint.studio.home.HomeShaderFrame
import com.reverie.paint.studio.home.StudioAppearance
import com.reverie.paint.studio.home.artworkAtmosphereTint
import com.reverie.paint.studio.home.source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import top.reverienook.revo.ui.RevoTheme
import java.io.File

@Composable
internal fun DesktopHomeShader(
    options: StudioAppearance,
    artwork: File?,
    modified: Long,
    inSettings: Boolean,
    onSlowFrames: (() -> Unit)?,
) {
    val colors = RevoTheme.colors
    val accent = colors.accent
    val dark = colors.bg.luminance() < .5f
    val selected = artwork.takeIf { options.homeShaderFollowArtwork }
    val tint by produceState(accent, selected, modified, accent, dark) {
        value = if (selected == null) accent else withContext(Dispatchers.IO) {
            val pixels = readRecentPreview(selected)?.image?.toPixelMap() ?: return@withContext accent
            artworkAtmosphereTint(pixels.width, pixels.height, accent, dark) { x, y -> pixels[x, y].toArgb() }
        }
    }
    HomeAtmosphere(
        preset = options.homeShaderPreset, tint = tint, background = colors.bg, speed = options.speed,
        isForeground = LocalWindowInfo.current.isWindowFocused, inSettings = inSettings,
        onSlowFrames = onSlowFrames?.takeUnless { options.homeShaderUserForced || inSettings },
    ) { DesktopShaderCanvas(it) }
}

/** The only programs accepted here are the three presets built into the common home UI. */
@Composable
internal fun DesktopShaderCanvas(frame: HomeShaderFrame) {
    val builder = remember(frame.preset) {
        runCatching { RuntimeEffect.makeForShader(frame.preset.source).use { RuntimeShaderBuilder(it) } }.getOrNull()
    }
    if (builder == null) {
        FallbackAtmosphereCanvas(frame)
        return
    }
    val paint = remember(builder) { Paint() }
    DisposableEffect(builder) {
        onDispose {
            paint.close()
            builder.close()
        }
    }
    // Render at the same bounded resolution as Android's RenderNode, then upscale once.
    Spacer(
        Modifier.fillMaxSize().layout { measurable, constraints ->
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val (sw, sh) = frame.resolution(w.toFloat(), h.toFloat())
            val child = measurable.measure(Constraints.fixed(sw, sh))
            layout(w, h) {
                child.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    compositingStrategy = CompositingStrategy.Offscreen
                    scaleX = w.toFloat() / sw
                    scaleY = h.toFloat() / sh
                }
            }
        }.drawWithCache {
            val rect = Rect.makeWH(size.width, size.height)
            builder.uniform("uResolution", size.width, size.height)
            with(frame.baseBg) { builder.uniform("uBaseBg", red, green, blue) }
            with(frame.tint) { builder.uniform("uTint", red, green, blue) }
            builder.uniform("uStrength", frame.strength)
            builder.uniform("uIsDark", if (frame.isDark) 1f else 0f)
            onDrawBehind {
                builder.uniform("uTime", frame.time())
                builder.makeShader().use { shader ->
                    paint.shader = shader
                    drawContext.canvas.skiaCanvas.drawRect(rect, paint)
                }
            }
        },
    )
}
