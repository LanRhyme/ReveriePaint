// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*

internal val compactTools = listOf(
    StudioTool.Brush, StudioTool.Eraser, StudioTool.Smudge, StudioTool.Fill, StudioTool.Lasso,
)

private val StudioTool.group get() = when (this) {
    StudioTool.Brush, StudioTool.Eraser, StudioTool.Smudge -> ToolGroup.BRUSH
    StudioTool.Fill, StudioTool.EncloseFill, StudioTool.LinearGradient, StudioTool.RadialGradient -> ToolGroup.FILL
    StudioTool.Line, StudioTool.Rectangle, StudioTool.Ellipse, StudioTool.RoundedRectangle,
    StudioTool.RegularPolygon, StudioTool.Star, StudioTool.Polyline, StudioTool.Polygon, StudioTool.Bezier ->
        ToolGroup.SHAPES
    StudioTool.Select, StudioTool.SelectEllipse, StudioTool.SelectPolygon, StudioTool.Lasso,
    StudioTool.MagicWand, StudioTool.SelectSimilar, StudioTool.Move -> ToolGroup.SELECTION
    StudioTool.Hand, StudioTool.Zoom, StudioTool.Measure -> ToolGroup.VIEW
    StudioTool.Picker, StudioTool.Text, StudioTool.Liquify -> ToolGroup.OTHER
}

/** IDs match pinned_tools on Android. The shape entry reopens the last selected type. */
internal sealed class StudioToolbarEntry(
    val id: String, val group: ToolGroup, val label: StringResource,
) {
    object Shapes : StudioToolbarEntry("shapes", ToolGroup.SHAPES, Res.string.tool_shapes)

    class Tool(val tool: StudioTool) : StudioToolbarEntry(
        if (tool == StudioTool.LinearGradient) "gradient" else tool.bindingId.removePrefix("tool_"),
        tool.group, tool.title,
    )
    class Action(
        id: String, group: ToolGroup, val command: Command, val drawable: DrawableResource,
        label: StringResource = command.title,
    ) : StudioToolbarEntry(id, group, label)
    class Panel(
        id: String, val item: DockItem, val drawable: DrawableResource, label: StringResource,
    ) : StudioToolbarEntry(id, ToolGroup.VIEW, label)

    val icon: ImageVector
        @Composable get() = when (this) {
            Shapes -> vectorResource(Res.drawable.ic_shapes)
            is Tool -> tool.icon
            is Action -> vectorResource(drawable)
            is Panel -> vectorResource(drawable)
        }

    fun selected(state: StudioState) = when (this) {
        Shapes -> state.tool.shapeType != null
        is Tool -> state.tool == tool
        is Action -> command == Command.Guides && state.guides.config.mode != GuideMode.OFF
        is Panel -> state.panelVisible(item)
    }

    fun enabled(state: StudioState) = !state.busy && when (this) {
        is Action -> state.available(command)
        Shapes -> !state.typography.locked
        is Tool -> !state.typography.locked || tool == StudioTool.Text
        is Panel -> !state.studio || !state.workspace.locked ||
            (item in state.workspace.items && !state.panelVisible(item))
    }

    fun activate(state: StudioState, execute: (Command) -> Unit) {
        if (!enabled(state)) return
        when (this) {
            Shapes -> state.activate(InkAction.Shapes, execute)
            is Tool -> if (selected(state) && group == ToolGroup.BRUSH) {
                when (tool) {
                    StudioTool.Eraser -> state.activeCategory = BrushGroupIds.ERASER
                    StudioTool.Smudge -> state.activeCategory = BrushGroupIds.BLEND
                    else -> Unit
                }
                state.presets.detailPreset = null
                state.openEditor(DockItem.BRUSH)
            } else state.tool = tool
            is Action -> execute(command)
            is Panel -> state.showPanel(item, !state.panelVisible(item))
        }
    }

    fun keyHint(state: StudioState) = when (this) {
        Shapes -> state.shortcuts.primary(InkAction.Shapes)
        is Tool -> state.shortcuts.primary(tool)
        is Action -> state.shortcuts.primary(command)
        is Panel -> ""
    }
}

