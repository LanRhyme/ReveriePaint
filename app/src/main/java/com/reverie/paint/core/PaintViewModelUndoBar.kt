/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.history.HistorySessionState
import android.os.SystemClock

/** 替换会话后，旧文档的渲染回调持有旧引用，无法重新显示滑杆或发出下一步。 */
internal fun PaintViewModel.resetHistorySession() {
    historySession.hide()
    historySession = HistorySessionState()
}

internal fun PaintViewModel.onUndoBarActivity() {
    historySession.activity(SystemClock.elapsedRealtime())
}

internal fun PaintViewModel.requestUndoBarShow() {
    if (!undoBarEnabled) return
    historySession.recordAction(SystemClock.elapsedRealtime(), fromPanel = true)
    refreshUndoCounts()
}

internal fun PaintViewModel.hideUndoBar() = historySession.hide()

internal fun PaintViewModel.undoFromPanel() = undo(fromPanel = true)

internal fun PaintViewModel.redoFromPanel() = redo(fromPanel = true)

/** 普通编辑后的计数也在渲染线程成对读取。历史操作自行携带计数，无需重复排队。 */
internal fun PaintViewModel.refreshUndoCounts() {
    val session = historySession
    if (!session.needsCounts || session.busy) return
    var undo = 0
    var redo = 0
    runCore(render = false, after = {
        if (session !== historySession || session.busy || !session.needsCounts) return@runCore
        if (canShowUndoBar()) session.align(undo, redo, SystemClock.elapsedRealtime())
        else session.hide()
    }) {
        undo = ReverieCoreBridge.undoCount()
        redo = ReverieCoreBridge.redoCount()
    }
}

internal fun PaintViewModel.scrubTo(target: Int) {
    onUndoBarActivity()
    historySession.dragTo(target)
    pumpUndoBar()
}

internal fun PaintViewModel.canShowUndoBar(): Boolean {
    if (!undoBarEnabled || isBlockingLoading || isTypographyEditing) return false
    // 变换期间撤销/重做被引擎拒绝 (见 isHistoryBlockedByTransform), 泵发步会停摆, 一律不发
    if (isHistoryBlockedByTransform) return false
    if (isQuickShapeEditing) return false
    if (customUndoHook != null) return false
    if (isCurrentLayer3D && (canUndo3D || canRedo3D)) return false
    if (currentToolId == "lasso" && lassoMultiPoints.isNotEmpty()) return false
    val touchView = canvasHost
        ?: return true
    val interacting = touchView.isInteracting && !touchView.isContinuousUndoing
    return !interacting && !touchView.isTransformActive
}

/** 在途期间只更新目标。按钮和滑杆的操作完成后都从这里续步，无需定时重试。 */
internal fun PaintViewModel.pumpUndoBar() {
    val session = historySession
    if (!session.visible) return
    if (!canShowUndoBar()) {
        session.hide()
        return
    }
    when (session.nextStep()) {
        -1 -> undo()
        1 -> redo()
    }
}
