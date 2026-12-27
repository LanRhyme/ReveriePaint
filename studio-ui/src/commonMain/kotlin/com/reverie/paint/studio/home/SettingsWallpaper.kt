// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class WallpaperDisplay(
    val opacity: Float = .85f,
    val blurDp: Float = 0f,
    val scaleMode: String = "CROP",
    val maskAlpha: Float = .2f,
) {
    companion object {
        val opacityRange = .1f..1f
        val blurRange = 0f..30f
        val maskRange = 0f..0.8f
    }
}

class WallpaperActions(val image: ImageBitmap?, val choose: () -> Unit, val clear: () -> Unit)

/** Both settings previews and full-window backgrounds use the same fit, dim and blur rules. */
@Composable
fun HomeWallpaper(image: ImageBitmap, value: WallpaperDisplay) {
    Image(
        bitmap = image, contentDescription = null,
        contentScale = if (value.scaleMode == "FIT") ContentScale.Fit else ContentScale.Crop,
        alpha = value.opacity,
        modifier = Modifier.fillMaxSize().then(if (value.blurDp > 0f) Modifier.blur(value.blurDp.dp) else Modifier),
    )
    if (value.maskAlpha > 0f) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = value.maskAlpha)))
    }
}

@Composable
fun WallpaperSettings(
    image: ImageBitmap?,
    display: WallpaperDisplay,
    onDisplay: (WallpaperDisplay) -> Unit,
    onChoose: () -> Unit,
    onClear: () -> Unit,
    hasImage: Boolean = image != null,
) {
    val motion = RevoTheme.motion
    val colors = RevoTheme.colors
    val spacing = Arrangement.spacedBy(3.dp)
    Spacer(Modifier.height(8.dp))
    SettingsSection(stringResource(Res.string.theme_home_bg_category))
    Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
        DisplayCard(Res.string.theme_home_bg_title, first = true, last = !hasImage) { title ->
            RevoSettingItem(
                title = title, summary = stringResource(Res.string.theme_home_bg_desc),
                icon = { Icon(Icons.Rounded.Wallpaper, null) },
                below = {
                    Box(
                        Modifier.fillMaxWidth().height(130.dp)
                            .clip(RoundedCornerShape(RevoTheme.corners.md)).background(colors.panelHi),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (hasImage && image != null) {
                            HomeWallpaper(image, display)
                        } else {
                            Text(stringResource(Res.string.theme_home_bg_empty), color = colors.subText, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    WallpaperButtons(hasImage, onChoose, onClear)
                },
            )
        }
        AnimatedVisibility(hasImage, enter = motion.expandEnter(), exit = motion.collapseExit()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
                DisplayCard(Res.string.theme_home_bg_opacity) { title ->
                    RevoSettingSlider(
                        title = title, icon = { Icon(Icons.Rounded.Opacity, null) },
                        summary = stringResource(Res.string.theme_home_bg_opacity_desc),
                        value = display.opacity,
                        valueText = stringResource(Res.string.theme_value_percent, (display.opacity * 100).roundToInt()),
                        valueRange = WallpaperDisplay.opacityRange,
                        onValueChange = { onDisplay(display.copy(opacity = it)) },
                    )
                }
                DisplayCard(Res.string.theme_home_bg_blur) { title ->
                    RevoSettingSlider(
                        title = title, icon = { Icon(Icons.Rounded.BlurOn, null) },
                        summary = stringResource(Res.string.theme_home_bg_blur_desc),
                        value = display.blurDp,
                        valueText = stringResource(Res.string.theme_value_dp, display.blurDp.roundToInt()),
                        valueRange = WallpaperDisplay.blurRange,
                        onValueChange = { onDisplay(display.copy(blurDp = it)) },
                    )
                }
                DisplayCard(Res.string.theme_home_bg_scale_mode) { title ->
                    RevoSettingSegment(
                        title = title, icon = { Icon(Icons.Rounded.AspectRatio, null) },
                        options = listOf(
                            stringResource(Res.string.theme_home_bg_scale_crop),
                            stringResource(Res.string.theme_home_bg_scale_fit),
                        ),
                        selectedIndex = if (display.scaleMode == "FIT") 1 else 0,
                        onSelect = { onDisplay(display.copy(scaleMode = if (it == 1) "FIT" else "CROP")) },
                    )
                }
                DisplayCard(Res.string.theme_home_bg_mask, last = true) { title ->
                    RevoSettingSlider(
                        title = title, icon = { Icon(Icons.Rounded.Brightness4, null) },
                        summary = stringResource(Res.string.theme_home_bg_mask_desc),
                        value = display.maskAlpha,
                        valueText = stringResource(Res.string.theme_value_percent, (display.maskAlpha * 100).roundToInt()),
                        valueRange = WallpaperDisplay.maskRange,
                        onValueChange = { onDisplay(display.copy(maskAlpha = it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WallpaperButtons(hasImage: Boolean, onChoose: () -> Unit, onClear: () -> Unit) {
    val motion = RevoTheme.motion
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RevoButton(onClick = onChoose, modifier = Modifier.weight(1f)) {
            Text(stringResource(if (hasImage) Res.string.theme_home_bg_change else Res.string.theme_home_bg_import))
        }
        AnimatedVisibility(
            visible = hasImage,
            enter = if (motion == RevoMotion.Off) EnterTransition.None else {
                fadeIn(motion.exitTween(180)) + expandHorizontally(motion.enterSpring())
            },
            exit = if (motion == RevoMotion.Off) ExitTransition.None else {
                fadeOut(motion.exitTween(140)) + shrinkHorizontally(motion.exitTween(160))
            },
        ) {
            RevoButton(onClick = onClear, primary = false) { Text(stringResource(Res.string.theme_home_bg_clear)) }
        }
    }
}
