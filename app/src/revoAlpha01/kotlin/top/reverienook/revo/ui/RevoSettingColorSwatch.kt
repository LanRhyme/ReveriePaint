// SPDX-License-Identifier: GPL-3.0-or-later
package top.reverienook.revo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.ui.theme.optimalTextColor

/** Maven alpha01 过渡实现，沿用主题页原有图标，源码联调时由 RevoUI 提供 */
@Composable
internal fun RevoSettingColorSwatch(
    color: Color,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    custom: Boolean = false,
) {
    val colors = RevoTheme.colors
    val fill = if (custom && !selected) colors.panelHi else color
    val action = if (custom) {
        Modifier.semantics { this.selected = selected }.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
    }
    Box(
        modifier.size(38.dp)
            .semantics { contentDescription = description }
            .clip(CircleShape).background(fill)
            .then(if (selected) Modifier.border(2.5.dp, colors.accent, CircleShape) else Modifier)
            .then(action),
        contentAlignment = Alignment.Center,
    ) {
        if (selected || custom) {
            Icon(
                painterResource(if (selected) R.drawable.ic_check else R.drawable.ic_plus),
                contentDescription = null,
                modifier = Modifier.size(if (custom) 18.dp else 16.dp),
                tint = if (selected) fill.optimalTextColor() else colors.icon,
            )
        }
    }
}
