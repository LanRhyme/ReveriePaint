/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.R
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.QuickShapeAssistPolicy
import com.reverie.paint.model.QuickShapeAction
import com.reverie.paint.model.QuickShapeDrag
import com.reverie.paint.model.QuickShapeGeometry
import com.reverie.paint.model.QuickShapeMorph
import com.reverie.paint.model.QuickShapePhase
import com.reverie.paint.model.QuickShapePressure
import com.reverie.paint.model.QuickShapeReplay
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeWidth
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI

private val pathBrushes = setOf("paintbrush", "defaultpaintop", "roundmarker")
private val pathComposites = setOf("normal", "over", "src-over")
private val quickShapeMirrorSeqGen = AtomicInteger(0x4000_0000)

internal enum class QuickShapeStage { HOLDING, READY, EDITING }

internal data class QuickShapeDraft(
    val original: FloatArray,
    val layer: Int,
    val frame: Int,
    val width: Int,
    val height: Int,
    val documentCreatedTime: Long,
    val recognizedShape: QuickShapeResult,
    // 目标树扩展字段: loadProject/newDocument 用它判断打开的原生笔画是否需要 touchCancel;
    // gpu-render-v2 状态机不再读写它, 保留默认值以兼容既有调用点。
    var nativeOriginalActive: Boolean = true,
    val symmetryGuide: DrawingGuideConfig? = null,
    var fallbackMirrorBranches7: List<FloatArray> = emptyList(),
) {
    var stage by mutableStateOf(QuickShapeStage.HOLDING)
    var latest: QuickShapeResult? = null
    var generation = 0
    var motion by mutableStateOf<QuickShapeTarget?>(null)
    var lastNativeSamples: FloatArray? = null
    val drag = QuickShapeDrag()
    var dragging = false
    var pathDrag = false
    @Volatile var pathPreview: QuickShapePathPreview? = null
    val batch = FloatArray(PaintViewModel.STROKE_BATCH_CAPACITY * 6)
    var rendering = false
    var pending: QuickShapeFrame? = null
}

internal class QuickShapePathPreview(val width: Float, val startRevision: Long) {
    @Volatile var endRevision = Long.MAX_VALUE

    fun visibleAt(revision: Long) = revision >= startRevision && revision < endRevision
}

internal class QuickShapeTarget(
    val generation: Int,
    val shape: QuickShapeResult,
    val previous: QuickShapeResult?,
    val dragging: Boolean,
    val pathDrag: Boolean,
    val translationBase: QuickShapeResult?,
) {
    // Render-thread only. All intermediate frames share the same aligned sensor samples.
    var morph: QuickShapeMorph? = null
}

internal class QuickShapeFrame(val target: QuickShapeTarget, val progress: Float)

/**
 * 驻笔识别成功时接管仍在进行的笔画。
 * 原手绘笔画在底层原生引擎中保持未提交状态, 后续由 QuickShapeSession 状态机在预览/提交/取消时
 * 通过 Stash 事务与重放接管原笔迹的恢复与覆盖。
 * @return true 表示成功进入速创编辑态; false 表示前置条件未满足 (调用方应兜底提交原笔画)。
 */
internal fun PaintViewModel.beginQuickShape(
    shape: QuickShapeResult,
    original: FloatArray,
    symmetryGuide: DrawingGuideConfig? = null,
): Boolean {
    if (original.size < 12 || renderHandler == null) return false
    quickShapeCapture = null
    quickShapeDraft = QuickShapeDraft(
        original, currentLayerIndex, anim.currentTime, docWidth, docHeight,
        canvasCreatedTime, shape, symmetryGuide = symmetryGuide
    )
    stopAirbrush()
    disarmStrokeStartKick()
    activeStrokeToolOverride = null
    activeStrokePresetSwitched = false
    pendingToolIdAfterStroke = null

    val snapped = QuickShapeGeometry.snapLine(shape, quickShapeAngleSnapEnabled)
    val active = if (quickShapeCurvedContourEnabled &&
        (snapped.type == com.reverie.paint.model.QuickShapeType.QUADRILATERAL || snapped.type == com.reverie.paint.model.QuickShapeType.CONTOUR)) {
        QuickShapeGeometry.setContourCurved(snapped, true)
    } else snapped
    activeQuickShape = active
    isQuickShapeEditing = true
    quickShapeSession.begin()
    quickShapeReplaySeed = -1
    requestQuickShapePreview(active, animate = true)
    return true
}

