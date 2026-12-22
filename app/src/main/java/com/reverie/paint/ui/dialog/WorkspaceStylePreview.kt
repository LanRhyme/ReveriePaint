// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.dialog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import com.reverie.paint.R
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.workspace.*
import com.reverie.paint.model.workspace.WorkspacePreview.HEIGHT
import com.reverie.paint.model.workspace.WorkspacePreview.WIDTH
import com.reverie.paint.ui.painting.studioActions
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoColors
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun WorkspaceStylePreview(
    mode: WorkspaceMode,
    config: FloatingUiConfig,
    leftHand: Boolean,
    modifier: Modifier,
) {
    val colors = RevoTheme.colors
    val surface = lerp(Theme.current.canvasBg, colors.subText, .18f)
    val palette = remember { List(13) { Color.hsv(it * 30f, .90f, .97f) } }
    val accent = remember(colors) { ColorFilter.tint(colors.accent) }
    val tint = remember(colors) { ColorFilter.tint(colors.icon) }
    val embedded = mode == WorkspaceMode.STUDIO
    val actions = when (mode) {
        WorkspaceMode.ATTACHED -> emptyList()
        WorkspaceMode.FLOATING -> config.topBarActionIds
        WorkspaceMode.STUDIO -> config.topBarActionIds.ifEmpty { studioActions }
    }
    val top = buildList {
        add(R.drawable.ic_undo)
        add(R.drawable.ic_redo)
        actions.take(16).forEach { add(QuickActionCatalog.resolveDefaultIconRes(it) ?: R.drawable.ic_plus) }
        add(R.drawable.ic_layers)
        add(R.drawable.ic_settings)
        add(R.drawable.ic_x)
    }.map { painterResource(it) }
    val tools = listOf(
        R.drawable.ic_brush, R.drawable.ic_eraser, R.drawable.ic_droplet,
        R.drawable.ic_fill, R.drawable.ic_lasso, R.drawable.ic_menu,
    ).map { painterResource(it) }
    val bars = remember(mode, config, leftHand) {
        WorkspacePreview.bars(mode, config, leftHand, top.size)
    }
    Canvas(modifier.clip(RoundedCornerShape(RevoTheme.corners.sm))) {
        drawRect(surface)
        scale(size.width / WIDTH, size.height / HEIGHT, Offset.Zero) {
            val area = bars[DockItem.CANVAS] ?: DockRect(0f, 0f, WIDTH, HEIGHT)
            val header = if (embedded) HANDLE_HEIGHT else 0f
            val h = (area.h - header) * .88f
            val w = h * .707f
            translate(area.x, area.y) {
                if (embedded) block(0f, 0f, area.w, header, colors.panelHi)
                block((area.w - w) / 2, (area.h + header - h) / 2, w, h, Color.White)
            }
            for ((item, rect) in bars) {
                if (!item.toolbar) continue
                val horizontal = rect.w > rect.h
                val thickness = minOf(rect.w, rect.h)
                val length = maxOf(rect.w, rect.h)
                val radius = if (embedded) 0f else thickness / 2
                translate(rect.x, rect.y) {
                    block(0f, 0f, rect.w, rect.h, colors.panel, radius)
                    if (mode == WorkspaceMode.ATTACHED) {
                        // Flush outer edge, rounded inner corners.
                        val right = rect.x > 0
                        block(if (right) rect.w - radius else 0f, 0f, radius, rect.h, colors.panel)
                        if (horizontal) block(0f, 0f, rect.w, radius, colors.panel)
                        if (item == DockItem.SLIDERS) block(0f, rect.h - radius, rect.w, radius, colors.panel)
                    }
                    if (item == DockItem.SLIDERS) {
                        sliders(horizontal, thickness, length, colors)
                    } else {
                        val icons = if (item == DockItem.TOP) top else tools
                        val pad = if (embedded) 23f else 4f
                        val step = ((length - pad * 2) / icons.size).coerceAtMost(thickness)
                        val side = minOf(step, thickness) * .78f
                        icons.forEachIndexed { index, icon ->
                            val end = embedded && horizontal && index >= icons.size - 3
                            val pos = if (end) length - (icons.size - index - .5f) * step
                            else pad + (index + .5f) * step
                            val center = if (horizontal) Offset(pos, thickness / 2) else Offset(thickness / 2, pos)
                            translate(center.x - side / 2, center.y - side / 2) {
                                val active = item == DockItem.TOOLS && index == 0
                                with(icon) { draw(Size(side, side), colorFilter = if (active) accent else tint) }
                            }
                        }
                    }
                }
            }
            if (embedded) studioPanels(colors, palette)
        }
    }
}

private fun DrawScope.block(x: Float, y: Float, w: Float, h: Float, color: Color, radius: Float = 0f) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(radius))

private fun DrawScope.sliders(horizontal: Boolean, thickness: Float, length: Float, colors: RevoColors) {
    drawCircle(colors.accent, thickness * .32f, Offset(thickness / 2, thickness / 2))
    val track = thickness * .65f
    val span = (length - 2 * thickness) / 2
    repeat(2) { i ->
        val along = thickness * 1.45f + span * i
        val cross = (thickness - track) / 2
        val fill = lerp(colors.panelHi, colors.icon, .38f)
        val handle = along + if (i == 0) span * .48f else 0f
        if (horizontal) {
            block(along, cross, span * .87f, track, fill, track / 2)
            block(handle, cross, 4f, track, colors.accent)
        } else {
            block(cross, along, track, span * .87f, fill, track / 2)
            block(cross, handle, track, 4f, colors.accent)
        }
    }
}

private fun DrawScope.studioPanels(colors: RevoColors, palette: List<Color>) {
    val wheel = WorkspacePreview.studio.getValue(DockItem.COLOR)
    val layers = WorkspacePreview.studio.getValue(DockItem.LAYERS)
    for (rect in listOf(wheel, layers)) {
        block(rect.x, rect.y, rect.w, rect.h, colors.panel)
        block(rect.x, rect.y, rect.w, HANDLE_HEIGHT, colors.panelHi)
    }
    val center = Offset(wheel.x + wheel.w / 2, wheel.y + wheel.h * .4f)
    drawCircle(Brush.sweepGradient(palette, center), wheel.w * .29f, center, style = Stroke(14f))
    val square = center - Offset(55f, 55f)
    val sample = Size(110f, 110f)
    drawRect(Brush.horizontalGradient(listOf(Color.White, palette.first()), square.x, square.x + 110), square, sample)
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), square.y, square.y + 110), square, sample)
    palette.dropLast(1).forEachIndexed { i, color ->
        block(wheel.x + 9 + i * 23, wheel.y + wheel.h * .81f, 21f, 13f, color, 2f)
    }
    block(layers.x + 58, layers.y + 19, 52f, 4f, colors.accent)
    repeat(2) { i ->
        val y = layers.y + 65 + i * 54
        block(layers.x + 35, y, 36f, 36f, Color.White, 4f)
        block(layers.x + 84, y + 10, 78f, 6f, colors.icon, 3f)
        block(layers.x + 84, y + 24, 42f, 4f, colors.subText, 2f)
    }
}