internal val studioToolbar = buildList<StudioToolbarEntry> {
    StudioTool.entries.filter { it.shapeType == null }.forEach { add(StudioToolbarEntry.Tool(it)) }
    add(StudioToolbarEntry.Shapes)
    add(StudioToolbarEntry.Action(
        "transform", ToolGroup.TRANSFORM, Command.Transform, Res.drawable.ic_tf_standard, Res.string.tool_transform,
    ))
    add(StudioToolbarEntry.Action(
        "crop", ToolGroup.TRANSFORM, Command.Crop, Res.drawable.ic_crop_frame, Res.string.tool_crop,
    ))
    add(StudioToolbarEntry.Action("zoom_in", ToolGroup.VIEW, Command.ZoomIn, Res.drawable.ic_zoom_in))
    add(StudioToolbarEntry.Action("zoom_out", ToolGroup.VIEW, Command.ZoomOut, Res.drawable.ic_zoom_out))
    fun panel(id: String, item: DockItem, icon: DrawableResource, label: StringResource) {
        add(StudioToolbarEntry.Panel(id, item, icon, label))
    }
    panel("reference", DockItem.REFERENCE, Res.drawable.ic_reference, Res.string.tool_reference)
    panel("mixing_palette", DockItem.MIXING, Res.drawable.ic_droplet, Res.string.tool_mixing_palette)
    panel("shortcut", DockItem.QUICK_ACTION, Res.drawable.ic_shortcut, Res.string.tool_quick_action)
    panel("quick_brush", DockItem.QUICK_BRUSH, Res.drawable.ic_brush_quick, Res.string.tool_quick_brush)
    panel("quick_color", DockItem.QUICK_COLOR, Res.drawable.ic_palette, Res.string.tool_quick_color)
    panel("quick_oklch", DockItem.QUICK_OKLCH, Res.drawable.ic_oklch, Res.string.tool_quick_oklch)
    panel("quick_layer", DockItem.QUICK_LAYER, Res.drawable.ic_quick_layer, Res.string.tool_quick_layer)
    add(StudioToolbarEntry.Action("drawing_guide", ToolGroup.OTHER, Command.Guides, Res.drawable.ic_grid))
    add(StudioToolbarEntry.Action("panel", ToolGroup.OTHER, Command.ComicPanels, Res.drawable.ic_panel_frame))
}.sortedBy { it.group }

private val filters = StudioToolbarEntry.Action(
    "filters", ToolGroup.OTHER, Command.Filters, Res.drawable.ic_image_adjust, Res.string.filter_library_title,
)
// Preserve individual pins saved by earlier desktop versions, including their exact shape and order.
private val shapePins = StudioTool.entries.filter { it.shapeType != null }.map { StudioToolbarEntry.Tool(it) }
private val byId = (studioToolbar + shapePins).associateBy { it.id }
val studioToolbarIconIds: Set<String> get() = byId.keys
internal val defaultToolPins = compactTools.map { it.bindingId.removePrefix("tool_") }
internal val StudioLayoutStyle.tools get() = pinnedTools.mapNotNull(byId::get).distinct()

fun restoreToolPins(value: String?, fallback: List<String> = defaultToolPins): List<String> {
    if (value == null || value.length > 4096) return fallback
    if (value.isEmpty()) return emptyList()
    return value.split(',').filter(byId::containsKey).distinct().ifEmpty { fallback }
}

