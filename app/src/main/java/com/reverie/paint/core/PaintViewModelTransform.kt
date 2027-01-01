/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import androidx.compose.ui.graphics.asImageBitmap
import com.reverie.paint.R
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.model.TransformMode

/** 仿射、透视、网格和人偶变换共用同一套预览事务与选区收尾顺序。 */
private fun PaintViewModel.commitTransform(
    copyOnly: Boolean = false,
    overlaps: Boolean = false,
    applyOnRenderThread: () -> Boolean,
) {
    val fromSelection = transformSession.selectionPending
    val hideSelection = hasSelection && Tool.fromId(currentToolId).group != ToolGroup.SELECTION
    val stash = hideSelection && !fromSelection
    if (hideSelection) {
        transformSession.markSelectionStashed()
        clearSelectionOverlayLocal()
    }
    val generation = transformSession.beginPreviewOperation()
    var applied = false
    runCore(render = true, after = {
        notifyLayerChanged(pixelChanged = applied, contentChanged = applied)
        if (!transformSession.finishPreview(generation)) return@runCore
        if (!applied) {
            if (hideSelection) transformSession.discardSelectionHistory()
            refreshSelection()
            if (copyOnly) showActionToast(R.string.toast_transform_nothing_applied, R.drawable.ic_lasso)
            return@runCore
        }
        if (overlaps) showActionToast(R.string.toast_transform_copy_overlaps, R.drawable.ic_copy)
        when {
            fromSelection -> clearSelection()
            hideSelection -> clearSelectionOverlayLocal()
            else -> refreshSelection()
        }
    }) {
        try {
            if (stash) stashPreTransformSelectionCore()
            applied = applyOnRenderThread()
            if (applied && stash) stashPostTransformAndClearSelectionCore()
        } finally {
            // 人偶求解等步骤可能在引擎关闭预览事务前失败。
            if (!applied) {
                ReverieCoreBridge.cancelTransformPreview()
                if (stash) cleanupTransientSelectionStashCore()
            }
        }
    }
}

internal fun PaintViewModel.applyTransform(
    xscale: Double,
    yscale: Double,
    xshear: Double,
    yshear: Double,
    rotationRad: Double,
    xtranslate: Double,
    ytranslate: Double,
    originX: Double = -1.0,
    originY: Double = -1.0,
) {
    val layers = editTargetLayers()
    if (layers.isEmpty() || !ensureCollabEditTargetsEditable(layers)) {
        cancelTransformPreview()
        return
    }
    val copyOnly = transformSession.copyOnly
    val overlaps = copyOnly && xtranslate == 0.0 && ytranslate == 0.0 &&
        (xscale != 1.0 || yscale != 1.0 || rotationRad != 0.0 || xshear != 0.0 || yshear != 0.0)
    commitTransform(copyOnly, overlaps) {
        ReverieCoreBridge.applyTransformLayersEx(
            layers.toIntArray(),
            xscale,
            yscale,
            xshear,
            yshear,
            rotationRad,
            xtranslate,
            ytranslate,
            originX,
            originY,
            copyOnly,
        )
    }
}

/** Done, Enter and tool-switch auto-commit must use the exact frame shown by the preview. */
internal fun PaintViewModel.commitTransformState(state: TransformState, keepSelection: Boolean = false) {
    if (!state.active) return
    state.finishDrag()
    transformSession.commitSymmetryAxis()
    val b = state.bounds
    val copyOnly = transformSession.copyOnly
    when {
        !copyOnly && state.usesQuad -> {
            val q = tfHandles(state)
            applyPerspectiveTransform(
                q[0].x.toDouble(), q[0].y.toDouble(), q[1].x.toDouble(), q[1].y.toDouble(),
                q[2].x.toDouble(), q[2].y.toDouble(), q[3].x.toDouble(), q[3].y.toDouble(),
                b.left.toDouble(), b.top.toDouble(), b.width.toDouble(), b.height.toDouble(),
            )
        }
        !copyOnly && state.mode == TransformMode.DISTORT -> applyWarpMeshTransform(
            state.origMeshPoints, state.meshPoints,
            b.left.toDouble(), b.top.toDouble(), b.width.toDouble(), b.height.toDouble(),
        )
        !copyOnly && state.mode == TransformMode.PUPPET -> applyPuppetWarpTransform(state.puppetPins)
        transformSession.needsAffineCommit(state) -> applyTransform(
            state.scaleX.toDouble(), state.scaleY.toDouble(),
            state.shape.shearX.toDouble(), state.shape.shearY.toDouble(),
            Math.toRadians(state.rotation.toDouble()), state.tx.toDouble(), state.ty.toDouble(),
            b.center.x.toDouble(), b.center.y.toDouble(),
        )
        else -> {
            cancelTransformPreview()
            if (hasSelection && !keepSelection) stashAndClearSelection()
        }
    }
    state.active = false
    transformSession.importPending = false
}

