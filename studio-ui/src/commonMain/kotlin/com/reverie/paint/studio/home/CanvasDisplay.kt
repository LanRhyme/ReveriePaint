// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

data class CanvasDisplay(
    val fitToEdges: Boolean = false,
    val grid: Boolean = true,
    val opacity: Float = .08f,
    val sizeDp: Int = 16,
) {
    companion object {
        val opacityRange = 0.05f..0.60f
        val cellRange = 12..48
    }
}

/** Both viewports and Android's native contrast sampler tile the same one-pixel grid in screen space. */
@Composable
fun rememberCanvasGrid(background: Color, enabled: Boolean, opacity: Float, sizeDp: Int): ImageBitmap? {
    if (!enabled || opacity <= 0f || !opacity.isFinite()) return null
    val pixels = with(LocalDensity.current) { sizeDp.coerceIn(CanvasDisplay.cellRange).dp.roundToPx() }.coerceAtLeast(8)
    val dark = background.luminance() < 0.5f
    return remember(pixels, dark, opacity) {
        val tile = ImageBitmap(pixels, pixels)
        val canvas = Canvas(tile)
        val paint = Paint().apply {
            color = (if (dark) Color.White else Color.Black).copy(alpha = opacity.coerceIn(0f, 1f))
        }
        // Draw the corner only once, so intersections have the same opacity as lines.
        canvas.drawRect(0f, 0f, pixels.toFloat(), 1f, paint)
        canvas.drawRect(0f, 1f, 1f, pixels.toFloat(), paint)
        tile
    }
}

@Composable
fun Modifier.canvasBackdrop(background: Color, grid: ImageBitmap?): Modifier {
    val brush = remember(grid) {
        grid?.let { ShaderBrush(ImageShader(it, TileMode.Repeated, TileMode.Repeated)) }
    }
    return drawBehind {
        drawRect(background)
        if (brush != null) drawRect(brush)
    }
}

@Composable
internal fun CanvasGridSettings(options: StudioAppearance) {
    SettingsSection(stringResource(Res.string.layout_category_canvas))
    CanvasGridSettings(
        options.canvasDisplay,
        onFit = { options.canvasDisplay = options.canvasDisplay.copy(fitToEdges = it) },
        onGrid = { options.canvasDisplay = options.canvasDisplay.copy(grid = it) },
        onOpacity = { options.canvasDisplay = options.canvasDisplay.copy(opacity = it) },
        onSize = { options.canvasDisplay = options.canvasDisplay.copy(sizeDp = it) },
    )
}

@Composable
fun CanvasGridSettings(
    value: CanvasDisplay,
    onFit: (Boolean) -> Unit,
    onGrid: (Boolean) -> Unit,
    onOpacity: (Float) -> Unit,
    onSize: (Int) -> Unit,
) {
    val spacing = Arrangement.spacedBy(3.dp)
    val motion = RevoTheme.motion
    Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
        DisplayCard(Res.string.settings_fit_canvas_to_edges, first = true) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.FitScreen, null) },
                summary = stringResource(Res.string.settings_fit_canvas_to_edges_desc),
                checked = value.fitToEdges, onCheckedChange = onFit,
            )
        }
        DisplayCard(Res.string.theme_canvas_grid_title, last = !value.grid) { title ->
            RevoSettingSwitch(
                title = title, icon = { Icon(Icons.Rounded.GridOn, null) },
                summary = stringResource(Res.string.theme_canvas_grid_desc),
                checked = value.grid, onCheckedChange = onGrid,
            )
        }
        AnimatedVisibility(value.grid, enter = motion.expandEnter(), exit = motion.collapseExit()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
                DisplayCard(Res.string.theme_canvas_grid_opacity) { title ->
                    RevoSettingSlider(
                        title = title, icon = { Icon(Icons.Rounded.Opacity, null) },
                        summary = stringResource(Res.string.theme_canvas_grid_opacity_desc),
                        value = value.opacity,
                        valueText = stringResource(Res.string.theme_value_percent, (value.opacity * 100).roundToInt()),
                        valueRange = CanvasDisplay.opacityRange, onValueChange = onOpacity,
                    )
                }
                DisplayCard(Res.string.theme_canvas_grid_size, last = true) { title ->
                    RevoSettingSlider(
                        title = title, icon = { Icon(Icons.Rounded.AspectRatio, null) },
                        summary = stringResource(Res.string.theme_canvas_grid_size_desc),
                        value = value.sizeDp.toFloat(),
                        valueText = stringResource(Res.string.theme_value_dp, value.sizeDp),
                        valueRange = CanvasDisplay.cellRange.run { first.toFloat()..last.toFloat() },
                        onValueChange = { onSize(it.roundToInt()) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun DisplayCard(
    label: StringResource,
    first: Boolean = false,
    last: Boolean = false,
    content: @Composable (String) -> Unit,
) {
    val title = stringResource(label)
    RevoSettingCard(
        modifier = Modifier.settingsAnchor(title),
        highlighted = LocalSettingsSelection.current?.highlightTitle == title,
        first = first, last = last,
    ) { content(title) }
}
