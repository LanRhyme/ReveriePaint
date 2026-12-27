// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.selection_active_hint
import com.reverie.paint.studio.resources.selection_cancel
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** Keep the centered HUD clear of any stacked top rails, including their user scale. */
fun FloatingUiConfig.toolPanelTopPadding(floating: Boolean = enabled): Dp {
    if (!floating) return 56.dp
    val bars = listOf(topBarPosition, toolRailPosition, sliderRailPosition).count {
        it.edge == PanelEdge.TOP && it.alignment == PanelAlignment.CENTER
    }
    if (bars == 0) return 56.dp
    return marginDp.dp + (36 + 48 * (bars - 1)).dp * effectiveScale + 20.dp
}

@Composable
fun PaintingSelectionPill(onDeselect: () -> Unit, modifier: Modifier = Modifier) {
    val colors = RevoTheme.colors
    Row(
        modifier.clip(CircleShape).background(colors.panelHi).glassBorder(CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(colors.accent))
        Text(
            stringResource(Res.string.selection_active_hint),
            color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        )
        Text(
            stringResource(Res.string.selection_cancel),
            Modifier.clip(RoundedCornerShape(RevoTheme.corners.xs)).background(colors.panel)
                .clickable(onClick = onDeselect).padding(horizontal = 8.dp, vertical = 3.dp),
            color = colors.subText, fontSize = 10.sp,
        )
    }
}
