/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.PaintingTopBarContent
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.workspace.StudioTopAction
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.collab.CollabStatusButton
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.PaintCornerShape
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/**
 * Top operation bar
 */
@Composable
fun TopBar(
    modifier: Modifier = Modifier,
    opacity: Float = 1.0f,
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    isFloating: Boolean = false,
    isVertical: Boolean = false,
    onBack: () -> Unit,
    onRotateCw: () -> Unit,
    onRotateCcw: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onLayers: () -> Unit,
    onSettings: () -> Unit,
    onGuides: () -> Unit = {},
    onUndo: () -> Unit = { vm.undoFromPanel() },
    onRedo: () -> Unit = { vm.redoFromPanel() },
    embedded: Boolean = false,
) = PaintingRevoTheme(vm) {
    val context = LocalContext.current
    val corners = RevoTheme.corners
    val shape = if (embedded) {
        androidx.compose.ui.graphics.RectangleShape
    } else if (isFloating) {
        PaintCornerShape(corners.card)
    } else if (vm.leftHandMode) {
        PaintCornerShape(bottomEnd = corners.lg)
    } else {
        PaintCornerShape(bottomStart = corners.lg)
    }

    val sizeModifier = if (isFloating) {
        if (isVertical) Modifier.width(36.dp) else Modifier.height(36.dp)
    } else {
        Modifier
    }

    val contentModifier = modifier
        .then(sizeModifier)
        // 顶栏真实屏幕边界 (root 坐标) 回写 ViewModel, 供 CanvasTouchView 做前缓冲的 UI 避让
        .then(if (embedded) Modifier else Modifier.reportUiSlot(vm, UiPanelSlot.TOP_BAR))
        .pointerHoverIcon(
            if (vm.tabletSystemPointerHidden) {
                com.reverie.paint.ui.theme.systemNullPointerIcon(context)
            } else {
                com.reverie.paint.ui.theme.systemDefaultPointerIcon(context)
            },
            overrideDescendants = true,
        )
        .clip(shape)
        .then(
            if (vm.blurBackground && hazeState != null) {
                Modifier.hazeEffect(
                    state = hazeState,
                    style = Glass.barStyle(if (opacity >= 0.99f) 0.90f else opacity),
                )
            } else {
                Modifier.background(RevoTheme.colors.panel.copy(alpha = opacity))
            }
        )
        .glassBorder(shape)
        .padding(horizontal = if (isVertical) 2.dp else 4.dp, vertical = if (isVertical) 4.dp else 2.dp)

    val actions = when {
        embedded -> vm.floatingUiConfig.topBarActionIds.ifEmpty { studioActions }
        isFloating -> vm.floatingUiConfig.topBarActionIds
        else -> emptyList()
    }
    PaintingTopBarContent(
        contentModifier, isVertical, embedded, actions,
        history = { HistoryButtons(vm, onUndo, onRedo) },
        button = { TopBarActionButton(vm, it) },
        panels = { PanelButtons(vm, onLayers, onSettings, onBack, compact = isVertical) },
    )
}

internal val studioActions = StudioTopAction.entries.map { it.id }

@Composable
private fun HistoryButtons(vm: PaintViewModel, onUndo: () -> Unit, onRedo: () -> Unit) {
    // 变换期间撤销可安全取消变形，重做仍置灰。
    val blocked = vm.isHistoryBlockedByTransform
    PaintingIconButton(
        R.drawable.ic_undo,
        stringResource(R.string.common_undo),
        onUndo,
        enabled = !blocked || vm.transformSession.cancelHook != null,
    )
    PaintingIconButton(R.drawable.ic_redo, stringResource(R.string.common_redo), onRedo, enabled = !blocked)
}

@Composable
private fun PanelButtons(
    vm: PaintViewModel,
    onLayers: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
    compact: Boolean,
) {
    if (vm.anim.enabled) {
        val open = vm.timelineVisible
        PaintingIconButton(
            R.drawable.ic_clock,
            stringResource(if (open) R.string.anim_collapse_timeline else R.string.anim_expand_timeline),
            onClick = vm::toggleTimeline,
            selected = open,
        )
    }
    if (vm.collab.isActive) CollabStatusButton(vm = vm, compact = compact)
    PaintingIconButton(R.drawable.ic_layers, stringResource(R.string.layer_title), onLayers)
    PaintingIconButton(R.drawable.ic_settings, stringResource(R.string.common_settings), onSettings)
    PaintingIconButton(R.drawable.ic_x, stringResource(R.string.common_close), onBack)
}

@Composable
private fun TopBarActionButton(vm: PaintViewModel, id: String) {
    val title = topBarActionTitle(vm, id)
    val action = QuickAction.fromId(id)
    RevoIconButton(
        description = title ?: id,
        onClick = { vm.executeQuickActionById(id) },
        enabled = title != null,
        selected = action != null && vm.isQuickActionActivated(action),
        size = 32.dp,
    ) { tint, size ->
        TopBarActionGlyph(vm, id, title ?: id, tint, size)
    }
}
