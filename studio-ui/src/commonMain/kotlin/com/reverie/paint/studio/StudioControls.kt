// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal val StudioTool.icon: ImageVector
    get() = when (this) {
        StudioTool.Brush -> Icons.Rounded.Brush
        StudioTool.Eraser -> Icons.Rounded.AutoFixNormal
        StudioTool.Fill -> Icons.Rounded.FormatColorFill
        StudioTool.LinearGradient -> Icons.Rounded.Gradient
        StudioTool.RadialGradient -> Icons.Rounded.BlurCircular
        StudioTool.Picker -> Icons.Rounded.Colorize
        StudioTool.Line -> Icons.AutoMirrored.Rounded.ShowChart
        StudioTool.Rectangle -> Icons.Rounded.CropSquare
        StudioTool.Ellipse -> Icons.Rounded.RadioButtonUnchecked
        StudioTool.Select -> Icons.Rounded.SelectAll
        StudioTool.Move -> Icons.Rounded.OpenWith
        StudioTool.Hand -> Icons.Rounded.PanTool
        StudioTool.Liquify -> Icons.Rounded.Waves
    }

@Composable
internal fun ActionIcon(
    icon: ImageVector,
    title: String,
    enabled: Boolean = true,
    selected: Boolean? = null,
    placement: RevoTooltipPlacement = RevoTooltipPlacement.Above,
    onClick: () -> Unit,
) {
    RevoTooltip(title, placement = placement) {
        RevoIconButton(
            description = title, onClick = onClick, enabled = enabled,
            selected = selected, size = 32.dp, iconSize = 18.dp,
        ) { tint, size -> Icon(icon, null, Modifier.size(size), tint) }
    }
}

@Composable
fun StudioTools(state: StudioState, flow: RailFlow) {
    val tools = StudioTool.entries
    val buttons: @Composable (StudioTool) -> Unit = { tool ->
        val label = stringResource(tool.title)
        val hotkey = state.shortcuts.primary(tool)
        ActionIcon(
            tool.icon, if (hotkey.isEmpty()) label else "$label  ($hotkey)", selected = state.tool == tool,
            placement = if (flow.vertical) RevoTooltipPlacement.End else RevoTooltipPlacement.Below,
        ) { state.tool = tool }
    }
    if (flow.vertical) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            tools.chunked(flow.lanes).forEach { row -> Row { row.forEach { buttons(it) } } }
        }
    } else {
        Row(
            Modifier.fillMaxSize().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tools.forEach { buttons(it) }
        }
    }
}

@Composable
fun StudioSliders(state: StudioState, flow: RailFlow) {
    val orientation = if (flow.vertical) Orientation.Vertical else Orientation.Horizontal
    val liquify = state.tool == StudioTool.Liquify
    val diameter: @Composable (Modifier) -> Unit = { modifier ->
        RevoQuickSlider(
            if (liquify) state.liquify.position else sqrt((state.diameter - 1f).coerceAtLeast(0f) / 511f),
            {
                if (liquify) state.liquify = state.liquify.adjusted(it)
                else state.diameter = 1f + it * it * 511f
            },
            stringResource(Res.string.brush_size),
            if (liquify) state.liquify.sizeText else state.diameterText, modifier, orientation,
            tapered = true,
        )
    }
    val opacity: @Composable (Modifier) -> Unit = { modifier ->
        val value = if (liquify) state.liquify.strength else state.opacity
        RevoQuickSlider(
            value, {
                if (liquify) state.liquify = state.liquify.copy(strength = it.coerceAtLeast(.05f))
                else state.opacity = it.coerceAtLeast(.01f)
            },
            stringResource(if (liquify) Res.string.liquify_strength else Res.string.opacity),
            "${(value * 100).roundToInt()}%", modifier, orientation,
        )
    }
    if (flow.vertical) {
        if (flow.lanes >= 2) {
            Row(
                Modifier.fillMaxSize().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                diameter(Modifier.fillMaxHeight().width(26.dp))
                opacity(Modifier.fillMaxHeight().width(26.dp))
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                diameter(Modifier.weight(1f).width(26.dp))
                opacity(Modifier.weight(1f).width(26.dp))
            }
        }
    } else {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            diameter(Modifier.weight(1f).height(26.dp))
            opacity(Modifier.weight(1f).height(26.dp))
        }
    }
}

