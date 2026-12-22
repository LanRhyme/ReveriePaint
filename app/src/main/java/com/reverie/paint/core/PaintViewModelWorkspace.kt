// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import androidx.core.content.edit
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.model.workspace.WorkspaceCodec
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.model.workspace.WorkspaceWindows
import com.reverie.paint.model.workspace.forAnimationDocument
import kotlin.reflect.KProperty

internal const val WORKSPACE_MODE_KEY = "workspace_layout_mode"
private const val LAYOUT = "studio_workspace_layout"

/** Keep project/legacy window settings independent of the active dock tabs. */
internal class StudioWindowFlag(private val item: DockItem) {
    operator fun getValue(vm: PaintViewModel, property: KProperty<*>): Boolean =
        vm.workspaceWindows.visible(item, vm.studioQuickActive)

    operator fun setValue(vm: PaintViewModel, property: KProperty<*>, open: Boolean) {
        vm.updateWorkspaceWindows(vm.workspaceWindows.setOpen(item, open, vm.studioQuickActive))
    }
}

/** Settings sync can run while a studio document is visible. Never route it as a user toggle. */
internal fun PaintViewModel.restoreLegacyWindow(item: DockItem, open: Boolean): Boolean {
    workspaceWindows = workspaceWindows.restoreLegacy(item, open)
    return open
}

internal fun PaintViewModel.restoreWorkspace(legacyFloating: Boolean) {
    workspaceMode = WorkspaceMode.restore(prefs.getString(WORKSPACE_MODE_KEY, null), legacyFloating)
    val restored = WorkspaceCodec.decode(prefs.getString(LAYOUT, null)) ?: Workspace.default()
    workspaceWindows = workspaceWindows.withLayout(restored)
}

internal fun PaintViewModel.selectStudioWorkspace() {
    workspaceMode = WorkspaceMode.STUDIO
    if (isAppContextReady()) prefs.edit { putString(WORKSPACE_MODE_KEY, workspaceMode.name) }
}

internal fun PaintViewModel.selectLegacyWorkspace(enabled: Boolean) {
    workspaceMode = if (enabled) WorkspaceMode.FLOATING else WorkspaceMode.ATTACHED
    if (isAppContextReady()) prefs.edit { putString(WORKSPACE_MODE_KEY, workspaceMode.name) }
}

/** The legacy panel switch is independent of studio tabs and their saved positions. */
internal val PaintViewModel.timelineVisible: Boolean
    get() = if (studioQuickActive) studioLayout.visible(DockItem.TIMELINE) else anim.panelOpen

internal fun PaintViewModel.toggleTimeline() {
    if (!anim.enabled) return
    if (studioQuickActive) {
        val layout = studioLayout
        setStudioWorkspace(if (timelineVisible) layout.hide(DockItem.TIMELINE) else layout.focus(DockItem.TIMELINE))
    } else {
        anim.panelOpen = !anim.panelOpen
    }
}

/** Apply only on document/host changes or layout replacement, never during a manual hide or drag. */
internal fun PaintViewModel.applyDocumentWorkspace(layout: Workspace = studioLayout) {
    setStudioWorkspace(layout.forAnimationDocument(anim.enabled))
}

internal fun PaintViewModel.setStudioWorkspace(layout: Workspace) {
    updateWorkspaceWindows(workspaceWindows.withLayout(layout))
}

private fun PaintViewModel.updateWorkspaceWindows(next: WorkspaceWindows) {
    val previous = studioLayout
    workspaceWindows = next
    val layout = next.layout
    if (previous == layout) return
    val releaseReference = previous.visible(DockItem.REFERENCE) && !layout.visible(DockItem.REFERENCE)
    if (releaseReference) scheduleReleaseUnusedTileSnapshots()
    if (isAppContextReady()) prefs.edit { putString(LAYOUT, WorkspaceCodec.encode(layout)) }
}
