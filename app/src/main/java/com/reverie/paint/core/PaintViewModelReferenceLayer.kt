/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.R
import com.reverie.paint.model.LayerSampling

internal fun PaintViewModel.setReferenceLayer(layerId: Long, enabled: Boolean, onResult: (Boolean) -> Unit) {
    if (isLayerBackendBusy() || isHistoryBlockedByTransform || collab.isActive) return onResult(false)
    val document = documentTasks
    var success = false
    runLayerCore(render = false, after = {
        if (documentTasks === document) {
            if (success) notifyLayerChanged(forceThumbs = false, immediateRender = false)
            onResult(success)
        }
    }) {
        success = documentTasks === document && ReverieCoreBridge.setReferenceLayer(layerId, enabled)
    }
}

/** Apply a new mark once, including changes from opening a file and navigating history. */
internal fun PaintViewModel.syncReferenceSampling(id: Long) {
    if (referenceLayerId == id) return
    referenceLayerId = id
    val available = id != 0L
    fillSampling = fillSampling.referenceChanged(available, autoSelect = true)
    encloseFillSampling = encloseFillSampling.referenceChanged(available, autoSelect = true)
    selectionSampling = selectionSampling.referenceChanged(available)
    pickerSampling = pickerSampling.referenceChanged(available)
}

internal fun PaintViewModel.selectSampling(previous: LayerSampling, source: Int): LayerSampling {
    val available = referenceLayerId != 0L
    if (source == LayerSampling.REFERENCE && !available) {
        showActionToast(R.string.layer_reference_required, R.drawable.ic_reference)
    }
    return previous.select(source, available)
}
