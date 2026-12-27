// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.*
import com.reverie.paint.model.workspace.DockItem.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Presets produce ordinary workspaces so dragging, locking, restore slots and export still work. */
enum class StudioLayoutPreset(val title: StringResource, val hint: StringResource) {
    Adaptive(Res.string.layout_adaptive, Res.string.layout_adaptive_hint),
    CanvasFirst(Res.string.layout_canvas, Res.string.layout_canvas_hint),
    LeftHanded(Res.string.layout_left, Res.string.layout_left_hint),
    Floating(Res.string.layout_floating, Res.string.layout_floating_hint);

    fun create(widthDp: Float, heightDp: Float, toolCount: Int = compactTools.size + 1): Workspace {
        val width = widthDp.usableOr(1200f)
        val height = heightDp.usableOr(800f)
        return when (this) {
            Adaptive -> if (width >= 820f && height >= 620f) Workspace.default() else {
                val editors = Tabs(listOf(LAYERS, BRUSH, COLOR))
                val center = Split(true, CANVAS.single(), editors, ratio = .72f)
                val rails = Split(false, TOOLS.single(), SLIDERS.single(), autoSize = true)
                Workspace(Split(false, TOP.single(), Split(true, rails, center, autoSize = true)))
            }
            CanvasFirst -> Workspace.default().hide(BRUSH).hide(LAYERS).hide(COLOR)
            LeftHanded -> Workspace(Adaptive.create(width, height).main.mirrorColumns())
            Floating -> floatingLayout(width, height, toolCount)
        }
    }
}

private fun Float.usableOr(fallback: Float) =
    takeIf { isFinite() && it > 0f }?.coerceAtMost(32768f) ?: fallback

private fun DockNode.mirrorColumns(): DockNode = when {
    this !is Split -> this
    across -> copy(first = second.mirrorColumns(), second = first.mirrorColumns(), ratio = 1f - ratio)
    else -> copy(first = first.mirrorColumns(), second = second.mirrorColumns())
}

private fun floatingLayout(width: Float, height: Float, toolCount: Int): Workspace {
    // Keep the menu docked. Windows are fitted in dp once, then refitted at display time on resize.
    val area = DockRect(0f, 0f, width, height)
    val gap = 12f
    val top = BAR_SIZE + gap
    val available = (height - top - 48f).coerceAtLeast(0f)
    val tools = Rail(TOOLS, vertical = true, lanes = if (available >= 520f) 1 else 2)
    val rows = (toolCount.coerceIn(1, studioToolbar.size + 1) + tools.lanes - 1) / tools.lanes
    val toolsHeight = minOf(available * .45f, 37f + 32f * rows)
    val editors = if (available < 560f) Tabs(listOf(LAYERS, BRUSH, COLOR))
    else Split(false, COLOR.single(), Tabs(listOf(LAYERS, BRUSH)))
    val panelWidth = (width * .25f).coerceIn(260f, 350f)
    fun window(node: DockNode, rect: DockRect) = DockWindow(node, rect.fit(node, area))
    return Workspace(
        main = Split(false, TOP.single(), CANVAS.single()),
        windows = listOf(
            window(tools, DockRect(gap, top, tools.thickness, toolsHeight)),
            window(
                SLIDERS.single(),
                DockRect(gap, top + toolsHeight + gap, tools.thickness,
                    (available - toolsHeight - gap).coerceAtLeast(0f)),
            ),
            window(editors, DockRect(width - gap - panelWidth, top, panelWidth, available)),
        ),
    )
}

