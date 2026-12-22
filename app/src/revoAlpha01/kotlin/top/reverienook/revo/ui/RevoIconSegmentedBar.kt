// SPDX-License-Identifier: GPL-3.0-or-later
package top.reverienook.revo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/** Maven alpha01 只提供分段栏插槽，手势、回弹、选中状态均由已发布的组件处理 */
@Composable
internal fun RevoIconSegmentedBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
    iconSize: Dp,
    icon: @Composable (Int, Color) -> Unit,
) {
    val colors = RevoTheme.colors
    RevoSegmentedBar(
        labels.size, selectedIndex, onSelect, modifier,
        pillColor = colors.accent.copy(alpha = 0.25f),
    ) { index, active ->
        Box(Modifier.size(iconSize).semantics { contentDescription = labels[index] }, Alignment.Center) {
            icon(index, if (active) colors.accent else colors.icon)
        }
    }
}
