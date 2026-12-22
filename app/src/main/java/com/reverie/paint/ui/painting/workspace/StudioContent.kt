// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import com.reverie.paint.core.*
import com.reverie.paint.model.Tool
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.ui.painting.MixingPaletteWindow
import com.reverie.paint.ui.painting.ReferenceWindow
import com.reverie.paint.ui.painting.plugin.PluginWindow
import com.reverie.paint.ui.painting.quickaction.QuickActionWindow
import com.reverie.paint.ui.painting.quickbrush.QuickBrushWindow
import com.reverie.paint.ui.painting.quickcolor.QuickColorWindow
import com.reverie.paint.ui.painting.quicklayer.QuickLayerWindow
import com.reverie.paint.ui.painting.quickoklch.QuickOklchWindow
import dev.chrisbanes.haze.HazeState
import com.reverie.paint.ui.painting.TopBar
import com.reverie.paint.ui.painting.animation.AnimationTimelinePanel
import com.reverie.paint.ui.painting.brush.BrushPanel
import com.reverie.paint.ui.painting.layers.FilterSession
import com.reverie.paint.ui.painting.layers.LayerPanel
import com.reverie.paint.ui.painting.panels.ColorPanel
import com.reverie.paint.ui.painting.panels.SlidersPanelContent
import com.reverie.paint.ui.painting.panels.ToolButtonsContent

@Composable
internal fun StudioContent(
    vm: PaintViewModel,
    item: DockItem,
    vertical: Boolean,
    lanes: Int,
    tool: Tool,
    onTool: (Tool) -> Unit,
    moreToolsOpen: Boolean,
    toggleMore: () -> Unit,
    canvasScale: () -> Float,
    settings: () -> Unit,
    exit: () -> Unit,
    layerList: LazyListState,
    haze: HazeState,
    layerDetails: (Long) -> Unit,
    startFilter: (FilterSession) -> Unit,
    startColor: (Offset) -> Unit,
    moveColor: (Offset) -> Unit,
    endColor: (Offset) -> Unit,
    cancelColor: () -> Unit,
) {
    fun focus(target: DockItem) = vm.setStudioWorkspace(vm.studioLayout.focus(target))
    when (item) {
        DockItem.TOP -> TopBar(
            modifier = Modifier.fillMaxSize(),
            vm = vm,
            isVertical = vertical,
            isFloating = true,
            embedded = true,
            onBack = exit,
            onRotateCw = {}, onRotateCcw = {}, onZoomIn = {}, onZoomOut = {},
            onLayers = { focus(DockItem.LAYERS) },
            onSettings = settings,
        )
        DockItem.TOOLS -> ToolButtonsContent(
            modifier = Modifier.fillMaxSize(),
            vm = vm,
            shape = RectangleShape,
            tool = tool,
            onTool = onTool,
            lanes = lanes,
            moreToolsOpen = moreToolsOpen,
            onToggleMoreTools = toggleMore,
            onOpenBrush = { focus(DockItem.BRUSH) },
            isHorizontal = !vertical,
            embedded = true,
        )
        DockItem.SLIDERS -> SlidersPanelContent(
            modifier = Modifier.fillMaxSize(),
            shape = RectangleShape,
            vm = vm,
            embedded = true,
            lanes = lanes,
            brushSize = vm.brushSize,
            canvasScale = canvasScale,
            onBrushSize = { size, commit -> vm.updateBrushSize(size, commit) },
            brushOpacity = vm.brushOpacity,
            onOpacity = { value, commit ->
                vm.updateBrushOpacity(value, commit)
                if (commit) vm.releaseCanvasCirclePreview()
                else vm.triggerCanvasCirclePreview(PaintViewModel.CanvasCirclePreviewKind.BRUSH_OPACITY, pinned = true)
            },
            brushColor = vm.brushColor,
            onOpenColor = { focus(DockItem.COLOR) },
            onColorDropStart = startColor, onColorDropMove = moveColor,
            onColorDropEnd = endColor, onColorDropCancel = cancelColor,
            isHorizontal = !vertical,
        )
        DockItem.TIMELINE -> if (vm.anim.enabled) AnimationTimelinePanel(vm, embedded = true)
        DockItem.BRUSH -> BrushPanel(vm, onClose = {}, embedded = true)
        DockItem.LAYERS -> LayerPanel(
            vm, onClose = {}, embedded = true, listState = layerList, onStartFilterSession = startFilter,
        )
        DockItem.COLOR -> ColorPanel(
            vm, onClose = {}, embedded = true,
            onColorDropStart = startColor, onColorDropMove = moveColor,
            onColorDropEnd = endColor, onColorDropCancel = cancelColor,
        )
        DockItem.REFERENCE -> ReferenceWindow(vm, onClose = {}, embedded = true)
        DockItem.MIXING -> MixingPaletteWindow(vm, haze, embedded = true)
        DockItem.QUICK_ACTION -> QuickActionWindow(vm, onClose = {}, embedded = true)
        DockItem.QUICK_BRUSH -> QuickBrushWindow(vm, onClose = {}, embedded = true)
        DockItem.QUICK_COLOR -> QuickColorWindow(vm, onClose = {}, embedded = true)
        DockItem.QUICK_OKLCH -> QuickOklchWindow(vm, onClose = {}, embedded = true)
        DockItem.PLUGINS -> PluginWindow(vm, onClose = {}, embedded = true)
        DockItem.QUICK_LAYER -> QuickLayerWindow(
            vm, onClose = {}, embedded = true,
            onOpenFullLayerPanel = { focus(DockItem.LAYERS) },
            onOpenLayerDetails = layerDetails,
        )
        DockItem.CANVAS -> Unit // Supplied by the stable CanvasView in the root Box.
    }
}
