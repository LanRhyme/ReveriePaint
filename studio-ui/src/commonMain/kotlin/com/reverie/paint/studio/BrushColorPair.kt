// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoFlightHost

/** Assign two persistent identities. Sampling changes a color in place and swapping moves both. */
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

/** Keep input bounds fixed on the parent even while the two swatches are crossing. */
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
    // An abandoned composition must not be the source of the next swap.
    SideEffect { slots.commit(foreground, background, frontKey) }
    RevoFlightHost(modifier) {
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
