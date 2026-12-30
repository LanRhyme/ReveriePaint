// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.StudioTopAction
import com.reverie.paint.model.workspace.StudioTopAction.*
import com.reverie.paint.model.workspace.topBarActions
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*

private val commandGroups = linkedMapOf(
    Res.string.file_menu to listOf(
        Command.New, Command.Open, Command.Recent, Command.Recovery, Command.Reference,
        Command.ImportLayer, Command.Animation,
        Command.Save, Command.SaveAs, Command.SaveTemplate, Command.Export,
        Command.Properties, Command.Home, Command.Close,
    ),
    Res.string.edit_menu to listOf(
        Command.Undo, Command.Redo, Command.AddLayer, Command.Duplicate, Command.MergeDown,
        Command.Transform, Command.Clear, Command.FlipLayerH, Command.FlipLayerV, Command.ComicPanels,
    ),
    Res.string.selection_menu to listOf(
        Command.SelectAll, Command.Deselect, Command.InvertSelection, Command.Copy, Command.Cut, Command.Paste,
    ),
    Res.string.image_menu to listOf(
        Command.Filters, Command.Tone, Command.FilterCurves, Command.Invert, Command.Grayscale, Command.Blur,
        Command.CanvasCW, Command.CanvasCCW,
        Command.ResizeImage, Command.ResizeCanvas, Command.Crop,
    ),
    Res.string.view_menu to listOf(
        Command.ZoomIn, Command.ZoomOut, Command.ActualSize, Command.Fit, Command.RotateLeft,
        Command.RotateRight, Command.RotateQuarterLeft, Command.RotateQuarterRight, Command.ResetRotation,
        Command.Mirror, Command.FlipVertical, Command.LockView, Command.Guides, Command.Navigator,
        Command.FirstFrame, Command.PreviousFrame, Command.NextFrame, Command.LastFrame,
        Command.PlayPause, Command.CyclePlayback, Command.OnionSkin, Command.OnionSettings,
        Command.ZenMode, Command.FullScreen, Command.Shortcuts,
    ),
)

internal data class StudioButton(val action: StudioAction, val icon: DrawableResource)

internal val studioButtons = buildMap {
    for (item in StudioTopAction.entries) {
        val button = when (item) {
            RESET_VIEW -> StudioButton(Command.Fit, Res.drawable.ic_focus_view)
            ZOOM_OUT -> StudioButton(Command.ZoomOut, Res.drawable.ic_zoom_out)
            ZOOM_IN -> StudioButton(Command.ZoomIn, Res.drawable.ic_zoom_in)
            ROTATE_CCW -> StudioButton(Command.RotateLeft, Res.drawable.ic_rotate_ccw)
            ROTATE_CW -> StudioButton(Command.RotateRight, Res.drawable.ic_rotate_cw)
            FLIP_H -> StudioButton(Command.Mirror, Res.drawable.ic_flip_horizontal)
            FLIP_V -> StudioButton(Command.FlipVertical, Res.drawable.ic_flip_vertical)
            LOCK_VIEW -> StudioButton(Command.LockView, Res.drawable.ic_lock)
            PICK_COLOR -> StudioButton(StudioTool.Picker, Res.drawable.ic_picker)
            SWAP_COLOR -> StudioButton(InkAction.Swap, Res.drawable.ic_swap_colors)
            NEW_LAYER -> StudioButton(Command.AddLayer, Res.drawable.ic_square_plus)
        }
        put(item.id, button)
    }
}

/** IDs match the Android quick-action catalog. Offer only actions with real desktop handlers. */
internal val topBarButtons = buildMap {
    put("cut", StudioButton(Command.Cut, Res.drawable.ic_cut))
    put("copy", StudioButton(Command.Copy, Res.drawable.ic_copy))
    put("paste", StudioButton(Command.Paste, Res.drawable.ic_paste))
    putAll(studioButtons)
    put("brush_size_inc", StudioButton(InkAction.Larger, Res.drawable.ic_plus))
    put("brush_size_dec", StudioButton(InkAction.Smaller, Res.drawable.ic_minus))
    put("duplicate_layer", StudioButton(Command.Duplicate, Res.drawable.ic_copy))
    put("merge_down", StudioButton(Command.MergeDown, Res.drawable.ic_merge_down))
    put("clear_layer", StudioButton(Command.Clear, Res.drawable.ic_clear_layer))
    put("pan", StudioButton(StudioTool.Hand, Res.drawable.ic_hand))
    put("select_all", StudioButton(Command.SelectAll, Res.drawable.ic_select))
    put("deselect", StudioButton(Command.Deselect, Res.drawable.ic_deselect))
    put("invert_selection", StudioButton(Command.InvertSelection, Res.drawable.ic_invert_selection))
    put("save_document", StudioButton(Command.Save, Res.drawable.ic_save))
    put("save_document_as", StudioButton(Command.SaveAs, Res.drawable.ic_save_as))
    put("tool_transform", StudioButton(Command.Transform, Res.drawable.ic_tf_standard))
    put("tool_brush", StudioButton(StudioTool.Brush, Res.drawable.ic_brush))
    put("tool_eraser", StudioButton(StudioTool.Eraser, Res.drawable.ic_eraser))
    put("tool_text", StudioButton(StudioTool.Text, Res.drawable.ic_text))
    put("tool_shapes", StudioButton(InkAction.Shapes, Res.drawable.ic_shapes))
    put("tool_smudge", StudioButton(StudioTool.Smudge, Res.drawable.ic_finger_smudge))
    put("tool_fill", StudioButton(StudioTool.Fill, Res.drawable.ic_fill))
    put("tool_enclose_fill", StudioButton(StudioTool.EncloseFill, Res.drawable.ic_enclose_fill))
}

