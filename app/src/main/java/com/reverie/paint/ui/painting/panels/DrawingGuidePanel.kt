// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.toggleDrawingGuideLines
import com.reverie.paint.model.FisheyeGuideGeometry
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.studio.PaintingGuideContent
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState

@Composable
fun DrawingGuidePanel(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    hazeState: HazeState? = null,
) {
    val panelShape = Theme.cornerShape(16.dp)
    Box(
        modifier = modifier
            .width(328.dp)
            // 前缓冲 setZOrderOnTop: 必须登记槽位, 贴墨时 clipOutUi 挖孔露出本面板, 否则按住会盖住辅助设置窗。
            .reportUiSlot(vm, UiPanelSlot.DRAWING_GUIDE_PANEL)
            .clip(panelShape)
            .evadablePanelSurface(
                vm = vm,
                slot = UiPanelSlot.DRAWING_GUIDE_PANEL,
                shape = panelShape,
                baseOpacity = vm.popupPanelOpacity,
                hazeState = hazeState,
            )
            .evadablePanelContent(vm, UiPanelSlot.DRAWING_GUIDE_PANEL)
            .padding(14.dp),
    ) {
        PaintingGuideContent(
            vm.drawingGuide, vm.docWidth, vm.docHeight, vm.drawingGuideLinesVisible,
            onGuide = { vm.drawingGuide = it }, onToggleLines = { vm.toggleDrawingGuideLines() },
            onDismiss = onDismiss, space3d = true, curveCount = FisheyeGuideGeometry::normalizeCurveCount,
        ) { QuickShapeTabContent(vm) }
    }
}
