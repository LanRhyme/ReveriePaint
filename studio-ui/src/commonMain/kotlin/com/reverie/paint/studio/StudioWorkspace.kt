// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.round
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.FloatingRailSlots
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.studio.resources.*
import dev.chrisbanes.haze.hazeSource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSnackbarHost
import top.reverienook.revo.ui.RevoSnackbarHostState
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

@Composable
fun StudioWorkspace(
    state: StudioState,
    title: String,
    logo: Painter,
    input: CanvasInput,
    tiles: TileRenderer,
    onCommand: (Command) -> Unit,
    onLayerEdit: (LayerEdit) -> Unit,
    modifier: Modifier = Modifier,
    cursors: DockCursors = DockCursors(),
    onLasso: ((IntArray, StudioDocument) -> Unit)? = null,
    onSavedSelection: ((SavedSelectionEdit) -> Unit)? = null,
    onSelectionModifiers: ((SelectionOptions) -> Unit)? = null,
    canvasOverlay: (@Composable (Modifier) -> Unit)? = null,
    edit: StudioCanvasEdit? = null,
    onFrameDisplay: (FrameDisplay) -> Unit = { state.flipbook.display = it.normalized(state.document) },
    onGestureCommand: (Command) -> Unit = onCommand,
) {
    TrackDeletionDialog(state)
    VectorRasterizationDialog(state, onLayerEdit)
    val panels = state.appearance.panels
    val base = LocalDensity.current
    val scaled = remember(base, panels.scale) { Density(base.density * panels.scale, base.fontScale) }
    val labels = studioPanelLabels()
    // Keep the library over the workspace. Once a filter is chosen, PaintingPage gives the HUD
    // the entire canvas, including when a different tab currently covers the studio viewport.
    val adjusting = edit is StudioCanvasFilter && edit.plan != null
    var fromFilter by remember(state, state.style.mode, state.homeEntry) {
        mutableStateOf<FilterLayerReturn?>(null)
    }
    if (fromFilter != null && (edit != null || !state.studio && !state.panelVisible(DockItem.LAYERS))) {
        SideEffect { fromFilter = null }
    }
    // Transform handles follow the docked canvas. Expose it while the modal blocks tab switches
    // and moving floating panels, without persisting a different tab or window order.
    val transforming = state.studio && edit is StudioCanvasTransform
    val workspace = state.workspace
    val displayed = remember(workspace, transforming) {
        if (transforming) workspace.focus(DockItem.CANVAS) else workspace
    }
    val zen = state.zenMode
    val status = !zen && !adjusting && (state.style.status || state.studio && !state.workspace.visible(DockItem.TOP))
    val layout: (Workspace) -> Unit = { if (!transforming) state.workspace = it }
    val tool = state.tool
    val vectorPanel = !zen && state.showVectorInkPanel
    val hasFloatPanel = edit != null || !state.quickShape.active && (
        tool.selects || tool.gradient || tool == StudioTool.Fill || tool == StudioTool.EncloseFill ||
            tool == StudioTool.Picker || tool == StudioTool.Measure || tool.shapeType != null ||
            state.typography.active || vectorPanel
        )
    val solo = state.flipbook.display.solo != null
    val glass = if (hasFloatPanel || solo) rememberToolPanelGlass() else null
    val panel: @Composable (DockItem, RailFlow) -> Unit = { item, flow ->
        when (item) {
            DockItem.TOP -> PaintingToolbar(state, flow.vertical, title, logo, onCommand, onLayerEdit)
            DockItem.TOOLS -> StudioTools(state, flow, onCommand, scaled)
            DockItem.SLIDERS -> StudioSliders(state, flow, includeColor = true)
            DockItem.COLOR -> StudioColorPanel(state, popup = !state.studio)
            DockItem.BRUSH -> StudioBrushPanel(state)
            DockItem.REFERENCE -> StudioOverview(state, tiles) { onCommand(Command.Reference) }
            DockItem.LAYERS -> StudioLayerPanel(
                state, onCommand, onLayerEdit, closeQuickDetails = null,
                fromFilter = if (state.studio) null else fromFilter,
            )
            DockItem.QUICK_ACTION -> StudioQuickActions(state, onCommand)
            DockItem.QUICK_BRUSH -> StudioQuickBrushes(state, flow)
            DockItem.QUICK_COLOR -> StudioQuickColor(state)
            DockItem.QUICK_OKLCH -> StudioOklch(state)
            DockItem.QUICK_LAYER -> StudioQuickLayers(state, onCommand, onLayerEdit)
            DockItem.TIMELINE -> StudioTimeline(state, onCommand, onLayerEdit, tiles, onFrameDisplay)
            DockItem.MIXING -> StudioMixing(state)
            DockItem.CANVAS -> Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalDensity provides base) {
                    val submit = rememberUpdatedState(onLasso)
                    val canvasInput = remember(state, input, onLasso != null) {
                        if (onLasso == null) input else LassoInput(state, input) { points, doc ->
                            submit.value?.invoke(points, doc)
                        }
                    }
                    StudioCanvas(
                        state, canvasInput, tiles, modifier = if (glass != null) Modifier.hazeSource(glass) else Modifier,
                        hiddenPointer = cursors.hidden, edit = edit, onCommand = onGestureCommand,
                        onMenuAction = { state.executeCanvasAction(it, onCommand, onLayerEdit) },
                    )
                    if (edit == null) {
                        StudioToolPreviewOverlay(state, Modifier.align(Alignment.Center))
                        StudioLayerHitPopup(state, onLayerEdit)
                        StudioCanvasEditMenu(state, onCommand, onLayerEdit)
                    }
                }
                if (edit != null) {
                    if (edit is StudioCanvasTransform) StudioActionToast(state)
                    return@Box
                }
                if (canvasOverlay != null && !zen) {
                    val style = state.style
                    val padding = remember(style) { style.canvasOverlayPadding() }
                    canvasOverlay(Modifier.align(Alignment.TopEnd).padding(padding))
                }
                StudioSelectionPanel(state, onCommand, onLasso, onSavedSelection != null, onSelectionModifiers)
                StudioPickerPanel(state)
                when {
                    state.quickShape.active || state.tool.selects -> Unit
                    state.typography.active -> StudioTextPanel(state)
                    state.tool.gradient -> StudioGradientPanel(state)
                    state.tool == StudioTool.Fill -> StudioFillPanel(state)
                    state.tool == StudioTool.EncloseFill -> StudioEncloseFillPanel(state)
                    state.tool == StudioTool.Picker -> Unit
                    state.tool == StudioTool.Measure -> StudioMeasurePanel(state)
                    state.tool.shapeType != null -> StudioShapePanel(state)
                    vectorPanel -> StudioVectorInkPanel(state)
                    !status && !zen -> CanvasOptions(state, onFrameDisplay)
                }
                if (solo && !zen && !state.quickShape.active) {
                    // Reserve the bottom tool row when a second floating panel is already present.
                    val aboveTool = hasFloatPanel || !status && state.tool == StudioTool.Liquify
                    Box(Modifier.fillMaxSize().padding(bottom = if (aboveTool) 72.dp else 0.dp)) {
                        StudioLayerSoloPanel(state, onFrameDisplay)
                    }
                }
                if (state.animation.tracing && !zen && !solo && !state.quickShape.active) {
                    val top = remember(state.style) { state.style.canvasOverlayPadding().calculateTopPadding() }
                    ShiftTraceControls(state, Modifier.align(Alignment.TopCenter).padding(top = top))
                }
                SavedSelectionHud(state, onSavedSelection) { onCommand(Command.Deselect) }
                StudioSamplingHud(state)
                StudioHistoryHud(state)
                if (state.studio) StudioQuickShapeOverlay(state)
            }
            else -> Unit
        }
    }
    val drop = remember(state, input) { StudioColorDrop(state, input) }
    // Scale the workspace in dp. The canvas retains its original input density and document coordinates.
    CompositionLocalProvider(
        LocalDensity provides scaled, LocalToolGlass provides glass,
        LocalToolPopupCount provides state.toolPopupCount,
        LocalColorDrop provides drop.takeIf { edit == null && !zen },
    ) {
        Box(modifier.fillMaxSize().background(RevoTheme.colors.bg)) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    DockWorkspace(
                        displayed, layout, { labels[it].orEmpty() }, toolCount = state.style.pinnedTools.size + 1,
                        modifier = if (!state.studio && state.quickShape.active) Modifier.zIndex(1900f) else Modifier,
                        cursors = cursors, canvasOnly = zen || !state.studio || adjusting,
                        raiseCanvas = state.quickShape.active || transforming, panels = panels,
                        temporaryColor = state.windows.temporaryColor.takeIf { state.studio && !adjusting && !zen },
                        content = panel,
                    )
                    if (state.studio && !adjusting && !zen) {
                        rememberPanelEvasion(state)
                    } else if (!adjusting && !zen) {
                        PaintingRails(state, labels, panel)
                        state.windows.temporaryColor?.let { pointer ->
                            val placement = remember(state, pointer) { state.quickColorPlacement.temporary(pointer) }
                            QuickColorWindow(state, pointer, placement)
                        }
                    }
                    if (!state.studio && !adjusting) StudioQuickShapeOverlay(state)
                    val notices = remember { RevoSnackbarHostState() }
                    val saved = stringResource(Res.string.recovery_saved)
                    LaunchedEffect(state, saved) {
                        state.autoSaveNotices.collect { notices.showSnackbar(saved, durationMillis = 1800) }
                    }
                    RevoSnackbarHost(notices, Modifier.align(Alignment.TopCenter).padding(top = 56.dp))
                }
                if (status) {
                    StudioStatus(state, onCommand, title, logo, onFrameDisplay)
                }
            }
            if (edit == null) {
                ColorDropPreview()
                StudioOnboardingOverlay(state)
                // A filter opened above the studio dock returns to a popup, even if the dock is locked.
                if (state.studio && fromFilter != null) CompositionLocalProvider(LocalDensity provides base) {
                    FilterLayerPopup(state, dismiss = { fromFilter = null }) {
                        StudioLayerPanel(
                            state, onCommand, onLayerEdit, closeQuickDetails = null, fromFilter = fromFilter,
                        )
                    }
                }
            } else if (edit is StudioCanvasFilter) CompositionLocalProvider(LocalDensity provides base) {
                // Open the library independently of canvas placement, even with an inactive canvas tab.
                Box(Modifier.matchParentSize().blockPainting()) {
                    key(edit) {
                        CanvasFilterOverlay(state, edit) {
                            val destination = edit.layerReturn(state.document)
                            edit.dismiss()
                            if (destination != null) {
                                fromFilter = destination
                                if (!state.studio) state.showPanel(DockItem.LAYERS)
                            }
                        }
                    }
                }
            } else if (edit is StudioCanvasTransform) CompositionLocalProvider(LocalDensity provides base) {
                var origin by remember { mutableStateOf(Offset.Unspecified) }
                Box(Modifier.matchParentSize().blockPainting().onGloballyPositioned { origin = it.positionInRoot() }) {
                    val canvas = edit.canvasOrigin
                    if (origin.isSpecified && canvas.isSpecified) {
                        val viewport = state.viewport
                        val placement = Modifier.offset { (canvas - origin).round() }
                            .requiredSize(with(base) { viewport.width.toDp() }, with(base) { viewport.height.toDp() })
                        key(edit) { CanvasTransformOverlay(state, edit, placement) }
                    }
                }
            }
        }
    }
}