/** Ignore stale plugin IDs and never duplicate a key in the scrollable action list. */
fun supportedTopBarActions(ids: List<String>): List<String> =
    ids.map { it.trim() }.filter { it in topBarButtons }.distinct()

@Composable
internal fun PaintingToolbar(
    state: StudioState,
    vertical: Boolean,
    title: String,
    logo: Painter,
    execute: (Command) -> Unit,
    onLayerEdit: (LayerEdit) -> Unit,
) {
    @Composable
    fun button(action: StudioAction, icon: DrawableResource) {
        val label = stringResource(action.title)
        val key = state.shortcuts.primary(action)
        ActionIcon(
            vectorResource(icon), if (key.isEmpty()) label else "$label  ($key)",
            enabled = if (action is Command) state.available(action) else !state.busy,
            selected = when (action) {
                Command.Mirror -> state.viewport.mirrored
                Command.FlipVertical -> state.viewport.flippedY
                Command.LockView -> state.viewport.locked
                InkAction.Shapes -> state.tool.shapeType != null
                is StudioTool -> state.tool == action
                else -> null
            },
            placement = if (vertical) RevoTooltipPlacement.End else RevoTooltipPlacement.Below,
        ) { state.activate(action, execute) }
    }
    PaintingTopBarContent(
        Modifier.fillMaxSize().railBorder(state.studio), vertical, state.studio,
        state.style.mode.topBarActions(state.style.floating),
        history = {
            button(Command.Undo, Res.drawable.ic_undo)
            button(Command.Redo, Res.drawable.ic_redo)
        },
        button = { id -> topBarButtons[id]?.let { button(it.action, it.icon) } },
        panels = {
            val layers = DockItem.LAYERS
            QuickEditor(
                state, layers, vectorResource(Res.drawable.ic_layers), stringResource(Res.string.panel_layers),
            ) {
                StudioLayers(state, execute, onLayerEdit)
            }
            WorkspaceMenu(state, execute, title, logo)
            button(Command.Home, Res.drawable.ic_x)
        },
    )
}

