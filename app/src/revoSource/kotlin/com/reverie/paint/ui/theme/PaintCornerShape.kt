/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.theme

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoSmoothCornerShape

internal fun PaintCornerShape(radius: Dp): Shape = RevoSmoothCornerShape(radius)

internal fun PaintCornerShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
): Shape = RevoSmoothCornerShape(topStart, topEnd, bottomEnd, bottomStart)
