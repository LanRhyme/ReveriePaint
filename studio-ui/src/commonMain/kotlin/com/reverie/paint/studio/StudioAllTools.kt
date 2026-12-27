// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.platform.LocalDensity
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
    StudioTool.Brush, StudioTool.Eraser, StudioTool.Picker, StudioTool.Fill, StudioTool.Select,
)

private val StudioTool.group get() = when (this) {
    StudioTool.Brush, StudioTool.Eraser -> ToolGroup.BRUSH
    StudioTool.Fill, StudioTool.LinearGradient, StudioTool.RadialGradient -> ToolGroup.FILL
    StudioTool.Line, StudioTool.Rectangle, StudioTool.Ellipse -> ToolGroup.SHAPES
    StudioTool.Select, StudioTool.Move -> ToolGroup.SELECTION
    StudioTool.Hand -> ToolGroup.VIEW
    StudioTool.Picker, StudioTool.Liquify -> ToolGroup.OTHER
}

/** IDs match pinned_tools on Android. Separate shape and gradient modes remain directly selectable. */
internal sealed class StudioToolbarEntry(
    val id: String, val group: ToolGroup, val label: StringResource,
) {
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
            is Tool -> tool.icon
            is Action -> vectorResource(drawable)
            is Panel -> vectorResource(drawable)
        }

    fun selected(state: StudioState) = when (this) {
        is Tool -> state.tool == tool
        is Action -> command == Command.Guides && state.guides.config.mode != GuideMode.OFF
        is Panel -> state.panelVisible(item)
    }

    fun enabled(state: StudioState) = !state.busy && when (this) {
        is Action -> state.available(command)
        is Tool -> true
        is Panel -> !state.studio || !state.workspace.locked ||
            (item in state.workspace.items && !state.panelVisible(item))
    }

    fun activate(state: StudioState, execute: (Command) -> Unit) {
        if (!enabled(state)) return
        when (this) {
            is Tool -> if (selected(state) && group == ToolGroup.BRUSH) {
                state.openEditor(DockItem.BRUSH)
            } else state.tool = tool
            is Action -> execute(command)
            is Panel -> state.showPanel(item, !state.panelVisible(item))
        }
    }

    fun keyHint(state: StudioState) = when (this) {
        is Tool -> state.shortcuts.primary(tool)
        is Action -> state.shortcuts.primary(command)
        is Panel -> ""
    }
}

internal val studioToolbar = buildList<StudioToolbarEntry> {
    StudioTool.entries.forEach { add(StudioToolbarEntry.Tool(it)) }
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
}.sortedBy { it.group }

private val filters = StudioToolbarEntry.Action(
    "filters", ToolGroup.OTHER, Command.Filters, Res.drawable.ic_image_adjust,
)
private val byId = studioToolbar.associateBy { it.id }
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
        if (entry.group == ToolGroup.BRUSH && selected) {
            QuickEditor(state, DockItem.BRUSH, entry.icon, title, selected = true) { StudioBrushPanel(state) }
        } else {
            ActionIcon(entry.icon, title, entry.enabled(state), selected, placement) { entry.activate(state, execute) }
        }
    }

    @Composable
    fun moreButton() {
        val active = more || pinned.none { it is StudioToolbarEntry.Tool && it.tool == state.tool }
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
            PaintingToolbarCustomizer(
                catalog = studioToolbar, pinned = pinned, defaults = StudioLayoutStyle().tools,
                key = { it.id }, label = { stringResource(it.label) },
                icon = { entry, tint -> Icon(entry.icon, null, Modifier.size(20.dp), tint) },
                onSave = { entries ->
                    state.applyStyle(state.style.copy(pinnedTools = entries.map { it.id }))
                    customize = false
                },
            )
        } else {
            Popup(ToolWindowOrigin, { more = false }, PopupProperties(focusable = true)) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(focus) { focus.requestFocus() }
                StudioAllTools(
                    state, pinned, execute, { more = false }, { customize = true },
                    Modifier.onPreviewKeyEvent {
                        if (it.key != Key.Escape || it.type != KeyEventType.KeyDown) false else {
                            more = false
                            true
                        }
                    }.focusRequester(focus).focusable(),
                )
            }
        }
    }
}

// The panel computes its own screen-relative rail insets, independent of rail scale and lane count.
private object ToolWindowOrigin : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ) = IntOffset.Zero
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
    ) { entry, cell ->
        val label = stringResource(entry.label)
        val key = entry.keyHint(state)
        val title = if (key.isEmpty()) label else "$label  ($key)"
        Box(cell) {
            RevoTooltip(title) {
                PaintingToolCell(
                    label, entry.selected(state), {
                        dismiss()
                        entry.activate(state, execute)
                    }, Modifier.fillMaxWidth(), enabled = entry.enabled(state),
                ) { Icon(entry.icon, label, Modifier.size(17.dp), it) }
            }
        }
    }
}
