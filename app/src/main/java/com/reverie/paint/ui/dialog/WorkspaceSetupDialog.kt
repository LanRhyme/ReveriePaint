// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.dialog

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.WorkspaceSetupContent
import com.reverie.paint.R
import com.reverie.paint.core.DeviceUtils
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.keepWorkspaceSetup
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.HomeShaderPerfPolicy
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
    var shader by rememberSaveable {
        mutableStateOf(vm.homeShaderEnabled && (upgrade || vm.homeShaderPrecheckRecommended))
    }
    var userTouchedShader by rememberSaveable { mutableStateOf(false) }
    var perfSuggestedOff by rememberSaveable { mutableStateOf(!upgrade && !vm.homeShaderPrecheckRecommended) }

    val expectedFrameMs = remember(context) { 1000f / DeviceUtils.displayRefreshRateHz(context) }
    LaunchedEffect(upgrade, vm.homeShaderPrecheckRecommended) {
        // Upgrades must not reinterpret the user's saved shader choice based on startup frames.
        if (upgrade) return@LaunchedEffect
        if (vm.homeShaderPrecheckRecommended) {
            var last = withFrameNanos { it }
            val samples = ArrayList<Float>(14)
            repeat(14) {
                val now = withFrameNanos { it }
                samples.add((now - last) / 1_000_000f)
                last = now
            }
            if (HomeShaderPerfPolicy.evaluatePrecheckSamples(samples, expectedFrameMs)) return@LaunchedEffect
        }
        perfSuggestedOff = true
        if (!userTouchedShader) shader = false
    }

    PaintInputDialog(onDismissRequest = {}, maxWidth = 812.dp, containerColor = colors.panel, dismissible = false) {
        WorkspaceSetupContent(
            initialMode = vm.workspaceMode,
            initialHome = vm.studioHomeVisible,
            uiScale = vm.appUiScale,
            fontScale = vm.appFontScale,
            onComplete = { home, ui, font, layout -> onComplete(home, shader, ui, font, layout, floating) },
            onConfigureFloating = { editing = true },
            preview = { mode, size -> WorkspaceStylePreview(mode, floating, vm.leftHandMode, size) },
            onKeep = if (upgrade) vm::keepWorkspaceSetup else null,
            showStudioGuide = true,
            homeDescription = stringResource(R.string.workspace_setup_home_desc_on),
            startupExtra = {
                ShaderPreference(shader, perfSuggestedOff) {
                    userTouchedShader = true
                    shader = it
                }
            },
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

@Composable
private fun ShaderPreference(shader: Boolean, perfSuggestedOff: Boolean, onShader: (Boolean) -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(top = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.workspace_setup_shader_title),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text,
            )
            val hint = if (perfSuggestedOff) R.string.workspace_setup_shader_desc_perf_off
            else R.string.workspace_setup_shader_desc
            Text(stringResource(hint), fontSize = 12.sp, lineHeight = 17.sp, color = colors.subText)
        }
        RevoSwitch(checked = shader, onCheckedChange = onShader)
    }
}