/** Lock changes apply immediately. Selecting a preset is a draft until the user presses Apply. */
@Composable
fun StudioLayouts(
    workspace: Workspace,
    onWorkspaceChange: (Workspace) -> Unit,
    onImport: () -> Unit,
    onExport: (Workspace) -> Unit,
    onDismiss: () -> Unit,
    style: StudioLayoutStyle = StudioLayoutStyle(),
    onStyleChange: (StudioLayoutStyle) -> Unit = {},
) {
    var draft by remember(style) { mutableStateOf(style) }
    val studio = draft.mode == WorkspaceMode.STUDIO
    val container = LocalWindowInfo.current.containerSize
    val scale = LocalDensity.current.density
    val toolCount = style.pinnedTools.size + 1
    val layouts = remember(container, scale, toolCount) {
        val width = (container.width / scale).usableOr(1200f)
        val height = (container.height / scale).usableOr(800f)
        StudioLayoutPreset.entries.associateWith { preset ->
            DockGeometry(preset.create(width, height, toolCount), width, height, rails = RailMetrics(toolCount))
        }
    }
    val locked = workspace.locked
    var choice by remember(workspace, layouts) { mutableStateOf<StudioLayoutPreset?>(null) }
    val selection = choice ?: layouts.entries.find { it.value.workspace == workspace.copy(locked = false) }?.key
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismiss, maxWidth = 620.dp) {
        // Keep the actions in reach while the presets scroll. In very short windows the
        // footer itself can wrap, so let the whole dialog scroll instead of starving the list.
        val scrollAll = container.height / scale < 360f
        val scroll = rememberScrollState()
        Column(
            if (scrollAll) Modifier.verticalScroll(scroll) else Modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(Res.string.layout_presets), color = colors.text,
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            )
            Column(
                if (scrollAll) Modifier else Modifier.weight(1f, fill = false).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StudioStyleOptions(draft) { draft = it }
                if (studio) {
                    RevoSettingRow(
                        stringResource(if (locked) Res.string.layout_locked else Res.string.layout_unlocked),
                        Modifier.toggleable(locked, role = Role.Switch) {
                            onWorkspaceChange(workspace.copy(locked = it))
                        },
                    ) { RevoSwitch(locked, onCheckedChange = null) }
                    if (locked) {
                        Text(stringResource(Res.string.layout_lock_hint), color = colors.subText, fontSize = 13.sp)
                    }
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for ((preset, geometry) in layouts) {
                            val selected = selection == preset
                            RevoListItem(
                                headline = stringResource(preset.title),
                                supportingText = stringResource(preset.hint),
                                modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                                    .background(if (selected) colors.panelHi else colors.panel)
                                    .selectable(selected, enabled = !locked, role = Role.RadioButton) {
                                        choice = preset
                                    },
                                leadingContent = { LayoutPreview(geometry) },
                                trailingContent = { RevoRadioButton(selected, onClick = null, enabled = !locked) },
                            )
                        }
                    }
                }
            }
            RevoDivider()
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (studio && style.mode == WorkspaceMode.STUDIO) {
                    RevoTextButton({
                        onDismiss()
                        onImport()
                    }, enabled = !locked) { Text(stringResource(Res.string.layout_import)) }
                    RevoTextButton({
                        onDismiss()
                        onExport(workspace)
                    }) { Text(stringResource(Res.string.layout_export)) }
                }
                Spacer(Modifier.weight(1f))
                RevoTextButton(onDismiss) { Text(stringResource(Res.string.layout_close)) }
                val preset = choice?.takeIf { studio && !locked }?.let { layouts.getValue(it).workspace }
                RevoButton({
                    onDismiss()
                    if (preset != null && preset != workspace) onWorkspaceChange(preset)
                    if (draft != style) onStyleChange(draft)
                }, enabled = draft != style || (preset != null && preset != workspace)) {
                    Text(stringResource(Res.string.layout_apply))
                }
            }
        }
    }
}

@Composable
private fun LayoutPreview(geometry: DockGeometry) {
    val colors = RevoTheme.colors
    Canvas(Modifier.size(74.dp, 48.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.xs)).background(colors.bg)) {
        val sx = size.width / geometry.width
        val sy = size.height / geometry.height
        val inset = .55.dp.toPx()
        for (cell in geometry.cells) {
            val (x, y, w, h) = cell.bounds
            val fill = when {
                CANVAS in cell.node.items -> colors.accent.copy(alpha = .18f)
                cell.node is Rail -> colors.accent
                else -> colors.subText
            }
            drawRect(
                fill, Offset(x * sx + inset, y * sy + inset),
                Size((w * sx - 2 * inset).coerceAtLeast(1f), (h * sy - 2 * inset).coerceAtLeast(1f)),
            )
        }
    }
}
