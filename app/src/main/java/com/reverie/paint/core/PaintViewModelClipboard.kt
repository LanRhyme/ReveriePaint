/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import androidx.compose.ui.graphics.asImageBitmap
import com.reverie.paint.R
import com.reverie.paint.model.Tool

/** Only capabilities cross into UI state; pixels stay in the native document-local clipboard. */
internal fun PaintViewModel.refreshCanvasEditCapabilities() {
    if (canvasEditBusy || renderHandler == null) return
    val session = documentTasks
    canvasEditBusy = true
    canvasEditCapabilities = 0
    var capabilities = 0
    var available = false
    runCore(render = false, after = {
        if (session !== documentTasks) return@runCore
        canvasEditCapabilities = capabilities
        canvasClipboardAvailable = available
        canvasEditBusy = false
    }) {
        capabilities = ReverieCoreBridge.canvasClipboardCapabilities()
        available = true
    }
}

internal fun PaintViewModel.editCanvasClipboard(cut: Boolean = false, paste: Boolean = false) {
    if (canvasEditBusy || renderHandler == null) return
    val required = if (paste) 4 else if (cut) 2 else 1
    val session = documentTasks
    canvasEditBusy = true
    var success = false
    var pasteBmp: android.graphics.Bitmap? = null
    var pasteBounds: IntArray? = null
    var createdNewLayer = false
    val pastedName = appContext.getString(R.string.canvas_edit_pasted_layer)
    runCore(render = cut || (paste && pasteBmp == null), after = {
        if (session !== documentTasks) {
            pasteBmp?.recycle()
            return@runCore
        }
        canvasEditBusy = false
        if (success) {
            if (paste) {
                if (pasteBmp != null && pasteBounds != null) {
                    transformSession.begin(copyOnly = false, selectionPending = false)
                    transformSession.clipboardBounds = pasteBounds
                    transformSession.previewBitmap = pasteBmp!!.asImageBitmap()
                    currentToolId = Tool.TRANSFORM.id
                } else {
                    if (createdNewLayer) {
                        selectedLayerIndices = emptySet()
                    }
                    notifyLayerChanged(pixelChanged = true)
                    if (createdNewLayer) {
                        transformSession.begin(copyOnly = false, selectionPending = false)
                        currentToolId = Tool.TRANSFORM.id
                    }
                }
            } else if (cut) {
                notifyLayerChanged(pixelChanged = true)
            }
            showActionToast(
                when {
                    paste -> R.string.canvas_edit_pasted
                    cut -> R.string.canvas_edit_cut_done
                    else -> R.string.canvas_edit_copied
                },
                R.drawable.ic_copy,
            )
        } else {
            showActionToast(R.string.canvas_edit_failed, R.drawable.ic_copy)
        }
        refreshCanvasEditCapabilities()
    }) {
        val caps = ReverieCoreBridge.canvasClipboardCapabilities()
        if (caps and required == 0) {
            success = false
            return@runCore
        }
        if (paste) {
            val (previewW, previewH) = com.reverie.paint.model.TransformPreviewPolicy.previewSize(docWidth, docHeight)
            val b = android.graphics.Bitmap.createBitmap(
                previewW.coerceAtLeast(1),
                previewH.coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            b.setPremultiplied(true)
            val bounds = ReverieCoreBridge.startClipboardTransformPreview(b)
            if (bounds != null && bounds.size == 4 && bounds[2] > 0 && bounds[3] > 0) {
                pasteBmp = b
                pasteBounds = bounds
                success = true
            } else {
                b.recycle()
                val index = ReverieCoreBridge.pasteCanvasClipboard()
                success = index >= 0
                if (success) {
                    createdNewLayer = true
                    ReverieCoreBridge.setLayerName(index, pastedName)
                }
            }
        } else {
            success = ReverieCoreBridge.copyCanvasToClipboard(cut)
        }
    }
}