internal fun PaintViewModel.finishQuickShapeDrag() {
    if (quickShapeDraft?.dragging == true) activeQuickShape?.let { requestQuickShapePreview(it) }
}

internal fun PaintViewModel.requestQuickShapePreview(
    shape: QuickShapeResult, animate: Boolean = false,
    dragging: Boolean = false, translationBase: QuickShapeResult? = null,
) {
    val draft = quickShapeDraft ?: return
    if (currentLayerIndex != draft.layer || anim.currentTime != draft.frame ||
        docWidth != draft.width || docHeight != draft.height || canvasCreatedTime != draft.documentCreatedTime
    ) {
        showActionToast(R.string.quick_shape_context_changed, R.drawable.ic_line)
        cancelQuickShape()
        return
    }
    if (quickShapeCommitting || (draft.latest == shape && draft.dragging == dragging)) return
    // During a continuous drag only the first input clears the native preview. Subsequent
    // samples update the path directly, without cancelling or queuing another brush stroke.
    val pathDrag = dragging && !quickShapePerPointPressureEnabled && !hasSelection && !isEraserMode &&
        !brushParams.textureEnabled && brushParams.scatter <= 0.15 && layers.getOrNull(draft.layer)?.alphaLocked != true &&
        brushParams.paintOpId in pathBrushes && brushParams.compositeOp in pathComposites
    if (pathDrag && draft.pathDrag) {
        draft.latest = shape
        if (draft.pathPreview?.visibleAt(tileRevision) == true) canvasHost?.requestCanvasInvalidate()
        return
    }
    draft.pathDrag = pathDrag
    val target = QuickShapeTarget(++draft.generation, shape, draft.latest, dragging, pathDrag, translationBase)
    draft.dragging = dragging
    draft.latest = shape
    draft.pending = null
    val animated = animate && uiAnimationSpeed != com.reverie.paint.model.UiAnimationSpeed.OFF
    draft.motion = if (animated) target else null
    if (!animated) previewQuickShapeFrame(draft, target, 1f)
}

/** At most one native replay in flight. New pointer samples replace the waiting frame. */
internal fun PaintViewModel.previewQuickShapeFrame(
    draft: QuickShapeDraft, target: QuickShapeTarget, progress: Float,
) {
    if (quickShapeDraft !== draft || quickShapeCommitting || target.generation != draft.generation) return
    if (draft.rendering) {
        draft.pending = QuickShapeFrame(target, progress)
        return
    }
    draft.rendering = true
    runCore(render = false, after = {
        draft.rendering = false
        val next = draft.pending
        draft.pending = null
        if (next != null) previewQuickShapeFrame(draft, next.target, next.progress)
    }) {
        if (quickShapeDraft !== draft || quickShapeCommitting || quickShapeSession.isStashBlocked) return@runCore
        if (target.pathDrag) {
            if (draft.pathPreview != null && quickShapeSession.phase == QuickShapePhase.StashOnly) {
                canvasHost?.requestCanvasInvalidate()
                return@runCore
            }
            val pressure = QuickShapePressure.average(draft.original)
            val fraction = if (brushPressureEnabled) ReverieCoreBridge.brushPressureFraction(pressure) else 1f
            val width = measureQuickShapeWidth(draft, brushSize.toFloat() * fraction.coerceIn(0f, 1f))
            if (quickShapeReplaySeed < 0) quickShapeReplaySeed = ReverieCoreBridge.currentStrokeSeed()
            if (!clearQuickShapeInk(-target.generation)) return@runCore
            quickShapeSession.previewCleared()
            draft.pathPreview = QuickShapePathPreview(width, tileRevision + 1)
            doRender()
            canvasHost?.requestCanvasInvalidate()
            return@runCore
        }
        val samples = if (target.dragging) {
            draft.drag.frame(
                draft.original, draft.recognizedShape, target.shape, quickShapePerPointPressureEnabled,
                target.translationBase,
            )
        } else if (progress < 1f || target.morph != null) {
            val morph = target.morph ?: QuickShapeMorph(
                draft.original, draft.recognizedShape, target.previous, target.shape, quickShapePerPointPressureEnabled,
            ).also { target.morph = it }
            morph.frame(progress)
        } else null
        // Only the exact end frame may be committed without replay. Publish once, after all branches.
        val generation = if (target.dragging || progress < 1f) -target.generation else target.generation
        executePreviewStep(generation, target.shape, samples)
        renderQuickShapeInk(draft)
    }
}

