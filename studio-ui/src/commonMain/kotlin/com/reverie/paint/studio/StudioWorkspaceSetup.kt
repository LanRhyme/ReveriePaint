// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.workspace.WorkspaceMode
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
    onComplete: (Boolean, Float, Float, StudioLayoutStyle) -> Unit,
) {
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
                onComplete(enabled, ui, font, initial.copy(mode = mode, floating = config))
            },
            onConfigureFloating = { editing = true },
            preview = { mode, size -> StudioModePreview(mode, floating, initial.leftHand, size, initial.tools) },
            homeDescription = stringResource(Res.string.workspace_setup_home_desc_local),
        )
    }
    if (editing) {
        FloatingSetup(
            initial = floating, leftHand = initial.leftHand, dismiss = { editing = false },
            confirm = { floating = it; editing = false },
        )
    }
}

@Composable
private fun FloatingSetup(
    initial: FloatingUiConfig,
    leftHand: Boolean,
    dismiss: () -> Unit,
    confirm: (FloatingUiConfig) -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 500.dp, containerColor = RevoTheme.colors.panel) {
        Text(
            stringResource(Res.string.panel_dock_dialog_title), fontWeight = FontWeight.Bold,
            color = RevoTheme.colors.text, fontSize = 18.sp,
        )
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StudioModePreview(
                WorkspaceMode.FLOATING, draft, leftHand,
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = 280.dp).fillMaxWidth().aspectRatio(1.5f),
            )
            FloatingRailOptions(draft) { draft = it }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
            RevoButton({ confirm(draft) }) { Text(stringResource(Res.string.confirm)) }
        }
    }
}