@Composable
internal fun WorkspaceMenu(
    state: StudioState, execute: (Command) -> Unit, title: String, logo: Painter,
) {
    val labels = studioPanelLabels()
    val workspace = state.workspace
    val locked = state.studio && workspace.locked
    val host = LocalStudioGear.current
    var showGear by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf<StringResource?>(null) }
    var importMedia by remember(state) { mutableStateOf<TimelineMediaRequest?>(null) }
    var storyboard by remember(state) { mutableStateOf(false) }
    var audio by remember(state) { mutableStateOf<TimelineAudioTracks?>(null) }
    fun run(command: Command) {
        open = false
        execute(command)
    }
    fun showMenu() {
        if (!state.studio) {
            state.guidePanelOpen = false
            state.overlay?.let { state.showPanel(it, open = false) }
        }
        group = null
        if (host == null) open = true else showGear = true
    }
    DisposableEffect(state, host) {
        val show = ::showMenu
        state.openWorkspaceMenu = show
        onDispose { if (state.openWorkspaceMenu === show) state.openWorkspaceMenu = null }
    }
    Box {
        ActionIcon(
            vectorResource(Res.drawable.ic_settings), stringResource(Res.string.layout_menu),
            enabled = !state.busy, placement = RevoTooltipPlacement.Below,
        ) { showMenu() }
        importMedia?.let { request -> TimelineMediaDialog(state, request) { importMedia = null } }
        if (storyboard) StoryboardDialog(state) { storyboard = false }
        audio?.let { tracks -> TimelineAudioDialog(state, tracks) { audio = null } }
        if (open || importMedia != null || storyboard || audio != null || (showGear && host != null)) {
            DisposableEffect(state) {
                state.workspaceMenuOpen = true
                onDispose { state.workspaceMenuOpen = false }
            }
        }
        if (showGear && host != null) {
            StudioGearPopup(state, host, execute, dismiss = { showGear = false }) {
                showGear = false
                open = true
            }
        }
        RevoDropdownMenu(open, { open = false }, minWidth = 234.dp) {
            val section = group
            if (section != null) {
                RevoDropdownMenuItem(
                    stringResource(section), onClick = { group = null },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(16.dp)) },
                )
                if (section == Res.string.selection_menu) {
                    for (tool in StudioTool.entries.filter { it.selects }) {
                        RevoDropdownMenuItem(
                            text = stringResource(tool.title), enabled = !state.busy,
                            leadingIcon = { Icon(tool.icon, null, Modifier.size(16.dp)) },
                            trailingIcon = {
                                Text(state.shortcuts.primary(tool), color = RevoTheme.colors.subText, fontSize = 11.sp)
                            },
                            onClick = { open = false; state.tool = tool },
                        )
                    }
                }
                for (command in commandGroups.getValue(section)) {
                    val animation = command == Command.Animation
                    if (animation && state.animation.onEdit != null) {
                        val tools = TimelineTools(state.document, state.animation.timeline)
                        if (tools.track == null && tools.marker == null) {
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.timeline_enable),
                                enabled = state.timelineReady() && tools.enable() != null,
                                onClick = {
                                    open = false
                                    if (tools.dispatch(state, tools.enable())) state.showPanel(DockItem.TIMELINE)
                                },
                            )
                        }
                        if (state.animation.onImportStoryboard != null || tools.timeline?.storyboard != null) {
                            val title = if (tools.timeline?.storyboard == null) Res.string.srt_import_title
                                else Res.string.storyboard_title
                            RevoDropdownMenuItem(
                                text = stringResource(title), enabled = state.timelineReady(),
                                onClick = { open = false; storyboard = true },
                            )
                        }
                        val timeline = tools.timeline
                        if (timeline != null &&
                            (state.animation.onImportAudio != null || timeline.audio.isNotEmpty())
                        ) {
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.anim_audio_menu), enabled = state.timelineReady(),
                                onClick = { open = false; audio = TimelineAudioTracks(tools) },
                            )
                        }
                        state.animation.onImportMedia?.let { callback ->
                            val request = TimelineMediaRequest(tools, callback)
                            RevoDropdownMenuItem(
                                text = stringResource(Res.string.timeline_media_title), enabled = request.ready(state),
                                onClick = { open = false; importMedia = request },
                            )
                        }
                    }
                    val name = if (animation && state.animation.timeline != null) Res.string.timeline_preview
                        else command.title
                    RevoDropdownMenuItem(
                        text = stringResource(name), enabled = state.available(command),
                        trailingIcon = {
                            Text(state.shortcuts.primary(command), color = RevoTheme.colors.subText, fontSize = 11.sp)
                        },
                        onClick = { run(command) },
                    )
                }
            } else {
                RevoDropdownMenuItem(
                    stringResource(Res.string.layout_presets), onClick = { run(Command.Layouts) },
                    leadingIcon = { Icon(Icons.Rounded.DashboardCustomize, null, Modifier.size(18.dp)) },
                )
                RevoDropdownMenuItem(
                    stringResource(Res.string.settings_title), onClick = { run(Command.Settings) },
                    leadingIcon = { Icon(vectorResource(Res.drawable.ic_settings), null, Modifier.size(18.dp)) },
                )
                for (category in commandGroups.keys) {
                    RevoDropdownMenuItem(
                        stringResource(category), onClick = { group = category },
                        leadingIcon = {
                            if (category == Res.string.file_menu) Image(logo, title, Modifier.size(18.dp))
                        },
                        trailingIcon = { Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp)) },
                    )
                }
                RevoDropdownMenuItem(
                    stringResource(if (state.dark) Res.string.light_theme else Res.string.dark_theme),
                    onClick = {
                        state.appearance.followSystem = false
                        state.dark = !state.dark
                        open = false
                    },
                    leadingIcon = {
                        Icon(if (state.dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, null,
                            Modifier.size(18.dp))
                    },
                )
                if (state.studio) {
                    RevoDropdownMenuItem(
                        stringResource(if (locked) Res.string.unlock_layout else Res.string.lock_layout),
                        onClick = { open = false; state.workspace = workspace.copy(locked = !locked) },
                        leadingIcon = { Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp)) },
                    )
                }
                labels.forEach { (item, label) ->
                    if (item == DockItem.CANVAS || !state.studio && item.toolbar) return@forEach
                    val active = state.panelVisible(item)
                    RevoDropdownMenuItem(
                        label, selected = active, enabled = !locked || !active && item in workspace.items,
                        onClick = { open = false; state.showPanel(item, !active) },
                    )
                }
                RevoDropdownMenuItem(
                    stringResource(Res.string.reset_layout), enabled = !locked,
                    onClick = { open = false; state.resetLayout() },
                )
            }
        }
    }
}
