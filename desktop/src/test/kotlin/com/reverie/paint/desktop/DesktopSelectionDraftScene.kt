// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.StudioTool
import com.reverie.paint.studio.StudioWorkspace
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.assertEquals

/** Start an unfinished polygon through the same input adapter as a real desktop workspace. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun DesktopSession.startSelectionDraft() {
    state.applyStyle(state.style.copy(mode = WorkspaceMode.ATTACHED))
    state.tool = StudioTool.SelectPolygon
    state.savedSelections.open = true
    val window = object : WindowInfo { override val isWindowFocused = true }
    val scene = ImageComposeScene(950, 620) {
        RevoTheme {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                StudioWorkspace(
                    state, "Polygon", ColorPainter(Color.Black), this@startSelectionDraft, drawTiles, {}, {},
                    onLasso = ::selectLasso, onSavedSelection = ::editSavedSelection,
                )
            }
        }
    }
    var time = 0L
    fun render() {
        Snapshot.sendApplyNotifications()
        time += 50L
        scene.render(time * 1_000_000L).close()
    }
    try {
        repeat(4) { render() }
        for (point in listOf(Offset(300f, 210f), Offset(470f, 210f), Offset(450f, 370f))) {
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, point, type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
                render()
            }
        }
        assertEquals(3, state.lasso.count)
    } finally {
        scene.close()
    }
}
