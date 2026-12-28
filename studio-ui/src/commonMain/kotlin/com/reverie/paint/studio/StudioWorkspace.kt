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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.DockRect
import com.reverie.paint.model.workspace.PaletteAnchor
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
import top.reverienook.revo.ui.RevoSmoothCornerShape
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
    onFrameDisplay: (FrameDisplay) -> Unit = { state.flipbook.display = it },
) {
    val panels = state.appearance.panels
    val base = LocalDensity.current
    val scaled = remember(base, panels.scale) { Density(base.density * panels.scale, base.fontScale) }
    val labels = studioPanelLabels()
    val status = state.style.status || state.studio && !state.workspace.visible(DockItem.TOP)
    val layout: (Workspace) -> Unit = { state.workspace = it }
    val tool = state.tool
    val hasFloatPanel = edit != null || !state.quickShape.active && (
        tool.selects || tool.gradient || tool == StudioTool.Fill || tool == StudioTool.EncloseFill ||
            tool == StudioTool.Picker || tool == StudioTool.Measure || tool.shapeType != null || state.typography.active
        )
    val glass = if (hasFloatPanel) rememberToolPanelGlass() else null
    val panel: @Composable (DockItem, RailFlow) -> Unit = { item, flow ->
        when (item) {
            DockItem.TOP -> PaintingToolbar(state, flow.vertical, title, logo, onCommand, onLayerEdit)
            DockItem.TOOLS -> StudioTools(state, flow, onCommand, scaled)
            DockItem.SLIDERS -> StudioSliders(state, flow, includeColor = true)
            DockItem.COLOR -> StudioColorPanel(state, popup = !state.studio)
            DockItem.BRUSH -> StudioBrushPanel(state)
            DockItem.REFERENCE -> StudioOverview(state, tiles) { onCommand(Command.Reference) }
            DockItem.LAYERS -> StudioLayers(state, onCommand, onLayerEdit)
            DockItem.QUICK_ACTION -> StudioQuickActions(state, onCommand)
            DockItem.QUICK_BRUSH -> StudioQuickBrushes(state, flow)
            DockItem.QUICK_COLOR -> StudioQuickColor(state)
            DockItem.QUICK_OKLCH -> StudioOklch(state)
            DockItem.QUICK_LAYER -> StudioQuickLayers(state, onCommand, onLayerEdit)
            DockItem.TIMELINE -> StudioTimeline(state, onCommand, onLayerEdit, onFrameDisplay)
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
                        hiddenPointer = cursors.hidden, edit = edit,
                    )
                    if (edit == null) StudioToolPreviewOverlay(state, Modifier.align(Alignment.Center))
                }
                if (edit != null) {
                    if (edit is StudioCanvasTransform) StudioActionToast(state)
                    return@Box
                }
                if (canvasOverlay != null) {
                    val style = state.style
                    val padding = remember(style) { style.canvasOverlayPadding() }
                    canvasOverlay(Modifier.align(Alignment.TopEnd).padding(padding))
                }
                when {
                    state.quickShape.active -> Unit
                    state.tool.selects ->
                        StudioSelectionPanel(state, onCommand, onLasso, onSavedSelection != null, onSelectionModifiers)
                    state.typography.active -> StudioTextPanel(state)
                    state.tool.gradient -> StudioGradientPanel(state)
                    state.tool == StudioTool.Fill -> StudioFillPanel(state)
                    state.tool == StudioTool.EncloseFill -> StudioEncloseFillPanel(state)
                    state.tool == StudioTool.Picker -> StudioPickerPanel(state)
                    state.tool == StudioTool.Measure -> StudioMeasurePanel(state)
                    state.tool.shapeType != null -> StudioShapePanel(state)
                    !status -> CanvasOptions(state, onFrameDisplay)
                }
                SavedSelectionHud(state, onSavedSelection) { onCommand(Command.Deselect) }
                StudioSamplingHud(state)
                StudioHistoryHud(state)
                if (state.studio) StudioQuickShapeOverlay(state)
            }
            else -> Unit
        }
    }
    // Scale the workspace in dp. The canvas retains its original input density and document coordinates.
    CompositionLocalProvider(
        LocalDensity provides scaled, LocalToolGlass provides glass,
        LocalToolPopupCount provides state.toolPopupCount,
    ) {
        Box(modifier.fillMaxSize().background(RevoTheme.colors.bg)) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    DockWorkspace(
                        state.workspace, layout, { labels[it].orEmpty() }, toolCount = state.style.pinnedTools.size + 1,
                        modifier = if (!state.studio && state.quickShape.active) Modifier.zIndex(1900f) else Modifier,
                        cursors = cursors, canvasOnly = !state.studio, raiseCanvas = state.quickShape.active,
                        panels = panels, temporaryColor = state.windows.temporaryColor.takeIf { state.studio },
                        content = panel,
                    )
                    if (state.studio) {
                        rememberPanelEvasion(state)
                    } else {
                        PaintingRails(state, labels, panel)
                        state.windows.temporaryColor?.let { TemporaryQuickColor(state, it) }
                        StudioQuickShapeOverlay(state)
                    }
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
            if (edit == null) StudioOnboardingOverlay(state)
            else CompositionLocalProvider(LocalDensity provides base) {
                // Block unrelated dock and rail actions while the preview owns the document.
                var origin by remember { mutableStateOf(Offset.Unspecified) }
                Box(Modifier.matchParentSize().blockPainting().onGloballyPositioned { origin = it.positionInRoot() }) {
                    val canvas = edit.canvasOrigin
                    if (origin.isSpecified && canvas.isSpecified) {
                        val viewport = state.viewport
                        val placement = Modifier.offset { (canvas - origin).round() }
                            .requiredSize(with(base) { viewport.width.toDp() }, with(base) { viewport.height.toDp() })
                        key(edit) {
                            when (edit) {
                                is StudioCanvasTransform -> CanvasTransformOverlay(state, edit, placement)
                                is StudioCanvasFilter -> CanvasFilterOverlay(state, edit, placement)
                            }
                        }
                    }
                }
            }
        }
    }
}

