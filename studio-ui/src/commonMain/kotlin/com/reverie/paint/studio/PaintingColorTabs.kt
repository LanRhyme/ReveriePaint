// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoIconSegmentedBar

enum class StudioColorTab(val title: StringResource, val icon: DrawableResource? = null) {
    Wheel(Res.string.style_color_wheel, Res.drawable.ic_tabler_color_wheel),
    Square(Res.string.style_color_square, Res.drawable.ic_tabler_color_square),
    Harmony(Res.string.style_harmony),
    Palette(Res.string.style_palette, Res.drawable.ic_grid),
    Sliders(Res.string.style_sliders, Res.drawable.ic_sliders),
}

// The quick window stores four independent indices, without the harmony page.
private val quickColorTabs = StudioColorTab.entries.filterNot { it == StudioColorTab.Harmony }

@Composable
fun PaintingColorTabs(
    selected: Int,
    onSelect: (Int) -> Unit,
    compact: Boolean = false,
    label: @Composable (StudioColorTab) -> String = { stringResource(it.title) },
) {
    val tabs = if (compact) quickColorTabs else StudioColorTab.entries
    RevoIconSegmentedBar(
        labels = tabs.map { label(it) }, selectedIndex = selected, onSelect = onSelect,
        modifier = Modifier.fillMaxWidth().height(if (compact) 32.dp else 36.dp),
        iconSize = if (compact) 17.dp else 18.dp,
    ) { index, tint ->
        val drawable = tabs[index].icon
        if (drawable != null) Icon(painterResource(drawable), null, tint = tint) else HarmonyTabIcon(tint)
    }
}

@Composable
private fun HarmonyTabIcon(tint: Color) {
    Canvas(modifier = Modifier.size(17.dp)) {
        val r = size.minDimension / 2f
        drawCircle(tint, radius = r, style = Stroke(1.8.dp.toPx()))
        val cx = size.width / 2f
        val cy = size.height / 2f
        val innerR = r * 0.52f
        val p1 = Offset(cx, cy - innerR)
        val p2 = Offset(cx + innerR * 0.866f, cy + innerR * 0.5f)
        val p3 = Offset(cx - innerR * 0.866f, cy + innerR * 0.5f)
        val path = Path().apply {
            moveTo(p1.x, p1.y)
            lineTo(p2.x, p2.y)
            lineTo(p3.x, p3.y)
            close()
        }
        drawPath(path, color = tint.copy(alpha = 0.35f))
        drawPath(path, color = tint, style = Stroke(1.2.dp.toPx()))
        drawCircle(tint, radius = 1.8.dp.toPx(), center = p1)
        drawCircle(tint, radius = 1.8.dp.toPx(), center = p2)
        drawCircle(tint, radius = 1.8.dp.toPx(), center = p3)
    }
}
