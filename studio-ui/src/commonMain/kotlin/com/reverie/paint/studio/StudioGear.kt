// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.home.SettingsSubPage
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class GearInfo(val metadata: RasterMetadata, val created: String, val heap: String)

/** The host reads document stats on the engine queue and owns all platform file pickers. */
class StudioGearHost(
    val info: ((GearInfo) -> Unit) -> Unit,
    val edit: (LayerEdit) -> Unit,
    val export: (String) -> Unit,
    val settings: (SettingsSubPage) -> Unit,
    val openMemory: () -> Unit,
    val flipCanvas: (horizontal: Boolean) -> Unit,
)

val LocalStudioGear = staticCompositionLocalOf<StudioGearHost?> { null }

/** A floating toolbar may sit on any edge. Prefer the side with room and clamp inside the window. */
internal class GearPosition(private val inset: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val anchor = anchorBounds
        val maxX = (windowSize.width - popupContentSize.width - inset).coerceAtLeast(0)
        val maxY = (windowSize.height - popupContentSize.height - inset).coerceAtLeast(0)
        val x = when {
            anchor.right >= windowSize.width - 8 * inset -> maxX
            anchor.left <= 8 * inset -> inset
            anchor.center.x < windowSize.width / 2 -> anchor.left
            else -> anchor.right - popupContentSize.width
        }
        val below = anchor.bottom + inset
        val above = anchor.top - popupContentSize.height - inset
        val y = if (below <= maxY || anchor.center.y < windowSize.height / 2) below else above
        return IntOffset(x.coerceIn(minOf(maxX, inset), maxX), y.coerceIn(minOf(maxY, inset), maxY))
    }
}

@Composable
internal fun StudioGearPopup(
    state: StudioState,
    host: StudioGearHost,
    execute: (Command) -> Unit,
    dismiss: () -> Unit,
    more: () -> Unit,
) {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val position = remember(density) { GearPosition(with(density) { 8.dp.roundToPx() }) }
    val width = with(density) { (window.width.toDp() - 24.dp).coerceIn(1.dp, 350.dp) }
    val height = with(density) { (window.height.toDp() - 60.dp).coerceAtLeast(1.dp) }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true),
    ) {
        val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
        StudioGearPanel(
            state, host, execute, dismiss, more,
            Modifier.width(width).heightIn(max = height).clip(shape)
                .background(RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity))
                .glassBorder(shape).padding(12.dp),
        )
    }
}

@Composable
internal fun StudioGearPanel(
    state: StudioState,
    host: StudioGearHost,
    execute: (Command) -> Unit,
    dismiss: () -> Unit,
    more: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableStateOf(SettingsTab.CANVAS) }
    var info by remember(host) { mutableStateOf<GearInfo?>(null) }
    LaunchedEffect(host) { host.info { info = it } }
    fun run(command: Command) {
        if (state.available(command)) {
            dismiss()
            execute(command)
        }
    }
    Column(modifier) {
        PaintingSettingsTabs(tab, { tab = it }, trailing = {
            ActionIcon(Icons.Rounded.MoreVert, stringResource(Res.string.plugin_more_actions), onClick = more)
        }) { page ->
            when (page) {
                SettingsTab.CANVAS -> StudioCanvasPage(state, info, ::run, openTimeline = {
                    dismiss()
                    state.showPanel(DockItem.TIMELINE)
                }, openMemory = {
                    dismiss()
                    host.openMemory()
                }, flipCanvas = { horizontal ->
                    dismiss()
                    host.flipCanvas(horizontal)
                }) { change ->
                    dismiss()
                    host.edit(change)
                }
                SettingsTab.EXPORT -> StudioExportPage(state, ::run, dismiss) { format ->
                    dismiss()
                    host.export(format)
                }
                SettingsTab.SETTINGS -> StudioGearSettings(state, ::run, replay = {
                    dismiss()
                    state.startOnboarding()
                }) { subPage ->
                    dismiss()
                    host.settings(subPage)
                }
            }
        }
    }
}