// In the rail layouts the canvas fills the host. Keep the temporary panel above the rails.
@Composable
private fun TemporaryQuickColor(state: StudioState, anchor: PaletteAnchor) {
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(25f)) {
        val bounds = anchor.railBounds(maxWidth.value, maxHeight.value, LocalDensity.current.density)
        val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
        Box(
            Modifier.dockAt(bounds, 1f).shadow(5.dp, shape, clip = true)
                .fadeDuringStroke(state, eligible = true)
                .background(RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity))
                .blockPainting(state.panelEvasion),
        ) { StudioQuickColor(state) }
    }
}

internal fun PaletteAnchor.railBounds(width: Float, height: Float, density: Float): DockRect {
    val w = minOf(212f, width)
    val h = minOf(272f, height)
    val x = xPx?.let { (it - 110f) / density } ?: ((width - w) / 2f)
    val y = yPx?.let { (it - 120f) / density } ?: ((height - h) / 2f)
    return DockRect(x.coerceIn(0f, width - w), y.coerceIn(0f, height - h), w, h)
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
            StudioTool.Smudge -> listOfNotNull(
                stringResource(state.tool.title),
                state.smudgePreset?.let { state.presets.catalog.displayName(it.filename) },
            ).joinToString(" · ")
            StudioTool.Eraser -> listOfNotNull(
                stringResource(state.tool.title), state.stamps.current?.name,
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
        if (state.flipbook.display.mode == FrameMode.ALL) label(stringResource(Res.string.draft_mode))
        else FrameIndicator(state, onFrameDisplay)
        ActionIcon(Icons.Rounded.Remove, stringResource(Res.string.zoom_out)) { execute(Command.ZoomOut) }
        label("${(view.scale * 100).roundToInt()}%")
        ActionIcon(Icons.Rounded.Add, stringResource(Res.string.zoom_in)) { execute(Command.ZoomIn) }
        ActionIcon(Icons.Rounded.FitScreen, stringResource(Res.string.fit_canvas)) { execute(Command.Fit) }
        ActionIcon(Icons.AutoMirrored.Rounded.RotateLeft, stringResource(Res.string.rotate_left)) {
            execute(Command.RotateLeft)
        }
        label("${view.view.rotation.roundToInt()}°")
        ActionIcon(Icons.AutoMirrored.Rounded.RotateRight, stringResource(Res.string.rotate_right)) {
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
    val frame = state.flipbook.display.mode != FrameMode.ALL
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