private val panelTitles = mapOf(
    DockItem.CANVAS to Res.string.panel_canvas,
    DockItem.TOP to Res.string.panel_top,
    DockItem.TOOLS to Res.string.panel_tools,
    DockItem.SLIDERS to Res.string.panel_sliders,
    DockItem.COLOR to Res.string.panel_color,
    DockItem.LAYERS to Res.string.panel_layers,
    DockItem.BRUSH to Res.string.panel_brushes,
    DockItem.REFERENCE to Res.string.panel_reference,
    DockItem.QUICK_ACTION to Res.string.quick_actions,
    DockItem.QUICK_BRUSH to Res.string.quick_brushes,
    DockItem.QUICK_COLOR to Res.string.quick_color,
    DockItem.QUICK_OKLCH to Res.string.quick_oklch,
    DockItem.QUICK_LAYER to Res.string.quick_layers,
    DockItem.MIXING to Res.string.panel_mixing,
    DockItem.TIMELINE to Res.string.flipbook,
)

val studioPanels: Set<DockItem> get() = panelTitles.keys

@Composable
fun studioPanelLabels(): Map<DockItem, String> {
    val labels = mutableMapOf<DockItem, String>()
    for ((panel, title) in panelTitles) labels[panel] = stringResource(title)
    return labels
}

@Composable
private fun CommandMenu(title: String, state: StudioState, commands: List<Command>, execute: (Command) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RevoTextButton(
            onClick = { open = true }, modifier = Modifier.height(34.dp),
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = RevoTheme.colors.text,
        ) { Text(title, fontSize = 13.sp) }
        RevoDropdownMenu(open, { open = false }, minWidth = 232.dp) {
            commands.forEach { command ->
                RevoDropdownMenuItem(
                    text = stringResource(command.title), enabled = state.available(command),
                    trailingIcon = {
                        Text(state.shortcuts.primary(command), color = RevoTheme.colors.subText, fontSize = 11.sp)
                    },
                    onClick = { open = false
                        execute(command)
                    },
                )
            }
        }
    }
}

@Composable
fun WorkspaceMenu(state: StudioState, applyLayout: (Workspace) -> Unit, presets: () -> Unit) {
    val labels = studioPanelLabels()
    val workspace = state.workspace
    var open by remember { mutableStateOf(false) }
    Box {
        ActionIcon(
            if (workspace.locked) Icons.Rounded.Lock else Icons.Rounded.DashboardCustomize,
            stringResource(Res.string.layout_menu), placement = RevoTooltipPlacement.Below,
        ) { open = true }
        RevoDropdownMenu(open, { open = false }, minWidth = 194.dp) {
            RevoDropdownMenuItem(
                stringResource(Res.string.layout_presets),
                onClick = {
                    open = false
                    presets()
                },
                leadingIcon = { Icon(Icons.Rounded.Dashboard, null, Modifier.size(16.dp)) },
            )
            RevoDropdownMenuItem(
                stringResource(if (workspace.locked) Res.string.unlock_layout else Res.string.lock_layout),
                onClick = { open = false
                    applyLayout(workspace.copy(locked = !workspace.locked))
                },
                leadingIcon = { Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp)) },
            )
            labels.forEach { (item, label) ->
                val active = workspace.visible(item)
                RevoDropdownMenuItem(
                    label, selected = active, enabled = !workspace.locked || !active && item in workspace.items,
                    onClick = {
                        open = false
                        applyLayout(
                            if (active && item != DockItem.CANVAS) workspace.hide(item) else workspace.focus(item),
                        )
                    },
                )
            }
            RevoDropdownMenuItem(
                stringResource(Res.string.reset_layout), enabled = !workspace.locked,
                onClick = { open = false
                    applyLayout(Workspace.default())
                },
            )
        }
    }
}

