// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Both hosts use the same tabs. The floating Android window supplies a separate resize handle. */
@Composable
fun PaintingReferenceTabs(
    activeTab: Int,
    onTabSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    background: Color = RevoTheme.colors.panel,
    accent: Color = RevoTheme.colors.accent,
    subText: Color = RevoTheme.colors.subText,
    shape: Shape = RevoSmoothCornerShape(6.dp * RevoTheme.corners.scale),
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().height(36.dp).background(background.copy(alpha = .92f))
            .padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val compact = maxWidth < 158.dp

            @Composable
            fun Tab(index: Int, icon: DrawableResource, label: StringResource) {
                val selected = activeTab == index
                val tint = if (selected) accent else subText
                val title = stringResource(label)
                Row(
                    Modifier.clip(shape).selectable(selected, role = Role.Tab) { onTabSelect(index) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(icon), if (compact) title else null, Modifier.size(15.dp), tint)
                    if (!compact) Text(
                        title, color = tint, fontSize = 12.sp, maxLines = 1,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
            Row(
                Modifier.selectableGroup().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tab(0, Res.drawable.ic_image, Res.string.reference_tab_image)
                Tab(1, Res.drawable.ic_rect, Res.string.reference_tab_canvas)
            }
        }
        trailing()
    }
}
