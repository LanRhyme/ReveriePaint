/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.os.SystemClock
import com.reverie.paint.R
import com.reverie.paint.document.TRANSIENT_TRANSFORM_SELECTION_PRE_TAG
import com.reverie.paint.core.plugin.PluginEvents
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.model.StoryboardHistory

/**
 * 变换期间拦截历史操作，提示用户并通知调用方。
 *
 * @return true 表示已拦截, 调用方应立即 return
 */
private fun PaintViewModel.blockHistoryDuringTransform(settled: (() -> Unit)?): Boolean {
    if (!isHistoryBlockedByTransform) return false
    // 双指/三指连续撤销会每 120ms 调一次 undo: 提示必须节流, 否则整屏都是 toast
    val now = SystemClock.uptimeMillis()
    if (undoToastEnabled && now - transformSession.lastBlockToastAtMs >= 1500L) {
        transformSession.lastBlockToastAtMs = now
        showActionToast(R.string.toast_transform_blocks_undo, R.drawable.ic_tf_standard)
    }
    settled?.invoke()
    return true
}

internal fun PaintViewModel.undo(
    fromPanel: Boolean = false,
    showToast: Boolean = true,
    settled: (() -> Unit)? = null,
) {
    // 变换预览是引擎里的长事务: 撤销优先弹会话内手势栈; 栈空则安全取消当前变形并落穿到历史撤销。
    // 落穿安全性: cancelTransformPreview() 先投递引擎线程关闭 m_previewTransactions 并还原像素,
    // runCore 同队列串行, 后续 ReverieCoreBridge.undo() 一定排在关闭之后, 避免 KisTransactionData 断言。
    if (isHistoryBlockedByTransform) {
        val sessionUndo = transformSession.undoHook
        if (sessionUndo != null && sessionUndo.invoke()) {
            settled?.invoke()
            return
        }
        val cancelHook = transformSession.cancelHook
        if (cancelHook != null) {
            // 会话内手势已撤完 (栈空): 取消变形并落穿到历史撤销, 一次按下即"撤回到变形的上一步"
            cancelHook.invoke()
            // 不 return: 继续走下方正常历史撤销流程
        } else if (blockHistoryDuringTransform(settled)) {
            return
        }
    }
    val restoreTransformSel = transformSession.transientSelectionPending || transformSession.canUndoSelection
    if (isQuickShapeEditing) { cancelQuickShape(); return }
    if (isTypographyEditing) { cancelTypographyEditing(); return }
    if (customUndoHook?.invoke() == true) {
        return
    }
    if (isCurrentLayer3D && canUndo3D) {
        undo3D()
        return
    }
    if (currentToolId == "lasso" && lassoMultiPoints.isNotEmpty()) {
        undoLassoPoint()
        if (showToast && undoToastEnabled) {
            showActionToast(R.string.toast_undo_lasso_point, R.drawable.ic_undo)
        }
        return
    }
    if (historySession.busy) return
    transformSession.canUndoSelection = false
    transformSession.transientSelectionPending = false
    var restoredOverlay: SelectionOverlay? = null
    runHistoryStep(redo = false, fromPanel, showToast, settled, afterSelection = {
        if (restoredOverlay != null) selectionSession.overlay = restoredOverlay else refreshSelection()
    }) { label ->
        var didUndo = false
        if (ReverieCoreBridge.canUndo()) {
            val beforeCount = ReverieCoreBridge.undoCount()
            val storyboard = anim.storyboard
            if (storyboard.pendingCueHistory.any { it.undone } && !ReverieCoreBridge.canRedo()) {
                storyboard.pendingCueHistory =
                    StoryboardHistory.discardRedoBranch(storyboard.pendingCueHistory)
            }
            val history = storyboard.pendingCueHistory
            val historyIndex = StoryboardHistory.undoIndex(
                entries = history,
                generation = storyboard.generation,
                undoCountBefore = beforeCount,
                label = label,
            )
            val cueChange = history.getOrNull(historyIndex)?.payload
            Breadcrumbs.record("History", "Undo")
            ReverieCoreBridge.undo()
            didUndo = ReverieCoreBridge.undoCount() != beforeCount
            if (didUndo && cueChange != null) {
                when (cueChange) {
                    is PendingStoryboardCueChange.Delete -> {
                        val times = storyboard.cueTimes.toMutableList()
                        if (cueChange.allIndex in times.indices) {
                            times[cueChange.allIndex] = cueChange.cueTime
                            storyboard.cueTimes = times
                            ReverieCoreBridge.storeRevAsset(
                                SrtStoryboard.ASSET + ".frames",
                                SrtStoryboard.encodeFrameTimes(times),
                            )
                            storyboard.pendingCueHistory =
                                StoryboardHistory.markUndone(
                                    history,
                                    historyIndex,
                                    undone = true,
                                )
                        }
                    }
                    is PendingStoryboardCueChange.Split -> {
                        val merged = SrtStoryboard.mergeSplitCues(
                            storyboard.allCues,
                            cueChange.allIndex,
                            cueChange.separator,
                        )
                        val times = SrtStoryboard.undoSplitTimes(
                            storyboard.cueTimes,
                            cueChange.allIndex,
                            cueChange.insertionTime,
                        )
                        if (merged != null && times != null) {
                            storyboard.allCues = merged
                            storyboard.cueTimes = times
                            ReverieCoreBridge.storeRevAsset(
                                SrtStoryboard.ASSET,
                                SrtStoryboard.encode(merged),
                            )
                            ReverieCoreBridge.storeRevAsset(
                                SrtStoryboard.ASSET + ".frames",
                                SrtStoryboard.encodeFrameTimes(times),
                            )
                            storyboard.pendingCueHistory =
                                StoryboardHistory.markUndone(
                                    history,
                                    historyIndex,
                                    undone = true,
                                )
                        } else {
                            android.util.Log.e("RP_SRT", "Could not restore split storyboard mapping")
                        }
                    }
                }
            }
            if (didUndo && restoreTransformSel) {
                val count = ReverieCoreBridge.storedSelectionCount()
                var preIdx = -1
                for (i in count - 1 downTo 0) {
                    if (ReverieCoreBridge.storedSelectionName(i) == TRANSIENT_TRANSFORM_SELECTION_PRE_TAG) {
                        preIdx = i
                        break
                    }
                }
                if (preIdx >= 0) {
                    ReverieCoreBridge.setUndoCaptureEnabled(false)
                    try {
                        ReverieCoreBridge.loadStoredSelection(preIdx, 0)
                        restoredOverlay = buildSelectionOverlayLocked()
                    } finally {
                        if (!collab.isActive) {
                            ReverieCoreBridge.setUndoCaptureEnabled(true)
                        }
                    }
                    transformSession.canRedoSelection = true
                } else {
                    cleanupTransientSelectionStashCore()
                }
            } else {
                cleanupTransientSelectionStashCore()
            }
        } else {
            if (restoreTransformSel) {
                cleanupTransientSelectionStashCore()
            }
        }
        didUndo
    }
}

