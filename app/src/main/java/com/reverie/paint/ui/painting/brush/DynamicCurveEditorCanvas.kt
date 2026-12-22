// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import top.reverienook.revo.ui.RevoCurveEditor

/** 保持与试笔条及 Krita 笔刷配置相同的自然三次样条。 */
@Composable
internal fun DynamicCurveEditorCanvas(
    config: DynamicOptionConfig,
    onPointsChanged: (List<CurvePoint>) -> Unit,
    modifier: Modifier = Modifier,
) {
    RevoCurveEditor(
        points = config.points.map { Offset(it.x, it.y) },
        onPointsChange = { points -> onPointsChanged(points.map { CurvePoint.of(it.x, it.y) }) },
        modifier = modifier,
        maxPoints = 6,
        evaluate = config::evaluate,
    )
}
