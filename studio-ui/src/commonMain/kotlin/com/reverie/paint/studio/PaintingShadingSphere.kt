// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.SphereShading
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.*
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun PaintingHarmonyTabs(wheel: String, sphere: String, shading: Boolean, select: (Boolean) -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi).padding(2.dp),
    ) {
        for (index in 0..1) {
            val active = (index == 1) == shading
            Box(
                Modifier.weight(1f).height(24.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(if (active) colors.accent else Color.Transparent)
                    .semantics { selected = active }.clickable { select(index == 1) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (index == 0) wheel else sphere, color = if (active) colors.onAccent else colors.subText,
                    fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
fun PaintingSaveColors(label: String, iconOnly: Boolean = false, enabled: Boolean = true, save: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).background(colors.panelHi)
            .clickable(enabled = enabled, onClick = save)
            .padding(horizontal = if (iconOnly) 6.dp else 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(Res.drawable.ic_bookmark_plus), if (iconOnly) label else null,
            Modifier.size(if (iconOnly) 14.dp else 13.dp), if (enabled) colors.accent else colors.subText,
        )
        if (!iconOnly) Text(
            label, color = if (enabled) colors.text else colors.subText,
            fontSize = 11.sp, fontWeight = FontWeight.Medium,
        )
    }
}

enum class LightingPin { Shadow, Base, Light }

@Composable
fun PaintingShadingSphere(
    baseHex: String,
    updateBase: () -> Unit,
    onColorSelected: (String) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
    label: @Composable (LightingPin) -> String,
    save: @Composable (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    sphere: Modifier = Modifier.height(200.dp),
    onReset: () -> Unit = {},
    editor: @Composable (
        title: String, color: String, dismiss: () -> Unit, set: (String) -> Unit, reset: () -> Unit,
    ) -> Unit,
) {
    // Keep the base independent from the sampled foreground so drags never recolor the sphere.
    val (autoLight, autoShadow) = remember(baseHex) {
        val (light, shadow) = SphereShading.computeAutoLightingColors(SphereShading.parseHexToArgb(baseHex))
        Color(light).paletteHex() to Color(shadow).paletteHex()
    }
    var shadowOverride by remember { mutableStateOf<String?>(null) }
    var lightOverride by remember { mutableStateOf<String?>(null) }
    val shadow = shadowOverride ?: autoShadow
    val light = lightOverride ?: autoLight
    var softness by remember { mutableFloatStateOf(.5f) }
    var editing by remember { mutableStateOf<LightingPin?>(null) }

    fun setOverride(pin: LightingPin, value: String?) {
        if (pin == LightingPin.Shadow) shadowOverride = value else lightOverride = value
        if (value == null) onReset()
        editing = null
    }
    Column(
        modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SpherePicker(
            baseHex, shadow, light, softness, onColorSelected, onInteractionStart, onInteractionEnd,
            sphere.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ColorPinItem(
                Res.drawable.ic_moon, label(LightingPin.Shadow), shadow, shadowOverride != null,
                { editing = LightingPin.Shadow }, { setOverride(LightingPin.Shadow, null) },
            )
            ColorPinItem(Res.drawable.ic_droplet, label(LightingPin.Base), baseHex, false, updateBase, updateBase)
            ColorPinItem(
                Res.drawable.ic_sun, label(LightingPin.Light), light, lightOverride != null,
                { editing = LightingPin.Light }, { setOverride(LightingPin.Light, null) },
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MinimalSoftnessSlider(
                softness, { softness = it }, onInteractionStart, onInteractionEnd, Modifier.weight(1f),
            )
            save(listOf(shadow, baseHex, light))
        }
    }
    editing?.let { pin ->
        editor(
            label(pin), if (pin == LightingPin.Shadow) shadow else light, { editing = null },
            { setOverride(pin, it) }, { setOverride(pin, null) },
        )
    }
}

@Composable
private fun SpherePicker(
    base: String, shadow: String, light: String, softness: Float,
    select: (String) -> Unit, start: () -> Unit, end: () -> Unit, modifier: Modifier,
) {
    val bitmap = remember(base, shadow, light, softness) { renderSphereBitmap(base, shadow, light, softness) }
    val onColor by rememberUpdatedState(select)
    val onStart by rememberUpdatedState(start)
    val onEnd by rememberUpdatedState(end)
    var cursor by remember { mutableStateOf(Offset.Zero) }
    Canvas(modifier.pointerInput(base, shadow, light, softness) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val radius = min(size.width, size.height) / 2f - 4.dp.toPx()
            if (radius <= 0f) return@awaitEachGesture
            down.consume()
            val center = Offset(size.width / 2f, size.height / 2f)
            fun sample(position: Offset) {
                val point = (position - center) / radius
                val distance = point.getDistance()
                cursor = if (distance > .98f) point * (.98f / distance) else point
                onColor("#" + SphereShading.calculateSphereColorHex(cursor.x, cursor.y, base, shadow, light, softness))
            }
            onStart()
            try {
                sample(down.position)
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    change.consume()
                    sample(change.position)
                }
            } finally {
                onEnd()
            }
        }
    }) {
        val radius = size.minDimension / 2f - 4.dp.toPx()
        if (radius < 1f) return@Canvas
        val side = (radius * 2f).roundToInt()
        drawImage(
            image = bitmap, dstSize = IntSize(side, side),
            dstOffset = IntOffset((center.x - radius).roundToInt(), (center.y - radius).roundToInt()),
        )
        val point = center + cursor * radius
        drawCircle(Color.Black.copy(alpha = .3f), 13.dp.toPx(), point, style = Stroke(1.2.dp.toPx()))
        drawCircle(Color.White.copy(alpha = .9f), 12.dp.toPx(), point, style = Stroke(1.2.dp.toPx()))
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ColorPinItem(
    iconRes: DrawableResource,
    label: String,
    hexColor: String,
    isOverridden: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val chipColor = remember(hexColor) {
        try {
            Color(SphereShading.parseHexToArgb(hexColor))
        } catch (_: Exception) {
            Color.Gray
        }
    }

    Row(
        modifier = Modifier
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = RevoTheme.colors.subText,
            modifier = Modifier.size(16.dp)
        )

        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(chipColor)
                .border(
                    width = if (isOverridden) 1.5.dp else 0.8.dp,
                    color = if (isOverridden) RevoTheme.colors.accent else Color.White.copy(alpha = 0.4f),
                    shape = CircleShape
                )
        )
    }
}

@Composable
private fun MinimalSoftnessSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = RevoTheme.colors.hairline
    val start by rememberUpdatedState(onInteractionStart)
    val end by rememberUpdatedState(onInteractionEnd)
    Box(
        modifier = modifier
            .height(28.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown().also { it.consume() }
                    if (size.width <= 0) return@awaitEachGesture
                    start()
                    val updateFraction = { pos: Offset ->
                        val f = (pos.x / size.width).coerceIn(0.05f, 0.95f)
                        onValueChange(f)
                    }
                    try {
                        updateFraction(down.position)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            updateFraction(change.position)
                        }
                    } finally {
                        end()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(28.dp)) {
            val h = 2.dp.toPx()
            val y = size.height / 2f
            val thumbR = min(7.dp.toPx(), size.width / 2f)
            val thumbX = (value * size.width).coerceIn(thumbR, size.width - thumbR)

            // Minimal track matching reference image
            drawLine(
                color = track,
                start = Offset(thumbR, y),
                end = Offset(size.width - thumbR, y),
                strokeWidth = h,
                cap = StrokeCap.Round
            )

            // Thumb shadow
            drawCircle(
                color = Color.Black.copy(alpha = 0.25f),
                radius = thumbR + 1.dp.toPx(),
                center = Offset(thumbX, y + 1.dp.toPx())
            )

            // Thumb body
            drawCircle(
                color = Color.White,
                radius = thumbR,
                center = Offset(thumbX, y)
            )
        }
    }
}
