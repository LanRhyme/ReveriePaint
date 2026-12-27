// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.history.HistorySessionState
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** UI-only mirrors. The engine owns history entries and both stack depths. */
class StudioHistory {
    var session by mutableStateOf(HistorySessionState())
        private set
    var barEnabled by mutableStateOf(true)
    var toastEnabled by mutableStateOf(true)
    var scrubTo: ((Int) -> Unit)? = null
    var activity: () -> Unit = {}
    internal var action by mutableStateOf<Command?>(null)
    internal var revision by mutableLongStateOf(0L)

    fun updateBarEnabled(enabled: Boolean) {
        barEnabled = enabled
        if (!enabled) session.hide()
    }

    fun notifyAction(redo: Boolean) {
        if (!toastEnabled) return
        action = if (redo) Command.Redo else Command.Undo
        revision++
    }

    fun dismiss() {
        session.hide()
        action = null
    }

    fun reset() {
        dismiss()
        session = HistorySessionState()
    }
}

/** A sibling of the canvas intercepts slider drags without resizing or covering the docked panels. */
@Composable
internal fun BoxScope.StudioHistoryHud(state: StudioState) {
    val history = state.history
    val session = history.session
    val redo = history.action == Command.Redo
    val message = if (history.action == null) null
    else stringResource(if (redo) Res.string.toast_redo else Res.string.toast_undo)
    PaintingActionToast(
        message, if (redo) Res.drawable.ic_redo else Res.drawable.ic_undo, history.revision,
        onTimeout = { history.action = null }, painter = { painterResource(it) },
        modifier = Modifier.align(Alignment.TopCenter).padding(top = if (state.studio) 8.dp else 56.dp),
        enabled = history.toastEnabled,
    )
    if (history.barEnabled) {
        PaintingUndoScrubBar(
            session,
            scrubTo = { if (session === history.session) history.scrubTo?.invoke(it) },
            onActivity = { if (session === history.session) history.activity() },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
            surface = Modifier.background(RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity)),
        )
    }
}
