// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.LayerKind
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingLayerImage(image: ImageBitmap) {
    Image(image, stringResource(Res.string.layer_thumbnail), Modifier.fillMaxSize())
}

@Composable
fun PaintingLayerTypeIcon(kind: LayerKind, accent: Color = RevoTheme.colors.accent, stroke: Boolean = false) {
    if (stroke) {
        Icon(
            painterResource(Res.drawable.ic_shape_stroke), stringResource(Res.string.layer_type_stroke),
            Modifier.size(12.dp), accent,
        )
        return
    }
    when (kind) {
        LayerKind.Fill, LayerKind.Pattern, LayerKind.PaintedFill -> Icon(
            painterResource(Res.drawable.ic_fill), stringResource(Res.string.layer_fill_layer),
            Modifier.size(12.dp), accent,
        )
        LayerKind.Vector -> Icon(
            painterResource(Res.drawable.ic_shape_bezier), stringResource(Res.string.layer_type_vector),
            Modifier.size(12.dp), accent,
        )
        LayerKind.Adjustment -> PaintingFilterIcon(thumbnail = false, accent)
        LayerKind.Clone -> Icon(
            painterResource(Res.drawable.ic_copy), stringResource(Res.string.layer_clone), Modifier.size(12.dp), accent,
        )
        else -> Unit
    }
}

@Composable
fun PaintingLayerTypeTag(tag: String, color: Color = RevoTheme.colors.subText) {
    if (tag.isNotEmpty()) {
        Text(tag, color = color, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Keep the same 13 dp status rail on both hosts, including the optional desktop unlock action. */
@Composable
fun PaintingLayerStatus(
    selected: Boolean,
    solo: Boolean,
    clipped: Boolean,
    inherited: Boolean,
    alphaLocked: Boolean,
    locked: Boolean,
    reference: Boolean = false,
    unlock: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = RevoTheme.colors
    val tint = if (selected) colors.text.copy(alpha = .85f) else colors.subText
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (solo) Icon(
            painterResource(Res.drawable.ic_solo), stringResource(Res.string.layer_solo),
            Modifier.size(13.dp), colors.accent,
        )
        PaintingLayerAlphaBadge(clipped, inherited, tint, 13.dp)
        if (reference) Icon(
            painterResource(Res.drawable.ic_reference), stringResource(Res.string.layer_reference),
            Modifier.size(15.dp), colors.accent,
        )
        if (alphaLocked) Icon(
            painterResource(Res.drawable.ic_alpha_lock), stringResource(Res.string.layer_alpha_lock),
            Modifier.size(13.dp), tint,
        )
        if (locked) Icon(
            painterResource(Res.drawable.ic_lock),
            stringResource(if (unlock != null) Res.string.layer_unlock else Res.string.layer_locked),
            Modifier.size(13.dp).then(if (unlock == null) Modifier else Modifier.clickable(onClick = unlock)), tint,
        )
        trailing()
    }
}
