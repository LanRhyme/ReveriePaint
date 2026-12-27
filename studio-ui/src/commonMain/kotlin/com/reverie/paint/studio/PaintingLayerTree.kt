// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

const val LAYER_TREE_INDENT_DP = 14

@Composable
fun PaintingLayerGuides(
    depth: Int, hasNextSibling: Boolean, openDepths: Set<Int>,
    isDropTargetParent: Boolean = false, accent: Color = RevoTheme.colors.accent,
    subText: Color = RevoTheme.colors.subText,
) {
    if (depth > 0) {
        val stepDp = LAYER_TREE_INDENT_DP.dp
        val treeWidth = (depth * LAYER_TREE_INDENT_DP).dp
        Canvas(
            modifier = Modifier
                .width(treeWidth)
                .fillMaxHeight(),
        ) {
            val step = stepDp.toPx()
            val lw = if (isDropTargetParent) 1.6f.dp.toPx() else 1.2f.dp.toPx()
            val midY = size.height / 2f
            val r = 4.dp.toPx()
            val guideColor = if (isDropTargetParent) accent.copy(alpha = 0.75f) else subText.copy(alpha = 0.35f)

            for (d in 1..depth) {
                val x = step * (d - 0.5f)
                if (d < depth) {
                    // Ancestor vertical line
                    if (openDepths.isEmpty() || d in openDepths) {
                        drawLine(
                            color = guideColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = lw,
                            cap = StrokeCap.Round,
                        )
                    }
                } else {
                    // Direct branch connector
                    val branchEndX = size.width
                    val path = Path().apply {
                        moveTo(x, 0f)
                        if (hasNextSibling) {
                            lineTo(x, size.height)
                            moveTo(x, midY)
                            lineTo(branchEndX, midY)
                        } else {
                            lineTo(x, midY - r)
                            quadraticTo(x, midY, x + r, midY)
                            lineTo(branchEndX, midY)
                        }
                    }
                    drawPath(
                        path = path,
                        color = guideColor,
                        style = Stroke(
                            width = lw,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
fun PaintingGroupThumbnail(
    icon: Painter = painterResource(Res.drawable.ic_folder),
    label: String = stringResource(Res.string.layer_add_group),
    accent: Color = RevoTheme.colors.accent,
) {
    Box(
        Modifier.fillMaxSize().background(accent.copy(alpha = .12f)), contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = accent, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun PaintingGroupChevron(
    collapsed: Boolean, onToggleCollapse: () -> Unit,
    tint: Color = RevoTheme.colors.subText,
) {
    val rotation by animateFloatAsState(if (collapsed) 0f else 90f, tween(180), label = "chevronRot")
    Box(
        Modifier.size(20.dp).clip(RoundedCornerShape(RevoTheme.corners.xs))
            .clickable(interactionSource = null, indication = null, onClick = onToggleCollapse),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(Res.drawable.ic_chevron),
            stringResource(if (collapsed) Res.string.layer_expand else Res.string.layer_collapse),
            tint = tint,
            modifier = Modifier.size(13.dp).rotate(rotation),
        )
    }
}
