// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val wheelShapes = listOf("SQUARE", "TRIANGLE", "CIRCLE")

@Composable
fun BoxScope.PaintingWheelOptions(
    shape: String, effectiveColorModel: String, onShape: (String) -> Unit, onModel: (String) -> Unit,
) {
    val theme = RevoTheme.colors
    val isHsvFixed = shape != "SQUARE"
    var showShapePopup by remember { mutableStateOf(false) }
    var showModelPopup by remember { mutableStateOf(false) }
    val shapeMenu = stringResource(Res.string.wheel_inner_shape)
    Box(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 6.dp, bottom = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
                .clip(CircleShape)
                .semantics { contentDescription = shapeMenu }
                .clickable { showShapePopup = !showShapePopup },
            contentAlignment = Alignment.Center
        ) {
            // U+22EF is missing in some system fonts. Preserve the original 16 sp mark and 36 dp hit area.
            Canvas(Modifier.size(16.dp)) {
                val unit = 1.sp.toPx()
                for (index in -1..1) {
                    drawCircle(theme.text, unit, center + Offset(3f * unit * index, 0f))
                }
            }
        }

        RevoDropdownMenu(
            expanded = showShapePopup,
            onDismissRequest = { showShapePopup = false },
            minWidth = 0.dp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (option in wheelShapes) {
                    val active = shape == option
                    val label = stringResource(when (option) {
                        "SQUARE" -> Res.string.style_color_square
                        "TRIANGLE" -> Res.string.wheel_triangle
                        else -> Res.string.tip_circle
                    })
                    val tint = if (active) theme.onAccent else theme.icon
                    Box(
                        modifier = Modifier.size(36.dp, 32.dp)
                            .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                            .background(if (active) theme.accent else Color.Transparent)
                            .semantics {
                                contentDescription = label
                                selected = active
                            }
                            .clickable {
                                onShape(option)
                                if (option != "SQUARE") onModel("hsv")
                                showShapePopup = false
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (option) {
                            "TRIANGLE" -> Canvas(Modifier.size(11.dp)) {
                                val path = Path().apply {
                                    moveTo(0f, 0f)
                                    lineTo(size.width, size.height / 2f)
                                    lineTo(0f, size.height)
                                    close()
                                }
                                drawPath(path, color = tint)
                            }
                            "CIRCLE" -> Box(Modifier.size(11.dp).background(tint, CircleShape))
                            else -> Box(Modifier.size(11.dp).background(tint))
                        }
                    }
                }
            }
        }
    }

    // [Color Model Switcher Button] at bottom-right corner
    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 6.dp, bottom = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                .clickable(enabled = !isHsvFixed) { showModelPopup = !showModelPopup }
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            val modelLabel = if (isHsvFixed) "HSV" else when (effectiveColorModel) {
                "v-hsv" -> "v-HSV"
                "hsl" -> "HSL"
                "hsy" -> "HSY'"
                else -> "HSV"
            }
            Text(
                text = modelLabel,
                color = if (isHsvFixed) theme.subText.copy(alpha = 0.4f) else theme.subText,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (!isHsvFixed) {
            RevoDropdownMenu(
                expanded = showModelPopup,
                onDismissRequest = { showModelPopup = false },
                minWidth = 0.dp,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val models = listOf(
                        "hsv" to "HSV",
                        "v-hsv" to "v-HSV",
                        "hsl" to "HSL",
                        "hsy" to "HSY'"
                    )
                    for ((key, label) in models) {
                        val isSel = effectiveColorModel == key
                        Box(
                            modifier = Modifier
                                .height(30.dp)
                                .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                                .background(if (isSel) theme.accent else Color.Transparent)
                                .clickable {
                                    onModel(key)
                                    showModelPopup = false
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (isSel) theme.onAccent else theme.subText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}