internal fun PaintViewModel.applyPerspectiveTransform(
    x0: Double,
    y0: Double,
    x1: Double,
    y1: Double,
    x2: Double,
    y2: Double,
    x3: Double,
    y3: Double,
    origX: Double,
    origY: Double,
    origW: Double,
    origH: Double,
) {
    val layers = editTargetLayers()
    if (layers.isEmpty() || !ensureCollabEditTargetsEditable(layers)) {
        cancelTransformPreview()
        return
    }
    commitTransform {
        ReverieCoreBridge.applyPerspectiveTransformLayers(
            layers.toIntArray(),
            x0,
            y0,
            x1,
            y1,
            x2,
            y2,
            x3,
            y3,
            origX,
            origY,
            origW,
            origH,
        )
    }
}

internal fun PaintViewModel.applyWarpMeshTransform(
    origPoints: List<androidx.compose.ui.geometry.Offset>,
    transfPoints: List<androidx.compose.ui.geometry.Offset>,
    origX: Double,
    origY: Double,
    origW: Double,
    origH: Double,
) {
    val layers = editTargetLayers()
    if (layers.isEmpty() || !ensureCollabEditTargetsEditable(layers)) {
        cancelTransformPreview()
        return
    }
    val count = origPoints.size
    if (count < 4 || transfPoints.size != count) {
        cancelTransformPreview()
        return
    }
    val ox = DoubleArray(count) { origPoints[it].x.toDouble() }
    val oy = DoubleArray(count) { origPoints[it].y.toDouble() }
    val tx = DoubleArray(count) { transfPoints[it].x.toDouble() }
    val ty = DoubleArray(count) { transfPoints[it].y.toDouble() }

    commitTransform {
        ReverieCoreBridge.applyWarpMeshTransformLayers(
            layers.toIntArray(),
            ox,
            oy,
            tx,
            ty,
            count,
            origX,
            origY,
            origW,
            origH,
        )
    }
}

internal fun PaintViewModel.clearPuppetWarp() {
    transformSession.clearPendingSolve()
    runCore(render = false) { ReverieCoreBridge.puppetWarpClear() }
}

internal fun PaintViewModel.buildPuppetWarpMesh(
    tfState: TransformState,
    density: Int = tfState.puppetDensity,
    expansion: Float = tfState.puppetExpansion,
) {
    if (renderHandler == null) return
    val sessionGen = transformSession.previewGeneration
    tfState.puppetBuilding = true
    runCore(render = false) {
        val packed = ReverieCoreBridge.puppetWarpBuildMesh(density, expansion)
        val mesh = PuppetWarpGeometry.unpackMesh(packed)
        mainHandler.post {
            if (sessionGen != transformSession.previewGeneration) {
                tfState.puppetBuilding = false
                return@post
            }
            tfState.puppetBuilding = false
            if (tfState.active && tfState.mode == TransformMode.PUPPET && mesh != null) {
                tfState.puppetMesh = mesh
                tfState.puppetDeformedVerts = mesh.restVerts.copyOf()
                tfState.puppetTriOrder = IntArray(mesh.numTris) { it }
                tfState.puppetMeshVersion++
                if (tfState.puppetPins.isNotEmpty()) {
                    solvePuppetWarp(tfState)
                }
            }
        }
    }
}