// Render thread only, before clearing the open stroke. Read the published display directly.
private fun PaintViewModel.measureQuickShapeWidth(draft: QuickShapeDraft, fallback: Float): Float {
    val samples = draft.lastNativeSamples ?: return fallback
    if (renderW != draft.width || renderH != draft.height || quickShapeSession.phase != QuickShapePhase.PreviewOpen) {
        return fallback
    }
    val tiles = displayTiles.drawable()
    if (tiles?.window != null) return fallback
    val bitmap = displayBitmap
    return QuickShapeWidth.measure(samples, brushSize.toFloat(), fallback) { x, y ->
        if (x !in 0 until draft.width || y !in 0 until draft.height) return@measure null
        if (tiles != null) {
            val grid = tiles.grid
            val index = grid.tileIndexAt(x, y)
            if (index < 0) return@measure null
            val tile = tiles.tiles.get(index) ?: return@measure null
            if (tile.isRecycled) null else tile.getPixel(x % grid.tileSize, y % grid.tileSize)
        } else if (bitmap != null && !bitmap.isRecycled && x < bitmap.width && y < bitmap.height) {
            bitmap.getPixel(x, y)
        } else null
    }
}

// Keep the path until the frame containing the actual brush stroke reaches the canvas.
private fun PaintViewModel.renderQuickShapeInk(draft: QuickShapeDraft) {
    val preview = draft.pathPreview
    if (preview != null) preview.endRevision = tileRevision + 1
    doRender()
    if (preview != null) {
        draft.pathPreview = null
        canvasHost?.requestCanvasInvalidate()
    }
}

internal fun PaintViewModel.updateQuickShapePreview() {
    val shape = activeQuickShape ?: return
    requestQuickShapePreview(shape, animate = true)
}

private fun PaintViewModel.clearQuickShapeInk(generation: Int): Boolean {
    val action = quickShapeSession.preview(generation)
    when (action) {
        QuickShapeAction.StashCancelOriginalReplay -> {
            val ok = ReverieCoreBridge.stashOpenStrokePatch()
            if (!ok) {
                quickShapeSession.stashFailed()
                mainHandler.post {
                    showActionToast(R.string.quick_shape_stroke_too_large, R.drawable.ic_alert_triangle)
                }
                return false
            }
            ReverieCoreBridge.touchStrokeCancel()
        }
        QuickShapeAction.CancelPreviewReplay -> {
            ReverieCoreBridge.touchStrokeCancel()
        }
        QuickShapeAction.RevertRestoreReplay -> {
            ReverieCoreBridge.revertOpenRestorePatch()
        }
        QuickShapeAction.ReplayOnly -> {
            // StashOnly 阶段：纯重放，绝不再调用 stash
        }
        QuickShapeAction.RefuseAndKeepOriginal -> {
            return false
        }
        else -> return false
    }

    return true
}

