// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.dialog

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.WorkspaceSetupContent
import com.reverie.paint.R
import com.reverie.paint.core.DeviceUtils
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.keepWorkspaceSetup
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.studio.ShaderPreference
import com.reverie.paint.studio.rememberSetupBackdrop
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.TopBarActions
import com.reverie.paint.model.WorkspaceSetupStage
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.painting.FloatingLayoutConfigDialog
import top.reverienook.revo.ui.*

private val floatingDraftSaver = listSaver<FloatingUiConfig, Any>(
    save = {
        listOf(
            it.enabled, it.topBarPosition.edge, it.topBarPosition.alignment,
            it.toolRailPosition.edge, it.toolRailPosition.alignment,
            it.sliderRailPosition.edge, it.sliderRailPosition.alignment,
            it.marginDp, it.scale, it.topBarActionIds.joinToString(","), it.panelOrder.joinToString(","),
        )
    },
    restore = {
        FloatingUiConfig(
            enabled = it[0] as Boolean,
            topBarPosition = PanelPosition(it[1] as PanelEdge, it[2] as PanelAlignment),
            toolRailPosition = PanelPosition(it[3] as PanelEdge, it[4] as PanelAlignment),
            sliderRailPosition = PanelPosition(it[5] as PanelEdge, it[6] as PanelAlignment),
            marginDp = it[7] as Int, scale = it[8] as Float,
            topBarActionIds = TopBarActions.restore(it[9] as String),
            panelOrder = (it[10] as String).split(","),
        )
    },
)

/** Keep the entire first-run draft local until the user confirms, including across configuration changes. */
@Composable
fun WorkspaceSetupDialog(
    vm: PaintViewModel,
    onComplete: (Boolean, Boolean, Float, Float, WorkspaceMode, FloatingUiConfig) -> Unit,
) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    val upgrade = vm.workspaceSetupStage == WorkspaceSetupStage.UPGRADE
    var floating by rememberSaveable(stateSaver = floatingDraftSaver) { mutableStateOf(vm.floatingUiConfig) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val expectedFrameMs = remember(context) { 1000f / DeviceUtils.displayRefreshRateHz(context) }
    val backdrop = rememberSetupBackdrop(
        vm.homeShaderEnabled, expectedFrameMs, upgrade, vm.homeShaderPrecheckRecommended,
    )

    PaintInputDialog(onDismissRequest = {}, maxWidth = 812.dp, containerColor = colors.panel, dismissible = false) {
        WorkspaceSetupContent(
            initialMode = vm.workspaceMode,
            initialHome = vm.studioHomeVisible,
            uiScale = vm.appUiScale,
            fontScale = vm.appFontScale,
            onComplete = { home, ui, font, layout ->
                onComplete(home, backdrop.enabled, ui, font, layout, floating)
            },
            onConfigureFloating = { editing = true },
            preview = { mode, size -> WorkspaceStylePreview(mode, floating, vm.leftHandMode, size) },
            onKeep = if (upgrade) vm::keepWorkspaceSetup else null,
            showStudioGuide = true,
            homeDescription = stringResource(R.string.workspace_setup_home_desc_on),
            startupExtra = { ShaderPreference(backdrop.enabled, backdrop.suggestOff, backdrop::choose) },
        )
    }
    if (editing) {
        FloatingLayoutConfigDialog(
            vm = vm,
            initial = floating,
            onConfirm = { floating = it },
            onDismiss = { editing = false },
        )
    }
}
