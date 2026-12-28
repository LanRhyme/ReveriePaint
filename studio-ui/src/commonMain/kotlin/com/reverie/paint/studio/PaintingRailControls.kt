// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.exp
import kotlin.math.ln

@Composable
fun PaintingRailContainer(
    shell: Modifier,
    flow: RailFlow,
    grip: @Composable (Modifier) -> Unit,
    content: @Composable () -> Unit,
) {
    val thickness = (36 * flow.lanes).dp
    if (flow.vertical) {
        Column(shell, horizontalAlignment = Alignment.CenterHorizontally) {
            grip(Modifier.fillMaxWidth().height(25.dp))
            Box(Modifier.weight(1f).width(thickness)) { content() }
        }
    } else {
        Row(shell, verticalAlignment = Alignment.CenterVertically) {
            grip(Modifier.fillMaxHeight().width(25.dp))
            Box(Modifier.weight(1f).height(thickness)) { content() }
        }
    }
}

@Composable
fun PaintingGripGlyph(locked: Boolean, horizontal: Boolean) {
    val tint = RevoTheme.colors.subText
    if (locked) {
        Icon(painterResource(Res.drawable.ic_lock), null, Modifier.size(14.dp), tint)
    } else {
        val grip = if (horizontal) Modifier.size(15.dp, 3.dp) else Modifier.size(3.dp, 14.dp)
        Box(grip.background(tint.copy(alpha = .5f), CircleShape))
    }
}

@Composable
fun PaintingRailIcon(
    icon: Painter,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    iconSize: Dp = 20.dp,
    tint: Color? = null,
    enabled: Boolean = true,
    selected: Boolean? = null,
) {
    RevoIconButton(
        description = description, onClick = onClick, modifier = modifier, size = size,
        iconSize = iconSize, tint = tint, enabled = enabled, selected = selected,
    ) { glyphTint, glyphSize ->
        Icon(icon, null, Modifier.size(glyphSize), tint = glyphTint)
    }
}

@Composable
fun PaintingRailSwatch(color: Color, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(color)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
        )
    }
}

@Composable
fun PaintingQuickSliderGroup(
    isHorizontal: Boolean,
    label: String,
    length: Dp,
    slider: @Composable (Modifier) -> Unit,
) {
    val caption = @Composable {
        // Native font metrics vary across systems. Keep the track anchored when the caption or font changes.
        val density = LocalDensity.current
        Box(with(density) { Modifier.size(10.sp.toDp(), 15.sp.toDp()) }, contentAlignment = Alignment.Center) {
            Text(
                label, color = RevoTheme.colors.subText, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, softWrap = false,
            )
        }
    }
    if (isHorizontal) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            caption()
            slider(Modifier.size(length, 32.dp))
        }
    } else {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            caption()
            slider(Modifier.size(32.dp, length))
        }
    }
}

/** Both toolbars use the same logarithmic scale, with limits provided by each brush engine. */
class BrushSizeScale(min: Double, max: Double) {
    private val minimum = min.takeIf { it.isFinite() }?.coerceAtLeast(.5) ?: .5
    private val maximum = max.takeIf { it.isFinite() }?.coerceAtLeast(minimum) ?: minimum
    private val base = ln(minimum)
    private val range = (ln(maximum) - base).coerceAtLeast(1e-6)

    fun fraction(value: Double): Float {
        val size = value.takeUnless { it.isNaN() }?.coerceIn(minimum, maximum) ?: minimum
        return ((ln(size) - base) / range).toFloat().coerceIn(0f, 1f)
    }

    fun size(fraction: Float): Double {
        val value = fraction.takeUnless { it.isNaN() }?.coerceIn(0f, 1f) ?: 0f
        return exp(base + value * range).coerceIn(minimum, maximum)
    }
}