private fun PaintViewModel.executePreviewStep(
    generation: Int, targetShape: QuickShapeResult, frame: FloatArray? = null,
): Boolean {
    val draft = quickShapeDraft ?: return false
    if (quickShapeReplaySeed < 0) quickShapeReplaySeed = ReverieCoreBridge.currentStrokeSeed()
    if (!clearQuickShapeInk(generation)) return false
    val samples = frame ?: QuickShapeReplay.samples(
        draft.original,
        targetShape,
        quickShapePerPointPressureEnabled,
        draft.recognizedShape
    )
    if (samples.size < 12) {
        handleReplayFailure(generation)
        return false
    }

    var replaySuccess = false
    var fallbackBranches: List<FloatArray> = emptyList()
    try {
        ReverieCoreBridge.setStrokeReplaySeed(quickShapeReplaySeed)
        ReverieCoreBridge.setStrokeReplayClock(QuickShapeReplay.PIXELS_PER_SECOND)
        fallbackBranches = replayQuickShapeOpenWithSymmetry(
            samples, draft.symmetryGuide, draft.width, draft.height, draft.batch,
        )
        replaySuccess = true
    } catch (t: Throwable) {
        android.util.Log.e("ReverieCore", "QuickShape replay batch failed", t)
    } finally {
        ReverieCoreBridge.setStrokeReplayClock(0.0)
    }
    draft.fallbackMirrorBranches7 = fallbackBranches

    val hadInk = replaySuccess && ReverieCoreBridge.lastFlushHadInk()
    return if (hadInk) {
        draft.lastNativeSamples = samples
        quickShapeSession.replayFinished(hadInk = true, generation = generation)
        true
    } else {
        handleReplayFailure(generation)
        false
    }
}

private fun PaintViewModel.handleReplayFailure(generation: Int) {
    ReverieCoreBridge.touchStrokeCancel()
    val restored = ReverieCoreBridge.restoreStashedStrokePatchOpen()
    if (restored) {
        quickShapeSession.restoreSucceeded(generation)
    } else {
        quickShapeSession.restoreFailed() // 进入 StashOnly，绝不回 OriginalOpen
        android.util.Log.e("ReverieCore", "Failed to restore stashed stroke patch")
    }
    mainHandler.post {
        showActionToast(R.string.quick_shape_failed, R.drawable.ic_line)
    }
}


internal fun PaintViewModel.commitQuickShape(onFinished: ((Boolean) -> Unit)? = null) {
    val draft = quickShapeDraft
    val shape = activeQuickShape
    if (draft == null || shape == null || quickShapeCommitting || renderHandler == null) {
        onFinished?.invoke(false)
        return
    }
    if (currentLayerIndex != draft.layer || anim.currentTime != draft.frame ||
        docWidth != draft.width || docHeight != draft.height || canvasCreatedTime != draft.documentCreatedTime
    ) {
        showActionToast(R.string.quick_shape_context_changed, R.drawable.ic_line)
        onFinished?.invoke(false)
        cancelQuickShape()
        return
    }

    draft.pending = null
    quickShapeCommitting = true
    var success = false

    runCore(render = false, after = {
        quickShapeCommitting = false
        if (success) {
            totalStrokes++
            strokesSinceLastAutoSave++
            lastStrokeEndElapsedMs = android.os.SystemClock.elapsedRealtime()
            activeQuickShape = null
            quickShapeDraft = null
            isQuickShapeEditing = false
            refreshLayerThumbs()
            triggerTimelapseCapture(isChanged = true)
        }
        onFinished?.invoke(success)
    }) {
        val gen = draft.generation
        val coreAction = quickShapeSession.commit(gen)
        when (coreAction) {
            QuickShapeAction.EndPreview -> {
                commitQuickShapeStrokeWithFallback(draft.fallbackMirrorBranches7)
                ReverieCoreBridge.discardStashedStrokePatch()
                isModified = true
                onPaintingActivity()
                success = true
            }
            QuickShapeAction.ReplayThenEnd -> {
                val replayed = executePreviewStep(gen, shape)
                if (replayed && quickShapeSession.phase == QuickShapePhase.PreviewOpen) {
                    commitQuickShapeStrokeWithFallback(draft.fallbackMirrorBranches7)
                    ReverieCoreBridge.discardStashedStrokePatch()
                    isModified = true
                    onPaintingActivity()
                    success = true
                } else {
                    success = false
                }
            }
            QuickShapeAction.EndOriginal -> {
                ReverieCoreBridge.touchStrokeEnd()
                isModified = true
                onPaintingActivity()
                success = true
            }
            else -> {
                success = false
            }
        }
        if (success) onAnimationStrokeFinished()
        ReverieCoreBridge.setStrokeReplaySeed(-1)
        renderQuickShapeInk(draft)
    }
}