@Composable
internal fun StudioTools(state: StudioState, flow: RailFlow, execute: (Command) -> Unit, density: Density) {
    val pinned = remember(state.style.pinnedTools) { state.style.tools }
    var more by remember { mutableStateOf(false) }
    var customize by remember { mutableStateOf(false) }
    val placement = if (flow.vertical) RevoTooltipPlacement.End else RevoTooltipPlacement.Below

    @Composable
    fun button(entry: StudioToolbarEntry) {
        val label = stringResource(entry.label)
        val hotkey = entry.keyHint(state)
        val title = if (hotkey.isEmpty()) label else "$label  ($hotkey)"
        val selected = entry.selected(state)
        @Composable
        fun icon(enabled: Boolean, click: () -> Unit) {
            RevoTooltip(title, placement = placement) {
                RevoIconButton(
                    description = title, onClick = click, size = 32.dp, iconSize = 20.dp,
                    enabled = enabled, selected = selected,
                ) { tint, size -> entry.Glyph(state.toolIcons, tint, size) }
            }
        }
        if (entry.group == ToolGroup.BRUSH && selected) {
            QuickEditor(state, DockItem.BRUSH, title, trigger = { icon(!state.busy, it) }) { StudioBrushPanel(state) }
        } else {
            icon(entry.enabled(state)) { entry.activate(state, execute) }
        }
    }

    @Composable
    fun moreButton() {
        val active = more || pinned.none {
            (it is StudioToolbarEntry.Tool || it === StudioToolbarEntry.Shapes) && it.selected(state)
        }
        ActionIcon(
            vectorResource(Res.drawable.ic_menu), stringResource(Res.string.style_tools),
            selected = active, placement = placement,
        ) { more = true }
    }

    BoxWithConstraints(Modifier.fillMaxSize().railBorder(state.studio)) {
        val lanes = flow.lanes.coerceAtLeast(1)
        val length = if (flow.vertical) maxHeight else maxWidth
        val overflow = (8 + 32 * ((pinned.size + lanes) / lanes)).dp > length
        val strip = if (flow.vertical) {
            Modifier.fillMaxWidth().padding(vertical = 4.dp).verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxHeight().padding(horizontal = 4.dp).horizontalScroll(rememberScrollState())
        }
        // The launcher must stay reachable after Enable All, including a short multi-lane dock.
        val tools = @Composable {
            ToolButtonStrip(strip, !flow.vertical, lanes) {
                pinned.forEach { button(it) }
                if (!overflow) moreButton()
            }
        }
        if (!overflow) tools()
        else if (flow.vertical) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f)) { tools() }
                moreButton()
            }
        } else {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { tools() }
                moreButton()
            }
        }
    }

    if (more) CompositionLocalProvider(LocalDensity provides density) {
        if (customize) {
            StudioToolCustomizer(state, studioToolbar + pinned.filter { it in shapePins }, pinned) { entries ->
                state.applyStyle(state.style.copy(pinnedTools = entries.map { it.id }))
                customize = false
            }
        } else {
            StudioRailPopup({ more = false }) { modifier ->
                StudioAllTools(state, pinned, execute, { more = false }, { customize = true }, modifier)
            }
        }
    }
}

@Composable
internal fun StudioAllTools(
    state: StudioState,
    pinned: List<StudioToolbarEntry>,
    execute: (Command) -> Unit,
    dismiss: () -> Unit,
    customize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = remember(pinned) { paintingToolGroups(studioToolbar + filters, pinned) { it.group } }
    val floating = state.style.floating.takeIf { state.style.mode == WorkspaceMode.FLOATING }
    val surface = RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity)
    PaintingAllToolsPanel(
        groups, floating, state.style.leftHand, dismiss, customize, Modifier.background(surface), modifier,
        viewGroup = Modifier.tourViewGroup(state.onboarding), startAtView = state.onboarding.showTools,
    ) { entry, cell ->
        val label = stringResource(entry.label)
        val key = entry.keyHint(state)
        val title = if (key.isEmpty()) label else "$label  ($key)"
        val enabled = entry.enabled(state)
        val explainTextLayer = entry === filters && !enabled && !state.busy &&
            state.document.current?.node?.hasText == true
        Box(cell) {
            RevoTooltip(title) {
                PaintingToolCell(
                    label, entry.selected(state), {
                        if (explainTextLayer) {
                            state.actions.show(Res.string.toast_text_layer_unsupported_op, Res.drawable.ic_text)
                        } else {
                            dismiss()
                            entry.activate(state, execute)
                        }
                    }, Modifier.fillMaxWidth(), enabled = enabled || explainTextLayer, dimmed = !enabled,
                ) { entry.Glyph(state.toolIcons, it, 17.dp, label) }
            }
        }
    }
}
