// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.HolidayPixels
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@Composable
internal fun HolidayPixelGift(
    scene: HolidayScene,
    colors: AppColors,
    iconOnly: Boolean = false,
    onOpen: () -> Unit,
) {
    val name = stringResource(scene.title)
    val ribbon = remember { listOf(".11.11.", ".1.1.1.", "2221222", "2221222", ".33133.", ".22122.", ".22122.") }
    Row(
        Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.holiday_play, name)) {
            onOpen()
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val gift = if (iconOnly) Modifier.size(20.dp).semantics { contentDescription = name }
            else Modifier.size(16.dp)
        Canvas(gift) {
            val pitch = size.width / 7
            for (y in ribbon.indices) for (x in ribbon[y].indices) {
                val color = when (ribbon[y][x]) {
                    '1' -> scene.inks[4]
                    '2' -> scene.inks[5]
                    '3' -> scene.inks[6]
                    else -> continue
                }
                drawRect(color, Offset(x * pitch, y * pitch), Size(pitch + 0.3f, pitch + 0.3f))
            }
        }
        if (iconOnly) return@Row
        Text(
            name, color = colors.subText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(13.dp), tint = colors.subText)
    }
}

@Composable
internal fun HolidayPixelBoard(
    vm: PaintViewModel,
    scene: HolidayScene,
    colors: AppColors,
    weeks: Int,
    modifier: Modifier,
    onClose: () -> Unit,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(scene.title), color = colors.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Rounded.Close, stringResource(R.string.common_close),
                Modifier.size(18.dp).clickable(role = Role.Button, onClick = onClose), tint = colors.subText,
            )
        }
        Spacer(Modifier.height(12.dp))
        HolidayPixelCanvas(scene, colors, weeks, Modifier.weight(1f).fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.holiday_paint_hint), color = colors.subText, fontSize = 10.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            HolidayPalette(vm, colors, scene, HolidayAnchor.BOARD)
        }
    }
}

/** Only the reverse side of the card animates. Local marks never enter activity data or the document. */
@Composable
internal fun HolidayPixelCanvas(scene: HolidayScene, colors: AppColors, columns: Int, modifier: Modifier) {
    val picture = remember(scene, columns) { HolidayPixels(scene.day, columns) }
    val marks = remember(picture) { mutableStateMapOf<Int, Int>() }
    var last by remember(picture) { mutableIntStateOf(-1) }
    var serial by remember(picture) { mutableIntStateOf(0) }
    var intro by remember(picture) { mutableFloatStateOf(0f) }
    var pulse by remember(picture) { mutableFloatStateOf(1f) }
    val speed = Motion.currentSpeed
    LaunchedEffect(picture, speed) {
        if (speed == UiAnimationSpeed.OFF) intro = 1f
        else animate(0f, 1f, animationSpec = Motion.exitTween(1550)) { p, _ ->
            intro = p
        }
    }
    LaunchedEffect(serial, speed) {
        if (serial == 0 || speed == UiAnimationSpeed.OFF) pulse = 1f
        else animate(0f, 1f, animationSpec = Motion.exitTween(640)) { p, _ ->
            pulse = p
        }
    }

    fun mark(cell: Int) {
        last = cell
        serial++
        if (marks.remove(cell) == null) {
            val color = 2 + (serial + cell) % 4
            marks[cell] = if (color == picture.inks[cell]) 2 + (color - 1) % 4 else color
        }
    }

    val hint = stringResource(R.string.holiday_paint_hint)
    val title = stringResource(scene.title)
    Canvas(
        modifier.semantics {
            contentDescription = title
            onClick(hint) {
                mark((last + 1) % picture.inks.size)
                true
            }
        }.pointerInput(picture) {
            detectTapGestures { point ->
                if (size.width > 0 && size.height > 0) {
                    picture.cellAt(point.x / size.width, point.y / size.height)?.let(::mark)
                }
            }
        },
    ) {
        val stepY = size.height / 7f
        val stepX = size.width / columns
        val side = minOf(stepX, stepY) * 0.81f
        val empty = colors.subText.copy(alpha = 0.14f)
        for (i in picture.inks.indices) {
            val x = i % columns
            val y = i / columns
            val cx = (x + 0.5f) * stepX
            val cy = (y + 0.5f) * stepY
            val delay = abs(2 * x + 1 - columns).toFloat() / columns * 0.55f + (6 - y) * 0.035f
            val reveal = ((intro - delay) * 5f).coerceIn(0f, 1f)
            val ink = marks[i] ?: picture.inks[i]
            val radius = abs(x - last % columns) + abs(y - last / columns)
            val wave = (1f - abs(radius - pulse * 7f) * 0.65f).coerceAtLeast(0f) * (1f - pulse)
            val edge = side * (1f + 0.16f * sin(reveal * PI.toFloat()) + 0.12f * wave)
            val color = if (ink < 0) empty else lerp(empty, scene.inks[ink], reveal)
            drawRoundRect(
                lerp(color, Color.White, wave * 0.64f),
                Offset(cx - edge / 2f, cy - edge / 2f), Size(edge, edge), CornerRadius(edge * 0.22f),
            )
        }
    }
}
