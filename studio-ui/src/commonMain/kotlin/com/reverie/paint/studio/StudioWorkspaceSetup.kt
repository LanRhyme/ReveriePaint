// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** The desktop host decides when setup is due, including the direct file-open bypass. */
@Composable
fun StudioWorkspaceSetup(
    initial: StudioLayoutStyle = StudioLayoutStyle(),
    home: Boolean = true,
    uiScale: Float = 1f,
    fontScale: Float = 1f,
    backdropEnabled: Boolean = true,
    expectedFrameMs: Float = 1000f / 60f,
    showStudioGuide: Boolean = true,
    onComplete: (Boolean, Float, Float, StudioLayoutStyle, Boolean) -> Unit,
) {
    val backdrop = rememberSetupBackdrop(backdropEnabled, expectedFrameMs)
    var floating by remember { mutableStateOf(initial.floating) }
    var editing by remember { mutableStateOf(false) }
    RevoDialogSurface(
        onDismissRequest = {}, maxWidth = 812.dp, containerColor = RevoTheme.colors.panel,
        dismissOnBackdropTap = false,
    ) {
        WorkspaceSetupContent(
            initialMode = initial.mode,
            initialHome = home,
            uiScale = uiScale,
            fontScale = fontScale,
            onComplete = { enabled, ui, font, mode ->
                val config = floating.copy(enabled = mode.legacyFloating(floating.enabled))
                onComplete(enabled, ui, font, initial.copy(mode = mode, floating = config), backdrop.enabled)
            },
            onConfigureFloating = { editing = true },
            showStudioGuide = showStudioGuide,
            preview = { mode, size -> StudioModePreview(mode, floating, initial.leftHand, size, initial.tools) },
            startupExtra = { ShaderPreference(backdrop.enabled, backdrop.suggestOff, backdrop::choose) },
            homeDescription = stringResource(Res.string.workspace_setup_home_desc_local),
        )
    }
    if (editing) {
        StudioFloatingLayout(floating, { floating = it }, { editing = false })
    }
}