@Composable
private fun drawingDuration(seconds: Long): String {
    val hours = seconds / 3600
    val mins = seconds / 60 % 60
    val secs = seconds % 60
    return when {
        hours > 0 -> stringResource(Res.string.duration_hours_mins, hours, mins.toString().padStart(2, '0'))
        mins > 0 -> stringResource(Res.string.duration_mins_secs, mins, secs.toString().padStart(2, '0'))
        else -> stringResource(Res.string.duration_secs, secs)
    }
}

@Composable
private fun StudioCanvasPage(
    state: StudioState, info: GearInfo?, execute: (Command) -> Unit,
    openTimeline: () -> Unit, openMemory: () -> Unit, flipCanvas: (Boolean) -> Unit, edit: (LayerEdit) -> Unit,
) {
    val doc = state.document
    @Composable
    fun RowScope.action(icon: DrawableResource, title: StringResource, command: Command, active: Boolean = false) {
        CanvasActionTile(
            painterResource(icon), stringResource(title), { execute(command) }, Modifier.weight(1f),
            active = active, enabled = state.available(command),
            onLongClick = when (command) {
                Command.Mirror -> ({ flipCanvas(true) })
                Command.FlipVertical -> ({ flipCanvas(false) })
                else -> null
            },
        )
    }
    PaintingPanelScroll {
        val stats = info?.metadata
        val size = "${doc.width} × ${doc.height}" + (stats?.dpi?.let { " ($it PPI)" } ?: "")
        PaintingCanvasSpecs(
            info?.created.orEmpty(), size, stats?.strokeCount ?: 0, doc.layers.size,
            stats?.elapsedSeconds?.let { drawingDuration(it) }.orEmpty(),
            stringResource(Res.string.gear_jvm_heap), info?.heap.orEmpty(),
            openMemory = openMemory.takeIf { info != null && !state.busy },
        )
        PaintingCanvasGroup(stringResource(Res.string.canvas_group_project)) {
            action(Res.drawable.ic_save, Res.string.common_save, Command.Save)
            action(Res.drawable.ic_save_as, Res.string.canvas_action_save_as, Command.SaveAs)
            action(Res.drawable.ic_image, Res.string.canvas_action_import_image, Command.ImportLayer)
            val stamp = stringResource(Res.string.layer_default_stamp)
            val canStamp = !state.busy && doc.canInsertAt(doc.active)
            CanvasActionTile(
                painterResource(Res.drawable.ic_stamp), stringResource(Res.string.canvas_action_stamp),
                { edit(LayerEdit.Node(doc.active, NodeAction.StampVisible, name = stamp)) },
                Modifier.weight(1f), enabled = canStamp,
            )
        }
        PaintingCanvasGroup(stringResource(Res.string.canvas_group_transform)) {
            action(Res.drawable.ic_canvas_resize, Res.string.canvas_action_resize, Command.ResizeCanvas)
            action(
                Res.drawable.ic_flip_horizontal, Res.string.canvas_action_flip_h,
                Command.Mirror, state.viewport.mirrored,
            )
            action(
                Res.drawable.ic_flip_vertical, Res.string.canvas_action_flip_v,
                Command.FlipVertical, state.viewport.flippedY,
            )
            action(Res.drawable.ic_image_adjust, Res.string.canvas_action_filters, Command.Filters)
        }
        Row(Modifier.fillMaxWidth()) {
            action(Res.drawable.ic_clock, Res.string.settings_auto_save_history, Command.Recovery)
            if (state.animation.onEdit != null) {
                CanvasActionTile(
                    painterResource(Res.drawable.ic_play), stringResource(Res.string.timeline_panel), openTimeline,
                    Modifier.weight(1f), enabled = !state.busy,
                )
            }
        }
    }
}
