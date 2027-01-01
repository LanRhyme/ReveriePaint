// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import top.reverienook.revo.ui.RevoFlightHost

/** 只有两个颜色真正互换才移动。连续取色只改色值，不为每种颜色新建飞行图层。 */
internal class BrushColorSlots(private var front: Color, private var back: Color) {
    private var key = false

    fun frontKey(foreground: Color, background: Color): Boolean =
        if (foreground != background && foreground == back && background == front) !key else key

    fun commit(foreground: Color, background: Color, frontKey: Boolean) {
        front = foreground
        back = background
        key = frontKey
    }
}

/** 父级保留固定的点击和拖放区域。前景总在起始侧上方，两块颜色都使用真实笔色。 */
@Composable
internal fun BrushColorPair(
    foreground: Color,
    background: Color,
    swatchSize: Dp,
    shape: Shape,
    modifier: Modifier,
    frontBorder: BorderStroke? = null,
    backBorder: BorderStroke? = frontBorder,
) {
    val slots = remember { BrushColorSlots(foreground, background) }
    val frontKey = slots.frontKey(foreground, background)
    // 只有成功提交的画面才能成为下一次交换的起点。
    SideEffect { slots.commit(foreground, background, frontKey) }
    val label = stringResource(R.string.quick_color_swap)
    RevoFlightHost(modifier.semantics { contentDescription = label }) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .flightItem(key = !frontKey, slot = false, durationMillis = 300, arcHeight = 4.dp)
                    .size(swatchSize)
                    .background(background, shape)
                    .then(if (backBorder == null) Modifier else Modifier.border(backBorder, shape)),
            )
            Box(
                Modifier.align(Alignment.TopStart)
                    .flightItem(key = frontKey, slot = true, durationMillis = 300, arcHeight = 4.dp)
                    .size(swatchSize)
                    .background(foreground, shape)
                    .then(if (frontBorder == null) Modifier else Modifier.border(frontBorder, shape)),
            )
        }
    }
}