internal fun PaintViewModel.solvePuppetWarp(
    tfState: TransformState,
) {
    if (renderHandler == null) return
    val mesh = tfState.puppetMesh ?: return
    val generation = transformSession.previewGeneration
    transformSession.latestPuppetPins = tfState.puppetPins
    transformSession.latestPuppetState = tfState
    if (transformSession.puppetSolvePending) return
    transformSession.puppetSolvePending = true
    runCore(render = false) {
        transformSession.puppetSolvePending = false
        val pins = transformSession.latestPuppetPins ?: emptyList()
        val targetState = transformSession.latestPuppetState ?: return@runCore
        val currentMesh = targetState.puppetMesh ?: mesh
        val nv = currentMesh.numVerts
        val nt = currentMesh.numTris
        if (nv <= 0 || nt <= 0) return@runCore
        val outVerts = FloatArray(nv * 2)
        val outOrder = IntArray(nt)
        val packedPins = PuppetWarpGeometry.packPins(pins, transformSession.puppetPinPackScratch)
        transformSession.puppetPinPackScratch = packedPins
        val ok = ReverieCoreBridge.puppetWarpSolve(packedPins, pins.size, outVerts, outOrder)
        if (ok) {
            mainHandler.post {
                if (generation == transformSession.previewGeneration && targetState.active &&
                    targetState.mode == TransformMode.PUPPET &&
                    targetState.puppetMesh === currentMesh
                ) {
                    targetState.puppetDeformedVerts = outVerts
                    targetState.puppetTriOrder = outOrder
                    targetState.puppetMeshVersion++
                }
            }
        }
    }
}

internal fun PaintViewModel.applyPuppetWarpTransform(
    pins: List<com.reverie.paint.model.PuppetPin>,
) {
    if (!PuppetWarpGeometry.hasMeaningfulDeformation(pins)) {
        cancelTransformPreview()
        if (hasSelection) {
            stashAndClearSelection()
        }
        return
    }
    val layers = editTargetLayers()
    if (layers.isEmpty() || !ensureCollabEditTargetsEditable(layers)) {
        cancelTransformPreview()
        return
    }
    val packedPins = PuppetWarpGeometry.packPins(pins)

    transformSession.clearPendingSolve()
    commitTransform {
        ReverieCoreBridge.puppetWarpCommitLayers(layers.toIntArray(), packedPins, pins.size)
    }
}

/**
 * 变换进行中: 撤销/重做会把预览事务依赖的像素/选区回滚掉, 事务结束 (commit/cancel) 时
 * 直接撞 `KisTransactionData::endTransaction` 的一致性断言 (线上 7738948083 同类路径)。
 *
 * 预览开始排队到引擎确认提交或取消，都必须屏蔽文档撤销。
 * **不要**用 `CanvasTouchView.isTransformActive`: 那是双指捏合/旋转手势的标志 (渲染线程
 * 用它判断这一笔能否留在前缓冲), 双指轻点撤销本身就会把它置 true, 会让撤销把自己挡住。
 */
internal val PaintViewModel.isHistoryBlockedByTransform: Boolean
    get() = transformSession.blocksHistory

/** Called on the engine thread, before the preview transaction temporarily clears the source. */
internal fun PaintViewModel.newTransformBitmap(area: IntArray?): android.graphics.Bitmap? {
    val policy = com.reverie.paint.model.TransformPreviewPolicy
    if (coreInfinite && (area == null || area.size != 4 || area[2] <= 0 || area[3] <= 0)) return null
    val (w, h) = if (area != null) policy.previewSize(area[2], area[3], 2048)
    else policy.previewSize(docWidth, docHeight)
    return try {
        android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        null
    }
}

internal fun PaintViewModel.startTransformPreview() {
    transformSession.captureSymmetryAxis(drawingGuide)
    if (transformSession.clipboardBounds != null && transformSession.previewBitmap != null) return
    if (renderHandler == null || docWidth <= 0 || docHeight <= 0) return
    val targets = editTargetLayers().toIntArray()
    if (targets.isEmpty() || !ensureCollabEditTargetsEditable(targets.toList())) return
    val copyOnly = transformSession.copyOnly
    val gen = transformSession.beginPreviewOperation()
    var preview: android.graphics.Bitmap? = null
    var area: IntArray? = null
    runCore(render = true, after = {
        if (gen != transformSession.previewGeneration) return@runCore
        transformSession.previewPending = false
        transformSession.previewArea = area.takeIf { preview != null }
        transformSession.previewBitmap = preview?.asImageBitmap()
        if (preview == null) {
            transformSession.clipboardBounds = null
            notifyLayerChanged(contentChanged = false)
        }
    }) {
        if (coreInfinite) area = ReverieCoreBridge.transformPreviewArea(targets, false)
        val b = newTransformBitmap(area) ?: return@runCore
        try {
            if (ReverieCoreBridge.startTransformPreviewLayersEx(targets, b, copyOnly)) preview = b
        } finally {
            if (preview == null) {
                b.recycle()
                ReverieCoreBridge.cancelTransformPreview()
            }
        }
    }
}

