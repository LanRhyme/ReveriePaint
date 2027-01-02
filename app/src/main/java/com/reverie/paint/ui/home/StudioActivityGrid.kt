// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Theme

/** 整张热力图共用一个绘制节点，日期格没有单独的点击行为，避免为每格创建裁剪图层。 */
@Composable
internal fun StudioActivityGrid(
    weeks: List<List<String>>,
    stats: CreationStatsSummary,
    colors: AppColors,
    cell: Dp,
    gap: Dp,
) {
    if (weeks.isEmpty()) return
    val density = LocalDensity.current
    // 与星期标签列和原 Row/Column 一样，分别取整后相加，避免非整数密度下的累计误差。
    val edge = with(density) { cell.roundToPx() }
    val pitch = edge + with(density) { gap.roundToPx() }
    val width = with(density) { (edge + weeks.lastIndex * pitch).toDp() }
    val height = with(density) { (edge + 6 * pitch).toDp() }
    val radius = Theme.corner(2.5.dp)
    Canvas(Modifier.size(width, height)) {
        val cellSize = Size(edge.toFloat(), edge.toFloat())
        val corner = CornerRadius(radius.toPx().coerceAtMost(edge / 2f))
        for (weekIndex in weeks.indices) {
            val week = weeks[weekIndex]
            val x = weekIndex * pitch
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - edge - x else x.toFloat()
            for (day in week.indices) {
                val color = when (stats.dailyActivities[week[day]]?.level) {
                    1 -> colors.accent.copy(alpha = 0.28f)
                    2 -> colors.accent.copy(alpha = 0.52f)
                    3 -> colors.accent.copy(alpha = 0.78f)
                    4 -> colors.accent
                    else -> colors.subText.copy(alpha = 0.14f)
                }
                drawRoundRect(color, Offset(left, (day * pitch).toFloat()), cellSize, corner)
            }
        }
    }
}