internal fun PaintViewModel.redo(fromPanel: Boolean = false, settled: (() -> Unit)? = null) {
    if (blockHistoryDuringTransform(settled)) return
    val restoreRedoSel = transformSession.canRedoSelection
    if (isQuickShapeEditing) return
    if (isCurrentLayer3D && canRedo3D) {
        redo3D()
        return
    }
    if (historySession.busy) return
    transformSession.canRedoSelection = false
    runHistoryStep(redo = true, fromPanel, showToast = true, settled, afterSelection = {
        if (restoreRedoSel) clearSelectionOverlayLocal() else refreshSelection()
    }) { label ->
        var didRedo = false
        if (ReverieCoreBridge.canRedo()) {
            val beforeCount = ReverieCoreBridge.redoCount()
            val storyboard = anim.storyboard
            val history = storyboard.pendingCueHistory
            val historyIndex = StoryboardHistory.redoIndex(
                entries = history,
                generation = storyboard.generation,
                undoCountCurrent = ReverieCoreBridge.undoCount(),
                label = label,
            )
            val cueChange = history.getOrNull(historyIndex)?.payload
            Breadcrumbs.record("History", "Redo")
            ReverieCoreBridge.redo()
            didRedo = ReverieCoreBridge.redoCount() != beforeCount
            if (didRedo && cueChange != null) {
                when (cueChange) {
                    is PendingStoryboardCueChange.Delete -> {
                        val times = storyboard.cueTimes.toMutableList()
                        if (cueChange.allIndex in times.indices) {
                            times[cueChange.allIndex] = -1
                            storyboard.cueTimes = times
                            ReverieCoreBridge.storeRevAsset(
                                SrtStoryboard.ASSET + ".frames",
                                SrtStoryboard.encodeFrameTimes(times),
                            )
                            storyboard.pendingCueHistory =
                                StoryboardHistory.markUndone(
                                    history,
                                    historyIndex,
                                    undone = false,
                                )
                        }
                    }
                    is PendingStoryboardCueChange.Split -> {
                        val split = SrtStoryboard.splitCueAtLength(
                            storyboard.allCues,
                            cueChange.allIndex,
                            cueChange.leftLength,
                        )
                        val times = SrtStoryboard.redoSplitTimes(
                            storyboard.cueTimes,
                            cueChange.allIndex,
                            cueChange.insertionTime,
                        )
                        if (split != null && times != null) {
                            storyboard.allCues = split
                            storyboard.cueTimes = times
                            ReverieCoreBridge.storeRevAsset(
                                SrtStoryboard.ASSET,
                                SrtStoryboard.encode(split),
                            )
                            ReverieCoreBridge.storeRevAsset(
                                SrtStoryboard.ASSET + ".frames",
                                SrtStoryboard.encodeFrameTimes(times),
                            )
                            storyboard.pendingCueHistory =
                                StoryboardHistory.markUndone(
                                    history,
                                    historyIndex,
                                    undone = false,
                                )
                        } else {
                            android.util.Log.e("RP_SRT", "Could not reapply split storyboard mapping")
                        }
                    }
                }
            }
            if (didRedo && restoreRedoSel) {
                ReverieCoreBridge.setUndoCaptureEnabled(false)
                try {
                    ReverieCoreBridge.clearSelection()
                } finally {
                    if (!collab.isActive) {
                        ReverieCoreBridge.setUndoCaptureEnabled(true)
                    }
                }
                transformSession.transientSelectionPending = true
                transformSession.canUndoSelection = true
            } else {
                cleanupTransientSelectionStashCore()
            }
        } else {
            cleanupTransientSelectionStashCore()
        }
        didRedo
    }
}

