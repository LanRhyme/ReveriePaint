// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.applyTool
import com.reverie.paint.model.Tool
import com.reverie.paint.model.VectorInkMode
import com.reverie.paint.ui.components.LiquidSegmentedBar
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState

@Composable
internal fun VectorInkPanel(vm: PaintViewModel, erasing: Boolean, hazeState: HazeState?) {
    var expanded by remember(vm.currentLayerIndex) { mutableStateOf(true) }
    val mode = if (erasing) VectorInkMode.TRIM else vm.vectorInkMode
    val colors = Theme.current
    ToolFloatPanel(vm = vm, hazeState = hazeState) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (expanded) {
                Column(
                    modifier = Modifier.widthIn(max = 360.dp).weight(1f, fill = false),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LiquidSegmentedBar(
                        count = VectorInkMode.entries.size,
                        selectedIndex = mode.ordinal,
                        onSelect = {
                            vm.vectorInkMode = VectorInkMode.entries[it]
                            if (erasing) vm.applyTool(Tool.BRUSH.id)
                        },
                        modifier = Modifier.fillMaxWidth().height(36.dp),
                    ) { i, selected ->
                        val label = when (VectorInkMode.entries[i]) {
                            VectorInkMode.DRAW -> R.string.vector_ink_draw
                            VectorInkMode.TRIM -> R.string.vector_ink_trim
                            VectorInkMode.JOIN -> R.string.vector_ink_join
                            VectorInkMode.WIDEN -> R.string.vector_ink_widen
                            VectorInkMode.NARROW -> R.string.vector_ink_narrow
                        }
                        Text(
                            stringResource(label),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (selected) colors.onAccent else colors.text,
                        )
                    }
                    val hint = when (mode) {
                        VectorInkMode.DRAW -> R.string.vector_ink_draw_hint
                        VectorInkMode.TRIM -> R.string.vector_ink_trim_hint
                        VectorInkMode.JOIN -> R.string.vector_ink_join_hint
                        VectorInkMode.WIDEN, VectorInkMode.NARROW -> R.string.vector_ink_width_hint
                    }
                    Text(stringResource(hint), fontSize = 11.sp, color = colors.subText)
                }
            }
            ReIconButton(
                icon = if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_shape_bezier,
                desc = stringResource(if (expanded) R.string.collapse else R.string.layer_type_vector),
                onTap = { expanded = !expanded },
            )
        }
    }
}
