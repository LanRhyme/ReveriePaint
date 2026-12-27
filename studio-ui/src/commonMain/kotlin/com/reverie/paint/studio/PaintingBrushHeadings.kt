// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Keep navigation and actions reachable even with unusually long preset names. */
@Composable
fun PaintingBrushHeading(
    title: String,
    name: String,
    back: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(colors.panel).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoIconButton(back, onBack, size = 34.dp) { _, size ->
            Icon(painterResource(Res.drawable.ic_arrow_left), null, Modifier.size(size), colors.text)
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                name,
                modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(colors.panelHi).padding(horizontal = 8.dp, vertical = 3.dp),
                color = colors.subText, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        actions()
    }
    Box(Modifier.fillMaxWidth().height(0.8.dp).background(colors.text.copy(alpha = 0.06f)))
}

@Composable
fun PaintingBrushLibraryHeader(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun RowScope.PaintingBrushCategoryHeading(title: String, actions: @Composable RowScope.() -> Unit) {
    Text(
        title, color = RevoTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
    )
    Spacer(Modifier.width(8.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = actions,
    )
}
