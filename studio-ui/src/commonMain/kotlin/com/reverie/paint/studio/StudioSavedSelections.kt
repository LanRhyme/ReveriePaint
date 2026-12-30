// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

internal fun selectionResultMessage(mode: Int, replace: StringResource) = when (mode) {
    1 -> Res.string.selection_toast_added
    2 -> Res.string.selection_toast_subtracted
    3 -> Res.string.selection_toast_intersected
    else -> replace
}

sealed interface SavedSelectionEdit {
    data class Save(val name: String, val hostId: Long? = null) : SavedSelectionEdit
    data class Load(val id: String, val mode: Int) : SavedSelectionEdit
    data class Rename(val id: String, val name: String) : SavedSelectionEdit
    data class Update(val id: String) : SavedSelectionEdit
    data class Delete(val id: String) : SavedSelectionEdit
}

/** The host publishes immutable thumbnails. No mask data crosses into Compose. */
class StudioSavedSelections {
    var items by mutableStateOf(emptyList<PaintingSavedSelection>())
        private set
    var open by mutableStateOf(false)
    internal var panelOffset by mutableStateOf(Offset.Zero)
    internal var notice by mutableStateOf<StringResource?>(null)
    internal var serial by mutableLongStateOf(0L)

    @Composable
    fun nextName() = stringResource(Res.string.selection_default_name, items.count { it.hostId == null } + 1)

    fun hostOf(action: SavedSelectionEdit): Long? {
        val id = when (action) {
            is SavedSelectionEdit.Save -> return action.hostId
            is SavedSelectionEdit.Load -> action.id
            is SavedSelectionEdit.Delete -> action.id
            is SavedSelectionEdit.Update -> action.id
            is SavedSelectionEdit.Rename -> action.id
        }
        return items.firstOrNull { it.id == id }?.hostId
    }

    internal fun forLayer(doc: StudioDocument): List<PaintingSavedSelection> {
        val host = doc.current
        val writable = host != null && !host.node.maskSelected && doc.unlocked(doc.active)
        return items.mapNotNull { item ->
            when {
                item.hostId == null -> item
                item.hostId != host?.id -> null
                writable -> item
                else -> item.copy(readOnly = true)
            }
        }
    }

    fun publish(rows: List<PaintingSavedSelection>, reset: Boolean) {
        if (reset) {
            open = false
            notice = null
            panelOffset = Offset.Zero
        }
        items = rows
    }

    internal fun selectionRequired() {
        notice = Res.string.toast_selection_required
        serial++
    }

    fun completed(action: SavedSelectionEdit) {
        notice = when (action) {
            is SavedSelectionEdit.Save -> {
                if (action.hostId != null) open = true
                Res.string.selection_toast_saved
            }
            is SavedSelectionEdit.Update -> Res.string.selection_toast_updated
            is SavedSelectionEdit.Delete -> Res.string.selection_toast_deleted
            is SavedSelectionEdit.Rename -> null
            is SavedSelectionEdit.Load -> selectionResultMessage(action.mode, Res.string.selection_toast_loaded)
        }
        serial++
    }
}

@Composable
internal fun BoxScope.SavedSelectionHud(
    state: StudioState,
    onEdit: ((SavedSelectionEdit) -> Unit)?,
    onDeselect: () -> Unit,
) {
    val saved = state.savedSelections
    val selected = state.document.selection != null
    val showPill = selected && !state.tool.selects && !state.toleranceDrag.visible
    val style = state.style
    val top = remember(style) { style.floating.toolPanelTopPadding(style.mode == WorkspaceMode.FLOATING) }
    val motion = RevoTheme.motion
    val off = motion == RevoMotion.Off
    val anchor = Modifier.align(Alignment.TopCenter).padding(top = top)
    AnimatedVisibility(
        visible = showPill, modifier = anchor,
        enter = if (off) EnterTransition.None else fadeIn(motion.enterSpring()) +
            slideInVertically(motion.enterSpring()) { -it / 2 },
        exit = if (off) ExitTransition.None else fadeOut(motion.exitTween(150)) +
            slideOutVertically(motion.exitTween(150)) { -it / 2 },
    ) {
        PaintingSelectionPill(onDeselect)
    }
    if (onEdit != null) AnimatedVisibility(
        // The panel overlaps the undo slider near its bottom edge, as in PaintingPage.
        visible = saved.open, modifier = Modifier.align(Alignment.BottomEnd).zIndex(65f),
        enter = if (off) EnterTransition.None else fadeIn(motion.enterSpring()) +
            slideInVertically(motion.enterSpring()) { it / 3 },
        exit = if (off) ExitTransition.None else fadeOut(motion.exitTween(150)) +
            slideOutVertically(motion.exitTween(150)) { it / 3 },
    ) {
        val name = saved.nextName()
        BoxWithConstraints(Modifier.padding(end = 24.dp, bottom = 80.dp)) {
            val bounds = constraints
            var size by remember { mutableStateOf(IntSize.Zero) }
            fun store(action: SavedSelectionEdit) {
                if (state.document.selection == null) saved.selectionRequired() else onEdit(action)
            }
            PaintingSavedSelectionsPopup(
                saved.forLayer(state.document),
                saveEnabled = state.hasSelectionRoom,
                onSave = { store(SavedSelectionEdit.Save(name)) },
                onLoad = { id, mode -> onEdit(SavedSelectionEdit.Load(id, mode)) },
                onRename = { id, text -> onEdit(SavedSelectionEdit.Rename(id, text)) },
                onUpdate = { store(SavedSelectionEdit.Update(it)) },
                onDelete = { onEdit(SavedSelectionEdit.Delete(it)) },
                onDismiss = { saved.open = false },
                modifier = Modifier.onSizeChanged { size = it }.offset {
                    IntOffset(
                        saved.panelOffset.x.roundToInt().coerceIn(minOf(0, size.width - bounds.maxWidth), 0),
                        saved.panelOffset.y.roundToInt().coerceIn(minOf(0, size.height - bounds.maxHeight), 0),
                    )
                },
            )
        }
    }
    val message = saved.notice
    val icon = when (message) {
        Res.string.toast_selection_required -> Res.drawable.ic_lasso
        Res.string.selection_toast_deleted -> Res.drawable.ic_trash
        else -> Res.drawable.ic_check
    }
    PaintingActionToast(
        message?.let { stringResource(it) }, icon, saved.serial, onTimeout = { saved.notice = null },
        painter = { painterResource(it) }, modifier = anchor,
    )
}
