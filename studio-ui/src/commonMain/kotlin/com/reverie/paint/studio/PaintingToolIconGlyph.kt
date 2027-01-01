// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.RevoTheme

internal val paintingBuiltinIcons = mapOf(
    "ic_brush" to Res.drawable.ic_brush,
    "ic_pencil" to Res.drawable.ic_pencil,
    "ic_brush_quick" to Res.drawable.ic_brush_quick,
    "ic_eraser" to Res.drawable.ic_eraser,
    "ic_eraser_mode" to Res.drawable.ic_eraser_mode,
    "ic_smudge" to Res.drawable.ic_smudge,
    "ic_finger_smudge" to Res.drawable.ic_finger_smudge,
    "ic_liquify" to Res.drawable.ic_liquify,
    "ic_fill" to Res.drawable.ic_fill,
    "ic_enclose_fill" to Res.drawable.ic_enclose_fill,
    "ic_gradient" to Res.drawable.ic_gradient,
    "ic_picker" to Res.drawable.ic_picker,
    "ic_palette" to Res.drawable.ic_palette,
    "ic_oklch" to Res.drawable.ic_oklch,
    "ic_lasso" to Res.drawable.ic_lasso,
    "ic_lasso_multi" to Res.drawable.ic_lasso_multi,
    "ic_magicwand" to Res.drawable.ic_magicwand,
    "ic_select_rect" to Res.drawable.ic_select_rect,
    "ic_select_ellipse" to Res.drawable.ic_select_ellipse,
    "ic_select_polygon" to Res.drawable.ic_select_polygon,
    "ic_select_similar" to Res.drawable.ic_select_similar,
    "ic_select" to Res.drawable.ic_select,
    "ic_invert_selection" to Res.drawable.ic_invert_selection,
    "ic_shapes" to Res.drawable.ic_shapes,
    "ic_rect" to Res.drawable.ic_rect,
    "ic_circle" to Res.drawable.ic_circle,
    "ic_ellipse" to Res.drawable.ic_ellipse,
    "ic_triangle" to Res.drawable.ic_triangle,
    "ic_line" to Res.drawable.ic_line,
    "ic_polyline" to Res.drawable.ic_polyline,
    "ic_move" to Res.drawable.ic_move,
    "ic_crop" to Res.drawable.ic_crop,
    "ic_crop_frame" to Res.drawable.ic_crop_frame,
    "ic_tf_standard" to Res.drawable.ic_tf_standard,
    "ic_tf_free" to Res.drawable.ic_tf_free,
    "ic_tf_perspective" to Res.drawable.ic_tf_perspective,
    "ic_tf_distort" to Res.drawable.ic_tf_distort,
    "ic_layers" to Res.drawable.ic_layers,
    "ic_quick_layer" to Res.drawable.ic_quick_layer,
    "ic_mask" to Res.drawable.ic_mask,
    "ic_alpha_lock" to Res.drawable.ic_alpha_lock,
    "ic_layerstack" to Res.drawable.ic_layerstack,
    "ic_grid" to Res.drawable.ic_grid,
    "ic_symmetry" to Res.drawable.ic_symmetry,
    "ic_perspective" to Res.drawable.ic_perspective,
    "ic_ruler" to Res.drawable.ic_ruler,
    "ic_guide_lines" to Res.drawable.ic_guide_lines,
    "ic_panel_frame" to Res.drawable.ic_panel_frame,
    "ic_reference" to Res.drawable.ic_reference,
    "ic_image_adjust" to Res.drawable.ic_image_adjust,
    "ic_camera" to Res.drawable.ic_camera,
    "ic_hand" to Res.drawable.ic_hand,
    "ic_touch_off" to Res.drawable.ic_touch_off,
    "ic_zoom_in" to Res.drawable.ic_zoom_in,
    "ic_text" to Res.drawable.ic_text,
    "ic_stamp" to Res.drawable.ic_stamp,
    "ic_canvas_resize" to Res.drawable.ic_canvas_resize,
    "ic_star" to Res.drawable.ic_star,
    "ic_star_filled" to Res.drawable.ic_star_filled,
    "ic_heart" to Res.drawable.ic_heart,
    "ic_moon" to Res.drawable.ic_moon,
    "ic_sun" to Res.drawable.ic_sun,
    "ic_droplet" to Res.drawable.ic_droplet,
    "ic_opacity" to Res.drawable.ic_opacity,
    "ic_flow" to Res.drawable.ic_flow,
    "ic_eye" to Res.drawable.ic_eye,
    "ic_shortcut" to Res.drawable.ic_shortcut,
    "ic_sliders" to Res.drawable.ic_sliders,
    "ic_clip" to Res.drawable.ic_clip,
    "ic_lock" to Res.drawable.ic_lock,
    "ic_bookmark_plus" to Res.drawable.ic_bookmark_plus,
    "ic_focus_view" to Res.drawable.ic_focus_view,
)

@Composable
fun PaintingToolIconGlyph(
    icon: CustomToolIcon?,
    tint: Color,
    size: Dp,
    description: String?,
    normalize: (String, Int) -> String,
    image: @Composable (String) -> ImageBitmap?,
    fallback: @Composable () -> Unit,
) {
    when (icon) {
        null -> fallback()
        is CustomToolIcon.Text -> PaintingTextGlyph(icon.glyph, tint, size, normalize)
        is CustomToolIcon.Builtin -> {
            val resource = paintingBuiltinIcons[icon.iconKey]
            if (resource == null) fallback()
            else Icon(painterResource(resource), description, Modifier.size(size), tint)
        }
        is CustomToolIcon.Image -> {
            val bitmap = image(icon.fileName)
            if (bitmap == null) fallback()
            else PaintingIconImage(bitmap, icon.tintWithTheme, tint, size, description)
        }
    }
}

@Composable
internal fun PaintingIconImage(
    bitmap: ImageBitmap,
    followTheme: Boolean,
    tint: Color,
    size: Dp,
    description: String? = null,
) {
    Image(
        bitmap, description, Modifier.size(size).clip(RoundedCornerShape(RevoTheme.corners.sm)),
        contentScale = ContentScale.Crop,
        colorFilter = if (followTheme) ColorFilter.tint(tint) else null,
    )
}

@Composable
fun PaintingTextGlyph(glyph: String, tint: Color, size: Dp, normalize: (String, Int) -> String) {
    if (!size.value.isFinite() || size <= 0.dp) return
    // Font scaling is already reflected by the icon box.
    val ratio = remember(glyph) {
        if (normalize(glyph, 1) == glyph) 0.74f else 0.50f
    }
    val maxSize = with(LocalDensity.current) { (size * ratio).toSp() }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        BasicText(
            text = glyph,
            style = TextStyle(color = tint, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = maxSize * 0.5f, maxFontSize = maxSize),
        )
    }
}
