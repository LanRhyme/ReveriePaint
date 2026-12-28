// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

/** The host supplies only the drawing surface and actions supported by its preview engine. */
@Composable
fun PaintingScratchpad(
    wide: Boolean,
    modifier: Modifier,
    canUndo: Boolean,
    canClear: Boolean,
    undo: () -> Unit,
    clear: () -> Unit,
    ink: Color,
    selectColor: (Color) -> Unit,
    size: Float,
    opacity: Float,
    baseInk: Color? = null,
    empty: Boolean = !canClear,
    background: Int? = null,
    onBackground: ((Int) -> Unit)? = null,
    setThumbnail: (() -> Unit)? = null,
    importThumbnail: (() -> Unit)? = null,
    expanded: Boolean = true,
    toggleExpanded: (() -> Unit)? = null,
    close: (() -> Unit)? = null,
    engineLabel: StringResource = Res.string.brush_studio_scratchpad_sub,
    canvas: @Composable (Modifier) -> Unit,
) {
    val colors = RevoTheme.colors
    val originalInk = baseInk ?: remember { ink }
    var localBackground by remember { mutableIntStateOf(0) }
    val mode = background ?: localBackground
    Column(
        modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
            .background(colors.panel).padding(12.dp),
    ) {
        ScratchpadHeader(engineLabel) {
            ScratchpadAction(
                Res.drawable.ic_undo, Res.string.brush_studio_scratchpad_undo, undo, enabled = canUndo,
            )
            ScratchpadAction(
                Res.drawable.ic_trash, Res.string.brush_studio_scratchpad_clear, clear, enabled = canClear,
            )
            val (icon, action) = when (mode) {
                0 -> Res.drawable.ic_grid to Res.string.scratchpad_bg_solid
                1 -> Res.drawable.ic_sun to Res.string.scratchpad_bg_dark
                else -> Res.drawable.ic_moon to Res.string.scratchpad_bg_checker
            }
            ScratchpadAction(
                icon, action,
                {
                    val next = (mode + 1) % 3
                    localBackground = next
                    onBackground?.invoke(next)
                },
                colors.subText,
            )
            if (setThumbnail != null) {
                ScratchpadAction(
                    Res.drawable.ic_stamp, Res.string.brush_studio_scratchpad_set_icon, setThumbnail, colors.accent,
                )
            }
            if (importThumbnail != null) {
                ScratchpadAction(Res.drawable.ic_image, Res.string.brush_studio_import_thumbnail, importThumbnail)
            }
            if (!wide && toggleExpanded != null) {
                ScratchpadAction(
                    if (expanded) Res.drawable.ic_arrow_up else Res.drawable.ic_arrow_down,
                    if (expanded) Res.string.scratchpad_collapse else Res.string.scratchpad_expand,
                    toggleExpanded, colors.subText, iconSize = 14.dp,
                )
            }
            if (!wide && close != null) {
                ScratchpadAction(Res.drawable.ic_x, Res.string.common_close, close, colors.subText)
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().weight(1f).clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                .background(if (mode == 2) Color(0xFF24262B) else Color.White),
        ) {
            if (mode == 0) PaintingCheckerboard(Modifier.fillMaxSize(), Color.White, Color(0xFFE8E8EC))
            canvas(Modifier.fillMaxSize())
            if (empty) {
                Text(
                    stringResource(Res.string.brush_studio_scratchpad_hint),
                    color = if (mode == 2) Color(0x88FFFFFF) else Color(0x66000000),
                    fontSize = 12.sp, modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        ScratchpadInk(originalInk, ink, selectColor, size, opacity)
    }
}

@Composable
private fun ScratchpadHeader(engineLabel: StringResource, buttons: @Composable RowScope.() -> Unit) {
    val colors = RevoTheme.colors
    Row(
        // Reserve both text lines independently of fallback font metrics. The pad origin also
        // anchors texture sampling, so a taller system font otherwise shifts the painted pattern.
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)
            .heightIn(min = with(LocalDensity.current) { 32.sp.toDp() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(Res.string.brush_studio_scratchpad_title),
                color = colors.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(engineLabel),
                color = colors.subText, fontSize = 10.sp, lineHeight = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        buttons()
    }
}

@Composable
private fun ScratchpadAction(
    icon: DrawableResource,
    description: StringResource,
    action: () -> Unit,
    tint: Color = RevoTheme.colors.text,
    enabled: Boolean = true,
    iconSize: Dp = 15.dp,
) {
    PaintingRailIcon(
        painterResource(icon), stringResource(description), action,
        tint = tint, enabled = enabled, iconSize = iconSize, size = 30.dp,
    )
}

@Composable
private fun ScratchpadInk(
    base: Color,
    ink: Color,
    select: (Color) -> Unit,
    size: Float,
    opacity: Float,
) {
    val colors = RevoTheme.colors
    val swatches = remember(base) {
        listOf(
            base, Color(0xFF1E1F24), Color(0xFFD94E4E), Color(0xFF3B7DD8),
            Color(0xFFE6B84C), Color.White, Color(0xFF4CAF7D),
        ).distinct().take(6)
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            for (color in swatches) {
                val active = color == ink
                val interaction = remember { MutableInteractionSource() }
                Box(
                    Modifier.size(if (active) 20.dp else 18.dp)
                        .pressScale(interaction, pressedScale = 0.90f)
                        .clip(CircleShape).background(color)
                        .border(
                            width = if (active) 2.dp else 0.8.dp,
                            color = if (active) colors.accent else colors.text.copy(alpha = 0.18f),
                            shape = CircleShape,
                        )
                        .semantics { contentDescription = color.paletteHex() }
                        .selectable(active, interaction, indication = null, role = Role.RadioButton) { select(color) },
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val chip = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .background(colors.panelHi).padding(horizontal = 8.dp, vertical = 4.dp)
            Text(
                "${size.toInt()}px", color = colors.text, modifier = chip,
                fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium,
            )
            Text(
                "${(opacity * 100).toInt()}%", color = colors.subText, modifier = chip,
                fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
fun PaintingCheckerboard(
    modifier: Modifier,
    color1: Color,
    color2: Color,
    gridSize: Dp = 12.dp,
) {
    Canvas(modifier) {
        val step = gridSize.toPx()
        if (!step.isFinite() || step <= 0f) return@Canvas
        val cols = (size.width / step).toInt() + 1
        val rows = (size.height / step).toInt() + 1
        for (x in 0 until cols) {
            for (y in 0 until rows) {
                drawRect(if ((x + y) % 2 == 0) color1 else color2, Offset(x * step, y * step), Size(step, step))
            }
        }
    }
}
