/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.PuppetPin

/** 一次绘画会话的变换预览与选区历史。手势参数仍由画布的 [TransformState] 持有。 */
internal class TransformSessionState {
    var previewBitmap by mutableStateOf<ImageBitmap?>(null)
    // Signed document rectangle represented by the preview texture. Null for fixed-size canvases.
    var previewArea by mutableStateOf<IntArray?>(null)
    var previewPending by mutableStateOf(false)
    @Volatile var previewGeneration = 0
        private set
    var lastBlockToastAtMs = 0L
    val blocksHistory get() = previewPending || previewBitmap != null

    // 剪贴板粘贴到当前图层后自动进入变换的边界 [x, y, w, h]。
    var clipboardBounds by mutableStateOf<IntArray?>(null)
    var copyOnly by mutableStateOf(false)
    var selectionPending by mutableStateOf(false)
    var importPending by mutableStateOf(false)

    // 原位粘贴的像素只存在于预览设备, 即便没有移动也需要提交。
    fun needsAffineCommit(state: TransformState): Boolean =
        clipboardBounds != null || copyOnly || state.rotation != 0f || state.scaleX != 1f ||
            state.scaleY != 1f || state.tx != 0f || state.ty != 0f ||
            state.shape.shearX != 0f || state.shape.shearY != 0f

    // Selection/import handoff precedes the canvas effect that starts the native preview.
    // While previewing, the layer's pixels can live only in the temporary transform device.
    val blocksLayerMerge get() = selectionPending || importPending || blocksHistory

    // The axis belongs to the document. Resetting the preview or switching transform modes
    // must not replace the original axis with edits made in the guide panel.
    private var guideAtStart: DrawingGuideConfig? = null

    fun captureSymmetryAxis(guide: DrawingGuideConfig) {
        if (guideAtStart == null) guideAtStart = guide
    }

    fun commitSymmetryAxis() {
        guideAtStart = null
    }

    fun cancelSymmetryAxis(current: DrawingGuideConfig): DrawingGuideConfig {
        val original = guideAtStart ?: return current
        guideAtStart = null
        if (original === current) return current
        return current.copy(
            symmetryCenterX = original.symmetryCenterX,
            symmetryCenterY = original.symmetryCenterY,
            symmetryRotationDeg = original.symmetryRotationDeg,
            symmetryType = original.symmetryType,
            symmetryRayCount = original.symmetryRayCount,
        )
    }

    var transientSelectionPending by mutableStateOf(false)
    var canUndoSelection by mutableStateOf(false)
    var canRedoSelection by mutableStateOf(false)

    private var documentResetHook: (() -> Unit)? = null
    var frameState: TransformState? = null
        private set
    var commitHook: (() -> Unit)? = null
        private set
    var cancelHook: (() -> Unit)? = null
        private set
    var undoHook: (() -> Boolean)? = null
        private set

    // 主线程发布最新手势，渲染线程合并求解。打包缓冲区仅在渲染线程使用。
    @Volatile var puppetSolvePending = false
    @Volatile var latestPuppetPins: List<PuppetPin>? = null
    @Volatile var latestPuppetState: TransformState? = null
    var puppetPinPackScratch: FloatArray? = null

    /** 保留仍挂载的画布回调，但作废上一份文档的预览、求解和选区历史。 */
    fun resetForDocument() {
        // 先停用 UI 手势，避免离开变换工具时将旧画布上的移动自动提交到新文档。
        documentResetHook?.invoke()
        guideAtStart = null
        begin(copyOnly = false, selectionPending = false)
        clearPendingSolve()
        discardSelectionHistory()
        importPending = false
        lastBlockToastAtMs = 0L
    }

    fun begin(copyOnly: Boolean, selectionPending: Boolean) {
        previewGeneration++
        clearPreview()
        this.copyOnly = copyOnly
        this.selectionPending = selectionPending
    }

    fun beginPreviewOperation(): Int {
        previewPending = true
        return ++previewGeneration
    }

    fun beginCancellation(): Int {
        clearPendingSolve()
        return beginPreviewOperation()
    }

    /** 晚到的提交或取消回调不得清空后续粘贴或重置创建的新预览。 */
    fun finishPreview(generation: Int, resetCopyOnly: Boolean = true): Boolean {
        if (generation != previewGeneration) return false
        clearPreview()
        if (resetCopyOnly) {
            copyOnly = false
            selectionPending = false
        }
        return true
    }

    private fun clearPreview() {
        previewPending = false
        previewBitmap = null
        previewArea = null
        clipboardBounds = null
    }

    fun markSelectionStashed() {
        transientSelectionPending = true
        canUndoSelection = true
        canRedoSelection = false
    }

    fun discardSelectionHistory(): Boolean {
        if (!transientSelectionPending && !canUndoSelection && !canRedoSelection) return false
        transientSelectionPending = false
        canUndoSelection = false
        canRedoSelection = false
        return true
    }

    fun clearPendingSolve() {
        latestPuppetPins = null
        latestPuppetState = null
        puppetSolvePending = false
    }

    fun bindHooks(
        cancel: () -> Unit,
        onDocumentReset: (() -> Unit)? = null,
        state: TransformState? = null,
        commit: (() -> Unit)? = null,
        undo: () -> Boolean,
    ) {
        documentResetHook = onDocumentReset
        frameState = state
        commitHook = commit
        cancelHook = cancel
        undoHook = undo
    }

    fun unbindHooks(cancel: () -> Unit) {
        if (cancelHook !== cancel) return
        documentResetHook = null
        frameState = null
        commitHook = null
        cancelHook = null
        undoHook = null
    }
}
