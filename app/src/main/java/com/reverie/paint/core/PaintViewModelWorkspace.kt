// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.reverie.paint.model.workspace.DockItem
import kotlin.reflect.KProperty
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.model.workspace.WorkspaceCodec
import com.reverie.paint.model.workspace.WorkspaceMode

private const val MODE = "workspace_layout_mode"
private const val LAYOUT = "studio_workspace_layout"

/** Keep project/legacy window settings independent of the active dock tabs. */
internal class StudioWindowFlag(private val item: DockItem) {
    var legacy by mutableStateOf(false)

    operator fun getValue(vm: PaintViewModel, property: KProperty<*>): Boolean =
        if (vm.studioQuickActive) vm.studioLayout.visible(item) else legacy

    operator fun setValue(vm: PaintViewModel, property: KProperty<*>, open: Boolean) {
        if (vm.studioQuickActive) {
            val layout = vm.studioLayout
            vm.setStudioWorkspace(if (open) layout.focus(item) else layout.hide(item))
        } else {
            legacy = open
        }
    }
}

internal fun PaintViewModel.restoreWorkspace(legacyFloating: Boolean) {
    workspaceMode = WorkspaceMode.restore(prefs.getString(MODE, null), legacyFloating)
    studioLayout = WorkspaceCodec.decode(prefs.getString(LAYOUT, null)) ?: Workspace.default()
}

internal fun PaintViewModel.selectStudioWorkspace() {
    workspaceMode = WorkspaceMode.STUDIO
    if (isAppContextReady()) prefs.edit { putString(MODE, workspaceMode.name) }
}

internal fun PaintViewModel.selectLegacyWorkspace(enabled: Boolean) {
    workspaceMode = if (enabled) WorkspaceMode.FLOATING else WorkspaceMode.ATTACHED
    if (isAppContextReady()) prefs.edit { putString(MODE, workspaceMode.name) }
}

internal fun PaintViewModel.setStudioWorkspace(layout: Workspace) {
    if (studioLayout == layout) return
    val releaseReference = studioLayout.visible(DockItem.REFERENCE) && !layout.visible(DockItem.REFERENCE)
    studioLayout = layout
    if (releaseReference) scheduleReleaseUnusedTileSnapshots()
    if (isAppContextReady()) prefs.edit { putString(LAYOUT, WorkspaceCodec.encode(layout)) }
}
