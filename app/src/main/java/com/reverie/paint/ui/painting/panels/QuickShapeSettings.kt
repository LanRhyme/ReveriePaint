// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.reverie.paint.core.*
import com.reverie.paint.studio.PaintingQuickShapeSettings
import com.reverie.paint.studio.QuickShapeOptions

@Composable
fun QuickShapeTabContent(vm: PaintViewModel, modifier: Modifier = Modifier) {
    val options = QuickShapeOptions(
        enabled = vm.quickShapeEnabled,
        delayMs = vm.quickShapeHoldDelayMs,
        quadrilaterals = vm.quickShapeQuadrilateralEnabled,
        curves = vm.quickShapeCurveEnabled,
        arcs = vm.quickShapeArcEnabled,
        relaxed = vm.quickShapeRelaxedEnabled,
        snap = vm.quickShapeAngleSnapEnabled,
        perPointPressure = vm.quickShapePerPointPressureEnabled,
        boxHandles = vm.quickShapeBoxHandlesEnabled,
        contour = vm.quickShapeContourEnabled,
    )
    PaintingQuickShapeSettings(options, modifier, useShift = false) { next ->
        if (options.enabled != next.enabled) vm.updateQuickShapeEnabled(next.enabled)
        if (options.delayMs != next.delayMs) vm.updateQuickShapeHoldDelayMs(next.delayMs)
        if (options.quadrilaterals != next.quadrilaterals) vm.updateQuickShapeQuadrilateralEnabled(next.quadrilaterals)
        if (options.curves != next.curves) vm.updateQuickShapeCurveEnabled(next.curves)
        if (options.arcs != next.arcs) vm.updateQuickShapeArcEnabled(next.arcs)
        if (options.relaxed != next.relaxed) vm.updateQuickShapeRelaxedEnabled(next.relaxed)
        if (options.snap != next.snap) vm.updateQuickShapeAngleSnapEnabled(next.snap)
        if (options.perPointPressure != next.perPointPressure) {
            vm.updateQuickShapePerPointPressureEnabled(next.perPointPressure)
        }
        if (options.boxHandles != next.boxHandles) vm.updateQuickShapeBoxHandlesEnabled(next.boxHandles)
        if (options.contour != next.contour) vm.updateQuickShapeContourEnabled(next.contour)
    }
}

/**
 * 兼容旧抽屉组件调用点
 */
@Composable
fun QuickShapeCollapsibleDrawer(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    QuickShapeTabContent(vm = vm, modifier = modifier)
}

/**
 * 兼容旧行组件调用点
 */
@Composable
internal fun QuickShapeSettingRow(vm: PaintViewModel) {
    QuickShapeCollapsibleDrawer(vm)
}