@Composable
fun StudioTopBar(
    state: StudioState,
    vertical: Boolean,
    title: String,
    logo: Painter,
    onCommand: (Command) -> Unit,
    applyLayout: (Workspace) -> Unit,
) {
    @Composable
    fun button(icon: ImageVector, cmd: Command) {
        ActionIcon(
            icon, stringResource(cmd.title) + "  " + state.shortcuts.primary(cmd), state.available(cmd),
            placement = RevoTooltipPlacement.Below,
        ) { onCommand(cmd) }
    }
    @Composable
    fun buttons() {
        button(Icons.AutoMirrored.Rounded.NoteAdd, Command.New)
        button(Icons.Rounded.FolderOpen, Command.Open)
        button(Icons.Rounded.Save, Command.Save)
        button(Icons.AutoMirrored.Rounded.Undo, Command.Undo)
        button(Icons.AutoMirrored.Rounded.Redo, Command.Redo)
    }
    @Composable
    fun layoutButtons() {
        ActionIcon(
            if (state.dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
            stringResource(if (state.dark) Res.string.light_theme else Res.string.dark_theme),
            placement = RevoTooltipPlacement.Below,
        ) { state.dark = !state.dark }
        WorkspaceMenu(state, applyLayout) { onCommand(Command.Layouts) }
    }

    if (vertical) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            var more by remember { mutableStateOf(false) }
            Box {
                ActionIcon(Icons.Rounded.MoreVert, stringResource(Res.string.menu_more)) { more = true }
                RevoDropdownMenu(more, { more = false }) {
                    Command.entries.filter { it != Command.ResetLayout }.forEach { command ->
                        RevoDropdownMenuItem(
                            stringResource(command.title), enabled = state.available(command),
                            onClick = {
                                more = false
                                onCommand(command)
                            },
                        )
                    }
                }
            }
            buttons()
            button(Icons.Rounded.IosShare, Command.Export)
            button(Icons.Rounded.FitScreen, Command.Fit)
            layoutButtons()
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 935.dp
        val normal = maxWidth >= 745.dp
        Row(
            Modifier.fillMaxSize().then(if (normal) Modifier else Modifier.horizontalScroll(rememberScrollState())),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            androidx.compose.foundation.Image(logo, "ReveriePaint", Modifier.size(30.dp))
            if (wide) {
                Text("ReveriePaint", color = RevoTheme.colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
            }
            CommandMenu(
                stringResource(Res.string.file_menu), state,
                listOf(
                    Command.New, Command.Open, Command.Recent, Command.Recovery, Command.Reference,
                    Command.ImportLayer, Command.Animation,
                    Command.Save, Command.SaveAs, Command.Export, Command.Properties, Command.Close,
                ),
                onCommand,
            )
            CommandMenu(
                stringResource(Res.string.edit_menu), state,
                listOf(
                    Command.Undo, Command.Redo, Command.AddLayer, Command.Duplicate, Command.MergeDown,
                    Command.Transform, Command.Clear, Command.FlipLayerH, Command.FlipLayerV,
                ), onCommand,
            )
            CommandMenu(
                stringResource(Res.string.selection_menu), state,
                listOf(Command.SelectAll, Command.Deselect, Command.Copy, Command.Cut, Command.Paste), onCommand,
            )
            CommandMenu(
                stringResource(Res.string.image_menu), state,
                listOf(
                    Command.Tone, Command.Invert, Command.Grayscale, Command.Blur, Command.CanvasCW, Command.CanvasCCW,
                    Command.ResizeImage, Command.ResizeCanvas, Command.Crop,
                ), onCommand,
            )
            CommandMenu(
                stringResource(Res.string.view_menu), state,
                listOf(
                    Command.ZoomIn, Command.ZoomOut, Command.ActualSize, Command.Fit, Command.RotateLeft,
                    Command.RotateRight, Command.Mirror, Command.Guides, Command.Navigator,
                    Command.PreviousFrame, Command.NextFrame, Command.OnionSkin, Command.OnionSettings,
                    Command.FullScreen, Command.Shortcuts,
                ), onCommand,
            )
            Spacer(Modifier.width(4.dp))
            if (wide) {
                Spacer(Modifier.width(1.dp).height(18.dp).background(RevoTheme.colors.hairline))
                Spacer(Modifier.width(4.dp))
            }
            buttons()
            if (normal) {
                Text(
                    title, modifier = Modifier.weight(1f), color = RevoTheme.colors.subText,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
            }
            layoutButtons()
            if (wide) {
                RevoTextButton(
                    onClick = { onCommand(Command.Export) }, modifier = Modifier.height(34.dp),
                    primary = true, enabled = !state.busy,
                ) {
                    Text(stringResource(Res.string.file_export), fontSize = 12.sp)
                }
            }
            Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
internal fun StudioIntegerSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    update: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(112.dp), fontSize = 13.sp, color = RevoTheme.colors.text)
        RevoSlider(
            value, { update(it.roundToInt().toFloat()) }, Modifier.weight(1f).padding(end = 12.dp), range,
        )
        Text("${value.roundToInt()}$unit", Modifier.width(54.dp), fontSize = 12.sp, color = RevoTheme.colors.text)
    }
}