/** Cancel means keep the freehand stroke, not silently delete the user's drawing. */
internal fun PaintViewModel.cancelQuickShape() {
    val draft = quickShapeDraft ?: return
    if (quickShapeCommitting || renderHandler == null) return

    if (draft.stage == QuickShapeStage.HOLDING) onStylusStrokeEnded()
    draft.pending = null
    quickShapeCommitting = true
    var closeEditor = false
    runCore(render = false, after = {
        quickShapeCommitting = false
        if (closeEditor) {
            totalStrokes++
            strokesSinceLastAutoSave++
            lastStrokeEndElapsedMs = android.os.SystemClock.elapsedRealtime()
            isModified = true
            onPaintingActivity()
            activeQuickShape = null
            quickShapeDraft = null
            isQuickShapeEditing = false
            refreshLayerThumbs()
        }
    }) {
        val coreAction = quickShapeSession.cancel()
        when (coreAction) {
            QuickShapeAction.EndOriginal -> {
                ReverieCoreBridge.touchStrokeEnd()
                closeEditor = true
            }
            QuickShapeAction.CancelPreviewCommitStash -> {
                ReverieCoreBridge.touchStrokeCancel()
                if (draft.symmetryGuide != null) {
                    // 对称模式下 m_strokeStash 仅覆盖主笔包围盒，取消时按原采样全分支重放并单步提交
                    ReverieCoreBridge.discardStashedStrokePatch()
                    replayAndCommitOriginalWithSymmetry(draft)
                    closeEditor = true
                } else {
                    val restored = ReverieCoreBridge.restoreStashedStrokePatchOpen()
                    if (restored) {
                        ReverieCoreBridge.commitStashedStrokePatch()
                        closeEditor = true
                    } else {
                        quickShapeSession.restoreFailed() // 进入 StashOnly，保持编辑器打开
                    }
                }
            }
            QuickShapeAction.CommitRestore -> {
                ReverieCoreBridge.commitStashedStrokePatch()
                closeEditor = true
            }
            QuickShapeAction.RestoreAndCommitStash -> {
                if (draft.symmetryGuide != null) {
                    ReverieCoreBridge.discardStashedStrokePatch()
                    replayAndCommitOriginalWithSymmetry(draft)
                    closeEditor = true
                } else {
                    val restored = ReverieCoreBridge.restoreStashedStrokePatchOpen()
                    if (restored) {
                        ReverieCoreBridge.commitStashedStrokePatch()
                        closeEditor = true
                    } else {
                        // 写回依然失败，继续留在 StashOnly，不关编辑器
                    }
                }
            }
            else -> {}
        }
        if (closeEditor) onAnimationStrokeFinished()
        ReverieCoreBridge.setStrokeReplaySeed(-1)
        renderQuickShapeInk(draft)
    }
}

/**
 * 重放主笔 (保持原生笔触打开), 若处于对称模式则同步通过 `touchStrokeMirrorBatch` 实时镜像出墨。
 * @return 若引擎拒绝实时镜像 (如双笔刷/蒙版等回退画笔), 返回待提交阶段补画的 7 元镜像分支列表; 否则返回空列表。
 */
private fun replayQuickShapeOpenWithSymmetry(
    samples: FloatArray,
    symmetryGuide: DrawingGuideConfig?,
    docWidth: Int,
    docHeight: Int,
    batch: FloatArray,
): List<FloatArray> {
    ReverieCoreBridge.touchStrokeStartWithSensors(
        samples[0].toDouble(), samples[1].toDouble(), samples[2].toDouble(),
        samples[3].toDouble(), samples[4].toDouble(), samples[5].toDouble(),
    )
    var offset = 6
    while (offset < samples.size) {
        val length = minOf(batch.size, samples.size - offset)
        samples.copyInto(batch, 0, offset, offset + length)
        ReverieCoreBridge.touchStrokeMoveBatch(batch, length / 6)
        offset += length
    }
    if (symmetryGuide == null) return emptyList()
    val branches7 = QuickShapeAssistPolicy.buildSymmetricReplayBranches7(
        samples,
        symmetryGuide,
        docWidth,
        docHeight,
    )
    if (branches7.isEmpty()) return emptyList()

    val seq = quickShapeMirrorSeqGen.incrementAndGet().let { if (it <= 0) 0x4000_0001 else it }
    ReverieCoreBridge.setMirrorStrokeSeq(seq)
    for (bIdx in branches7.indices) {
        val b = branches7[bIdx]
        val res = ReverieCoreBridge.touchStrokeMirrorBatch(b, b.size / QuickShapeAssistPolicy.STRIDE_7, bIdx, seq)
        if (res != 1) {
            return branches7
        }
    }
    return emptyList()
}