/** 主线程只安排操作与发布镜像，名称、尺寸和计数在同一引擎任务中读取。 */
private fun PaintViewModel.runHistoryStep(
    redo: Boolean,
    fromPanel: Boolean,
    showToast: Boolean,
    settled: (() -> Unit)?,
    afterSelection: () -> Unit,
    applyStep: (String) -> Boolean,
) {
    val session = historySession
    if (undoBarEnabled) session.recordAction(SystemClock.elapsedRealtime(), fromPanel)
    session.beginOperation(if (redo) 1 else -1)
    // 先回滚未结束的主笔和镜像笔画，关闭对称宏，再撤销上一笔。
    canvasHost?.abortActiveStrokeForHistory()
    stopAirbrush()
    disarmStrokeStartKick()
    clearPendingStrokeSamples()

    var changed = false
    var label = ""
    var width = 0
    var height = 0
    var undoCount = 0
    var redoCount = 0
    runCore(render = false, after = {
        if (session !== historySession) return@runCore
        val sizeChanged = width > 0 && height > 0 && (width != docWidth || height != docHeight)
        if (width > 0 && height > 0) {
            coreW = width
            coreH = height
        }
        if (sizeChanged) {
            docWidth = width
            docHeight = height
            renderW = -1
            renderH = -1
            checkBrushSizeLimit()
        }
        if (showToast && undoToastEnabled) {
            val msg = when {
                !isAppContextReady() -> getString(if (redo) R.string.toast_redo else R.string.toast_undo)
                redo -> UndoActionFormatter.formatRedo(appContext, label)
                else -> UndoActionFormatter.formatUndo(appContext, label)
            }
            showActionToast(msg, if (redo) R.drawable.ic_redo else R.drawable.ic_undo)
        }
        if (changed) {
            notifyLayerChanged(forceThumbs = false, immediateRender = true, pixelChanged = true)
            PluginEvents.post("history.changed", if (redo) "redo" else "undo")
            if (sizeChanged) {
                triggerTimelapseCapture(isChanged = true, force = true)
                PluginEvents.post("canvas.resized", "${width}x$height")
            }
        }
        afterSelection()
        if (anim.enabled) syncAnimationFromNativeAfter()
        if (session.needsCounts && !canShowUndoBar()) session.hide()
        session.finishOperation(changed, undoCount, redoCount, SystemClock.elapsedRealtime())
        settled?.invoke()
        pumpUndoBar()
    }) {
        label = (if (redo) ReverieCoreBridge.redoText() else ReverieCoreBridge.undoText()).orEmpty()
        changed = applyStep(label)
        width = ReverieCoreBridge.docWidth()
        height = ReverieCoreBridge.docHeight()
        undoCount = ReverieCoreBridge.undoCount()
        redoCount = ReverieCoreBridge.redoCount()
    }
}