internal fun PaintViewModel.cancelTransformPreview(resetCopyOnly: Boolean = true) {
    val generation = transformSession.beginCancellation()
    // 在引擎线程完成 cancelTransformPreview 之前保持预览待处理标记,
    // 防止连点撤销在预览事务尚未关闭前滑入 C++ undo()。
    runCore(render = true, after = {
        if (!transformSession.finishPreview(generation, resetCopyOnly)) return@runCore
        notifyLayerChanged(contentChanged = false)
    }) {
        ReverieCoreBridge.puppetWarpClear()
        ReverieCoreBridge.cancelTransformPreview()
    }
}

internal fun PaintViewModel.copyOrCutSelection(cut: Boolean, toNewLayer: Boolean) {
    if (!hasSelection) {
        showActionToast(R.string.toast_selection_required, R.drawable.ic_lasso)
        return
    }

    if (toNewLayer) {
        // Keep structural operations out until the new layer and its pending transform are both visible.
        if (isLayerBackendBusy() || transformSession.blocksLayerMerge) return
        // 新层插在源层上方, 插入之后索引会整体错位: 缩略图重取按图层 id 走,
        // 先把源层 id 记下来 (索引到那时已经指向别人了)
        val session = documentTasks
        val srcLayerId = layers.getOrNull(currentLayerIndex)?.id
        var success = false
        runLayerCore(render = true, after = {
            if (session !== documentTasks) return@runLayerCore
            if (!success) {
                showActionToast(R.string.toast_selection_empty_pixels, R.drawable.ic_lasso)
                return@runLayerCore
            }
            syncLayersFromNative()
            // 这一步动了两层的像素: 源层被抠掉一块、新层多了内容。缩略图必须跟着重取,
            // 否则图层面板 / 快捷图层小窗会停在"抠之前"的旧图上, 新层干脆是空白格 ——
            // 复制完看着像没生效 (实测 1.6.1 复现)。
            // 只重取这两层、不做全量强刷: 全量渲染会排在紧随其后的 contentBounds() 前面,
            // 上百层的大工程能把它的 120ms 预算吃光, 变换框就退回整张画布了。
            val thumbIds = setOfNotNull(srcLayerId, layers.getOrNull(currentLayerIndex)?.id)
            if (thumbIds.isNotEmpty()) {
                refreshLayerThumbs(force = layerThumbsVisible, onlyLayerIds = thumbIds)
            }
            selectedLayerIndices = emptySet()
            selectionSession.overlay = null
            transformSession.begin(copyOnly = false, selectionPending = true)
            currentToolId = Tool.TRANSFORM.id
        }) {
            val newIdx = ReverieCoreBridge.copySelectionToNewLayer(cut)
            if (newIdx >= 0) {
                ReverieCoreBridge.setLayerName(newIdx, getString(R.string.layer_default_selection, newIdx))
                success = true
                ReverieCoreBridge.clearSelection()
                refreshDisplay()
            }
        }
    } else {
        // 空选区守卫: 选区内一个像素都没有时不要把用户丢进一个空变换会话。
        // 不能省这一步 —— 变换工具自己也会算一次内容边界, 但它区分不出"选区内没像素",
        // 会退而在整张画布上开框, 用户一动就把整层都带走了。
        val contentRect = contentBounds()
        if (contentRect == null || contentRect[2] <= 0 || contentRect[3] <= 0) {
            showActionToast(R.string.toast_selection_empty_pixels, R.drawable.ic_lasso)
            return
        }
        transformSession.begin(copyOnly = !cut, selectionPending = true)
        currentToolId = Tool.TRANSFORM.id
    }
}