private fun commitQuickShapeStrokeWithFallback(fallbackBranches7: List<FloatArray>) {
    if (fallbackBranches7.isEmpty()) {
        ReverieCoreBridge.touchStrokeEnd()
        return
    }
    ReverieCoreBridge.beginUndoMacro("QuickShape Symmetry")
    try {
        ReverieCoreBridge.touchStrokeEnd()
        val batch = FloatArray(PaintViewModel.STROKE_BATCH_CAPACITY * 6)
        for (branch7 in fallbackBranches7) {
            val s6 = QuickShapeAssistPolicy.repackBranch7To6(branch7)
            if (s6.size < 12) continue
            ReverieCoreBridge.touchStrokeStartWithSensors(
                s6[0].toDouble(), s6[1].toDouble(), s6[2].toDouble(),
                s6[3].toDouble(), s6[4].toDouble(), s6[5].toDouble(),
            )
            var offset = 6
            while (offset < s6.size) {
                val length = minOf(batch.size, s6.size - offset)
                s6.copyInto(batch, 0, offset, offset + length)
                ReverieCoreBridge.touchStrokeMoveBatch(batch, length / 6)
                offset += length
            }
            ReverieCoreBridge.touchStrokeEnd()
        }
    } finally {
        try {
            ReverieCoreBridge.endUndoMacro()
        } catch (_: Throwable) {}
    }
}

private fun PaintViewModel.replayAndCommitOriginalWithSymmetry(draft: QuickShapeDraft) {
    if (draft.original.size < 12) return
    try {
        ReverieCoreBridge.setStrokeReplaySeed(quickShapeReplaySeed)
        ReverieCoreBridge.setStrokeReplayClock(QuickShapeReplay.PIXELS_PER_SECOND)
        val fallback = replayQuickShapeOpenWithSymmetry(
            draft.original,
            draft.symmetryGuide,
            draft.width,
            draft.height,
            draft.batch,
        )
        commitQuickShapeStrokeWithFallback(fallback)
    } catch (t: Throwable) {
        android.util.Log.e("ReverieCore", "QuickShape symmetry cancel replay failed", t)
    } finally {
        ReverieCoreBridge.setStrokeReplayClock(0.0)
    }
}

/**
 * 胶囊轴向按钮: 精确摆到指定朝向 (水平 0 / 垂直 90 / 45 度), 不受识别期容差限制。
 * 改 activeQuickShape 并触发预览, 提交路径不变。
 */
internal fun PaintViewModel.snapQuickShapeToAngle(targetDeg: Float) {
    if (!targetDeg.isFinite()) return
    val shape = activeQuickShape ?: return
    val updated = QuickShapeGeometry.snappedToAngle(shape, targetDeg)
    if (updated != shape) {
        activeQuickShape = updated
        requestQuickShapePreview(updated, animate = true)
    }
}

/** 胶囊旋转按钮: 逆时针为正, 单位度 */
internal fun PaintViewModel.rotateQuickShapeBy(deltaDeg: Float) {
    if (!deltaDeg.isFinite()) return
    val shape = activeQuickShape ?: return
    val updated = QuickShapeGeometry.rotatedBy(shape, deltaDeg * (PI.toFloat() / 180f))
    activeQuickShape = updated
    requestQuickShapePreview(updated, animate = true)
}

/** 胶囊缩放按钮: factor > 1 放大 */
internal fun PaintViewModel.scaleQuickShapeBy(factor: Float) {
    if (!factor.isFinite() || factor <= 0f) return
    val shape = activeQuickShape ?: return
    val updated = QuickShapeGeometry.scaledBy(shape, factor)
    activeQuickShape = updated
    requestQuickShapePreview(updated, animate = true)
}