// The studio canvas already excludes docked panels. Other layouts draw their rails over the canvas.
private fun StudioLayoutStyle.canvasOverlayPadding(): PaddingValues = when (mode) {
    WorkspaceMode.STUDIO -> PaddingValues(8.dp)
    WorkspaceMode.ATTACHED -> PaddingValues(top = 44.dp, end = if (leftHand) 44.dp else 8.dp)
    WorkspaceMode.FLOATING -> {
        val slots = FloatingRailSlots(floating)
        fun inset(edge: PanelEdge): Float {
            val depth = slots.positions.maxOf { (id, position) ->
                if (position.edge == edge) floating.marginDp + 36 + slots.inwardOffset(id) else 0
            }
            return 8f + depth * floating.effectiveScale
        }
        PaddingValues(top = inset(PanelEdge.TOP).dp, end = inset(PanelEdge.RIGHT).dp)
    }
}

@Composable
private fun StudioStatus(
    state: StudioState, execute: (Command) -> Unit, title: String, logo: Painter,
    onFrameDisplay: (FrameDisplay) -> Unit,
) {
    val colors = RevoTheme.colors
    val doc = state.document
    val view = state.viewport
    @Composable
    fun label(text: String, modifier: Modifier = Modifier) {
        Text(text, modifier, colors.subText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Row(
        Modifier.fillMaxWidth().height(36.dp).background(colors.panelHi).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.studio && !state.workspace.visible(DockItem.TOP)) WorkspaceMenu(state, execute, title, logo)
        if (state.busy) label(stringResource(Res.string.working)) else {
            label("${doc.width} × ${doc.height} px")
        }
        ToolOptions(state)
        val tool = when (state.tool) {
            StudioTool.Brush -> state.stamps.current?.name
                ?: state.activePreset?.let { state.presets.catalog.displayName(it.filename) }
                ?: stringResource(state.tip.title)
            StudioTool.Smudge, StudioTool.Eraser -> listOfNotNull(
                stringResource(state.tool.title),
                state.activePreset?.let { state.presets.catalog.displayName(it.filename) },
            ).joinToString(" · ")
            else -> stringResource(state.tool.title)
        }
        val description = when (state.tool) {
            StudioTool.Brush, StudioTool.Eraser, StudioTool.Smudge -> tool + "   " + state.diameterText
            StudioTool.Liquify -> stringResource(state.liquify.mode.title) + "   " + state.liquify.sizeText
            StudioTool.LinearGradient, StudioTool.RadialGradient ->
                state.gradient.title() + "   " + stringResource(
                    when {
                        state.gradient.stops.isNotEmpty() -> Res.string.gradient_custom_presets
                        state.fadeToTransparent -> Res.string.gradient_dynamic_fg_trans
                        else -> Res.string.gradient_dynamic_fg_bg
                    },
                )
            else -> state.tool.shapeType?.let {
                if (state.shapeOptions.filled(it)) tool + "   " + stringResource(Res.string.shape_style_fill)
                else tool + "   " + state.shapeWidthText
            } ?: tool
        }
        label(description, Modifier.weight(1f))
        if (state.hasCheckpoint) label(stringResource(Res.string.recovery_saved))
        val timeline = state.animation.timeline
        if (timeline != null) {
            RevoTextButton({ state.showPanel(DockItem.TIMELINE) }) {
                Text(stringResource(Res.string.timeline_time, timeline.current + 1), fontSize = 12.sp)
            }
        } else if (state.flipbook.display.mode == FrameMode.ALL) label(stringResource(Res.string.draft_mode))
        else if (state.flipbook.display.solo == null) FrameIndicator(state, onFrameDisplay)
        ActionIcon(Icons.Rounded.Remove, stringResource(Res.string.zoom_out)) { execute(Command.ZoomOut) }
        label("${(view.scale * 100).roundToInt()}%")
        ActionIcon(Icons.Rounded.Add, stringResource(Res.string.zoom_in)) { execute(Command.ZoomIn) }
        ActionIcon(Icons.Rounded.FitScreen, stringResource(Res.string.fit_canvas)) { execute(Command.Fit) }
        ActionIcon(Icons.AutoMirrored.Rounded.RotateLeft, stringResource(Command.RotateLeft.title)) {
            execute(Command.RotateLeft)
        }
        label("${view.view.rotation.roundToInt()}°")
        ActionIcon(Icons.AutoMirrored.Rounded.RotateRight, stringResource(Command.RotateRight.title)) {
            execute(Command.RotateRight)
        }
        ActionIcon(Icons.Rounded.Flip, stringResource(Res.string.mirror), selected = view.mirrored) {
            execute(Command.Mirror)
        }
        ActionIcon(Icons.Rounded.Keyboard, stringResource(Res.string.shortcuts)) { execute(Command.Shortcuts) }
    }
}

// Do not resize or refit the canvas when a tool, layer lock or frame preview changes.
@Composable
private fun BoxScope.CanvasOptions(state: StudioState, onFrameDisplay: (FrameDisplay) -> Unit) {
    val display = state.flipbook.display
    val frame = display.mode != FrameMode.ALL && display.solo == null
    if (!frame && state.tool != StudioTool.Liquify) return
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
            .background(RevoTheme.colors.panelHi, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ToolOptions(state)
        if (frame) FrameIndicator(state, onFrameDisplay)
    }
}

@Composable
private fun ToolOptions(state: StudioState) {
    if (state.tool == StudioTool.Liquify) LiquifySettingsButton(state)
    if (state.tool.gradient) {
        ActionIcon(Icons.Rounded.Tune, stringResource(Res.string.gradients_title), !state.busy) {
            state.editingGradient = true
        }
    }
}

@Composable
private fun FrameIndicator(state: StudioState, onFrameDisplay: (FrameDisplay) -> Unit) {
    val display = state.flipbook.display
    val title = if (display.mode == FrameMode.ONION) Res.string.onion else Res.string.frame_current
    RevoTextButton(
        { onFrameDisplay(display.copy(mode = FrameMode.ALL)) }, Modifier.height(30.dp),
        enabled = !state.busy, primary = true,
    ) {
        Text(stringResource(title), fontSize = 12.sp)
        Icon(Icons.Rounded.Close, stringResource(Res.string.frame_all), Modifier.size(16.dp))
    }
}
