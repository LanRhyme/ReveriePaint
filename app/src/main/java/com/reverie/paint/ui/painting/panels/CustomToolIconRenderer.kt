/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.reverie.paint.core.CustomToolIconBitmapCache
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.model.CustomToolIconCodec
import com.reverie.paint.model.Tool
import com.reverie.paint.studio.PaintingTextGlyph
import com.reverie.paint.studio.PaintingToolIconGlyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

fun CustomToolIcon?.usesColorSelectEmphasis(): Boolean = when (this) {
    is CustomToolIcon.Image -> !tintWithTheme
    is CustomToolIcon.Text -> CustomToolIconCodec.isLikelyColorEmoji(glyph)
    else -> false
}

@Composable
fun ToolIconGlyph(
    tool: Tool,
    customIcon: CustomToolIcon?,
    tint: Color,
    size: Dp,
    contentDescription: String,
    resolveFile: (String) -> File?,
) {
    CustomIconGlyph(
        defaultIconRes = toolIcon(tool),
        fallbackLabel = tool.displayName,
        customIcon = customIcon,
        tint = tint,
        size = size,
        contentDescription = contentDescription,
        resolveFile = resolveFile,
    )
}

@Composable
fun CustomIconGlyph(
    defaultIconRes: Int?,
    fallbackLabel: String,
    customIcon: CustomToolIcon?,
    tint: Color,
    size: Dp,
    contentDescription: String,
    resolveFile: (String) -> File?,
) {
    PaintingToolIconGlyph(
        customIcon, tint, size, contentDescription, CustomToolIconCodec::normalizeGlyph,
        image = { name -> key(name) { savedToolIcon(name, resolveFile) } },
    ) {
        if (defaultIconRes != null) {
            Icon(painterResource(defaultIconRes), contentDescription, Modifier.size(size), tint)
        } else {
            val glyph = CustomToolIconCodec.normalizeGlyph(fallbackLabel).ifEmpty { "•" }
            PaintingTextGlyph(glyph, tint, size, CustomToolIconCodec::normalizeGlyph)
        }
    }
}

@Composable
private fun savedToolIcon(name: String, resolveFile: (String) -> File?): ImageBitmap? {
    val cached = CustomToolIconBitmapCache.get(name)
    val bitmap by produceState<Bitmap?>(initialValue = cached, key1 = name) {
        if (cached != null) return@produceState
        value = withContext(Dispatchers.IO) {
            val file = resolveFile(name) ?: return@withContext null
            BitmapFactory.decodeFile(file.absolutePath)?.also { CustomToolIconBitmapCache.put(name, it) }
        }
    }
    return bitmap?.takeUnless { it.isRecycled }?.asImageBitmap()
}
