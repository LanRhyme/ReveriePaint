/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.glassBorder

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
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shape = if (isFloating) {
        Theme.cornerShape(18.dp)
    } else if (vm.leftHandMode) {
        androidx.compose.foundation.shape.RoundedCornerShape(bottomEnd = Theme.corner(16.dp))
    } else {
        androidx.compose.foundation.shape.RoundedCornerShape(bottomStart = Theme.corner(16.dp))
    }

    val sizeModifier = if (isFloating) {
        if (isVertical) Modifier.width(36.dp) else Modifier.height(36.dp)
    } else {
        Modifier
    }

    val contentModifier = modifier
        .then(sizeModifier)
        // 顶栏真实屏幕边界 (root 坐标) 回写 ViewModel, 供 CanvasTouchView 做前缓冲的 UI 避让
        .reportUiSlot(vm, UiPanelSlot.TOP_BAR)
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
                Modifier.background(Morandi.panel.copy(alpha = opacity))
            }
        )
        .glassBorder(shape)
        .padding(horizontal = if (isVertical) 2.dp else 4.dp, vertical = if (isVertical) 4.dp else 2.dp)

    if (isVertical) {
        androidx.compose.foundation.layout.Column(
            modifier = contentModifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 变换期间撤销会安全取消当前变形并退出; 重做无对应语义仍置灰
            ReIconButton(
                R.drawable.ic_undo, stringResource(R.string.common_undo), onUndo,
                modifier = Modifier.size(32.dp),
                enabled = !vm.isHistoryBlockedByTransform || vm.transformSession.cancelHook != null,
            )
            ReIconButton(
                R.drawable.ic_redo, stringResource(R.string.common_redo), onRedo,
                modifier = Modifier.size(32.dp), enabled = !vm.isHistoryBlockedByTransform,
            )
            if (isFloating && vm.floatingUiConfig.topBarActionIds.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(vm.floatingUiConfig.topBarActionIds, key = { it }) { id ->
                        TopBarActionButton(vm, id)
                    }
                }
            }
            if (vm.anim.enabled) {
                ReIconButton(
                    R.drawable.ic_clock,
                    if (vm.anim.panelOpen) stringResource(R.string.anim_collapse_timeline) else stringResource(R.string.anim_expand_timeline),
                    { vm.anim.panelOpen = !vm.anim.panelOpen },
                    selected = vm.anim.panelOpen,
                    modifier = Modifier.size(32.dp),
                )
            }
            if (vm.collab.isActive) {
                com.reverie.paint.ui.painting.collab.CollabStatusButton(vm = vm, compact = true)
            }
            ReIconButton(R.drawable.ic_layers, stringResource(R.string.layer_title), onLayers, modifier = Modifier.size(32.dp))
            ReIconButton(R.drawable.ic_settings, stringResource(R.string.common_settings), onSettings, modifier = Modifier.size(32.dp))
            ReIconButton(R.drawable.ic_x, stringResource(R.string.common_close), onBack, modifier = Modifier.size(32.dp))
        }
    } else {
        Row(
            modifier = contentModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 变换期间撤销会安全取消当前变形并退出; 重做无对应语义仍置灰
            ReIconButton(
                R.drawable.ic_undo, stringResource(R.string.common_undo), onUndo,
                modifier = Modifier.size(32.dp),
                enabled = !vm.isHistoryBlockedByTransform || vm.transformSession.cancelHook != null,
            )
            ReIconButton(
                R.drawable.ic_redo, stringResource(R.string.common_redo), onRedo,
                modifier = Modifier.size(32.dp), enabled = !vm.isHistoryBlockedByTransform,
            )
            if (isFloating && vm.floatingUiConfig.topBarActionIds.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(vm.floatingUiConfig.topBarActionIds, key = { it }) { id ->
                        TopBarActionButton(vm, id)
                    }
                }
            }
            if (vm.anim.enabled) {
                ReIconButton(
                    R.drawable.ic_clock,
                    if (vm.anim.panelOpen) stringResource(R.string.anim_collapse_timeline) else stringResource(R.string.anim_expand_timeline),
                    { vm.anim.panelOpen = !vm.anim.panelOpen },
                    selected = vm.anim.panelOpen,
                    modifier = Modifier.size(32.dp),
                )
            }
            if (vm.collab.isActive) {
                com.reverie.paint.ui.painting.collab.CollabStatusButton(vm = vm, compact = false)
            }
            ReIconButton(R.drawable.ic_layers, stringResource(R.string.layer_title), onLayers, modifier = Modifier.size(32.dp))
            ReIconButton(R.drawable.ic_settings, stringResource(R.string.common_settings), onSettings, modifier = Modifier.size(32.dp))
            ReIconButton(R.drawable.ic_x, stringResource(R.string.common_close), onBack, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun TopBarActionButton(vm: PaintViewModel, id: String) {
    val title = topBarActionTitle(vm, id)
    val action = QuickAction.fromId(id)
    ReIconButton(
        desc = title ?: id,
        onTap = { vm.executeQuickActionById(id) },
        enabled = title != null,
        selected = action != null && vm.isQuickActionActivated(action),
        modifier = Modifier.size(32.dp),
    ) { tint, size ->
        TopBarActionGlyph(vm, id, title ?: id, tint, size)
    }
}
