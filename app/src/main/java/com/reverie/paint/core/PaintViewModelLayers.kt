/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap
import androidx.annotation.StringRes
import com.reverie.paint.R
import com.reverie.paint.model.LayerCollabPermission
import com.reverie.paint.model.LayerGroupInsertion
import com.reverie.paint.model.LayerMaskType
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.LayerOrderNode
import com.reverie.paint.model.OptimisticLayerPlacement
import com.reverie.paint.model.SettledTilePolicy
import com.reverie.paint.model.collectAttachedMaskIndices
import com.reverie.paint.model.computeOptimisticMoveRelative
import com.reverie.paint.model.computeOptimisticMoveToGroup
import com.reverie.paint.model.layerGroupInsertion

internal fun PaintViewModel.engineBusy(): Boolean =
    // pendingCoreOps 在笔画批次排队与每次引擎操作期间都 >0 (比 strokeBatchQueued
    // 覆盖面更广), hQueued 则覆盖渲染线程消息队列里还压着的任务
    pendingCoreOps.get() > 0 || hQueued() > 0

internal fun PaintViewModel.findLayerAndAncestorIds(targetIndex: Int): Set<Long> {
    val list = layers
    val indices = SettledTilePolicy.findLayerAndAncestorIndices(
        targetIndex = targetIndex,
        layerCount = list.size,
        depth = { list[it].depth },
        isGroup = { list[it].isGroup },
    )
    return indices.mapNotNull { list.getOrNull(it)?.id }.toSet()
}

internal fun PaintViewModel.notifyLayerChanged(
    forceThumbs: Boolean = true,
    immediateRender: Boolean = true,
    /**
     * 本次变更是否改动了图层像素。
     *
     * 只有填充 / 滤镜 / 导入这类"直接改内容但不走 touchEnd"的路径需要传 true,
     * 用于触发洋葱皮缓存失效。改名、显隐、排序、增删图层都不碰像素, 保持默认
     * false —— 见函数末尾的说明。
     */
    pixelChanged: Boolean = false,
    /**
     * 本次变更是否真的改动了文档内容/结构。
     *
     * 纯**选中/切换**类操作 (点图层、播放中切层) 传 false: 不标 isModified、
     * 不置 hasPendingMajorOp。选中不改内容, 下一次真实变更会顺带把选中索引存档;
     * 若不区分, 每次点图层都会在 1s 内拉响自动保存 —— 大工程全量保存耗时可达
     * 十秒级并占住渲染线程, 是「点击图层卡顿」的直接来源。
     */
    contentChanged: Boolean = true,
) {
    if (contentChanged) {
        isModified = true
        hasPendingMajorOp = true
        triggerTimelapseCapture(isChanged = true)
    }
    onPaintingActivity()
    syncLayersFromNative()
    // 分格镜像重扫: 分格会话中或已有分格/跨格容器时, 任何图层结构变化都可能让
    // 分格索引漂移, 从引擎重扫一次 (无分格时零开销, 见 PaintViewModelPanels.kt)。
    if (panelSessionActive() || panels.isNotEmpty() || panelCrossContainerIdx >= 0) {
        refreshPanels()
    }
    // Mirror the C++ solo raw-mode flag into Compose state so the solo
    // floating panel's chips re-highlight immediately after a toggle
    soloRawMode = ReverieCoreBridge.layerSoloRawMode()
    layerRevision++
    if (contentChanged) com.reverie.paint.core.plugin.PluginEvents.post("layers.changed")
    // Structural/attribute changes can shift layer indexes and invalidate
    // index-keyed thumbnails, so force a fresh render (the 400ms throttle
    // would otherwise skip it and show another layer's stale thumbnail).
    // Undo/redo passes forceThumbs=false + immediateRender=false so a fast
    // undo chain merges into one thumbnail refresh and one frame render.
    refreshLayerThumbs(force = forceThumbs)
    // 动画时间轴: 图层内容变了, 帧块里的画面缩略图也要跟着重取。
    // 非动画文档下 anim.enabled 为 false, 这里等同空操作。
    if (anim.enabled) {
        anim.thumbRevision++
        syncAnimationFromNativeAfter()
    }
    // 洋葱皮缓存失效: 只有"真的改了像素"的路径才传 pixelChanged=true。
    //
    // notifyLayerChanged 是图层操作的公共出口 (改名 / 显隐 / 排序 / 增删 /
    // 滤镜 / 填充 / 导入 / 撤销重做), 其中改名、显隐、排序都不碰像素,
    // 对它们丢缓存纯属浪费 —— 缓存被丢弃意味着下一次渲染要把前后 N 帧全部
    // 重新 writeFrameToDevice + bitBlt, 是逐帧作画里最贵的一步。
    // 默认 false, 由改像素的调用方显式打开。
    if (anim.enabled && pixelChanged) {
        runCore(render = false) { ReverieCoreBridge.flushOnionSkinCaches() }
    }
    scheduleRender(immediate = immediateRender)
    // 撤回条刻度同步: undo/redo 之外的历史变化 (图层结构操作 / undoLimit 修剪
    // 等经本函数出口的路径) 也可能改变 undo/redo 计数, 撤回条显示期间补一次
    // 不可见时由下次打开路径对齐。
    if (historySession.needsCounts) {
        refreshUndoCounts()
    }
}

internal fun PaintViewModel.generateDefaultLayerName(): String {
    val base = getString(R.string.layer_default_paint_layer_base).ifBlank { "Paint Layer" }
    val existing = layers.map { it.name }
    var idx = 1
    val regex = Regex("""^(?:${Regex.escape(base)}|颜料图层|Paint Layer)\s*(\d+)$""", RegexOption.IGNORE_CASE)
    for (name in existing) {
        val match = regex.find(name.trim())
        if (match != null) {
            val num = match.groupValues[1].toIntOrNull() ?: 0
            if (num >= idx) idx = num + 1
        }
    }
    return getString(R.string.layer_default_paint_layer, idx).ifBlank { "$base $idx" }
}

private fun PaintViewModel.generateIndexedLayerName(
    @StringRes baseRes: Int,
    @StringRes indexedRes: Int,
    legacyBaseZh: String,
    legacyBaseEn: String,
): String {
    val base = getString(baseRes).ifBlank { legacyBaseEn }
    val existing = layers.map { it.name }
    var idx = 1
    val regex = Regex(
        """^(?:${Regex.escape(base)}|${Regex.escape(legacyBaseZh)}|${Regex.escape(legacyBaseEn)})\s*(\d+)?$""",
        RegexOption.IGNORE_CASE,
    )
    var hasPlain = false
    for (name in existing) {
        val match = regex.find(name.trim())
        if (match != null) {
            val numStr = match.groupValues[1]
            if (numStr.isEmpty()) {
                hasPlain = true
            } else {
                val num = numStr.toIntOrNull() ?: 0
                if (num >= idx) idx = num + 1
            }
        }
    }
    return if (!hasPlain && idx == 1) base else getString(indexedRes, idx).ifBlank { "$base $idx" }
}

internal fun PaintViewModel.generateDefaultFillLayerName(): String =
    generateIndexedLayerName(R.string.layer_default_fill, R.string.layer_default_fill_indexed, "填充图层", "Fill Layer")

internal fun PaintViewModel.generateDefaultFilterLayerName(): String =
    generateIndexedLayerName(R.string.layer_default_filter, R.string.layer_default_filter_indexed, "滤镜图层", "Filter Layer")

internal fun PaintViewModel.generateDefaultStrokeLayerName(): String =
    generateIndexedLayerName(R.string.layer_default_stroke, R.string.layer_default_stroke_indexed, "描边图层", "Stroke Layer")

internal fun PaintViewModel.generateDefaultGroupName(): String =
    generateIndexedLayerName(R.string.layer_default_group, R.string.layer_default_group_indexed, "图层组", "Group")

/** 主线程截取选中组的状态，避免排队时的切层或展开操作影响本次新建。 */
internal fun PaintViewModel.newLayerInsertion(groupingIds: Set<Long> = emptySet()): LayerGroupInsertion {
    val index = currentLayerIndex
    val group = layers.getOrNull(index)?.takeIf { it.isGroup } ?: return LayerGroupInsertion()
    return layerGroupInsertion(
        groupId = group.id,
        collapsed = isGroupCollapsed(group.id),
        panelContainer = index == panelRootGroupIdx || index == panelCrossContainerIdx ||
            panelIdForGroupRow(index) != null,
        groupingIds = groupingIds,
    )
}

/** 仅在引擎线程调用。直接在目标位置创建，避免二次移动打断剪切链或增加撤销步骤。 */
internal fun LayerGroupInsertion.addLayer(
    name: String,
    type: Int = LayerNodeType.PAINT,
    fillColor: Int = 0,
): Boolean = ReverieCoreBridge.addLayerWithType(name, type, fillColor, groupId, aboveGroup)

internal inline fun PaintViewModel.executeAddLayerSafely(
    wasInsidePanel: Boolean,
    action: () -> Unit,
) {
    action()
    val s = scanEnginePanels()
    if (s.rootIdx < 0) return
    val newIdx = ReverieCoreBridge.currentLayerIndex()
    if (newIdx < 0 || newIdx !in s.layers.indices) return

    if (!wasInsidePanel) {
        // 用户原先不在具体分格内: 严禁新层被意外卷入分格根组
        val rootDepth = s.layers[s.rootIdx].depth
        var isInsideRoot = false
        if (newIdx > s.rootIdx) {
            isInsideRoot = true
            for (i in s.rootIdx + 1..newIdx) {
                if (s.layers[i].depth <= rootDepth) {
                    isInsideRoot = false
                    break
                }
            }
        }
        if (isInsideRoot) {
            ReverieCoreBridge.moveLayerRelative(newIdx, s.rootIdx, true)
        }
    } else {
        // 用户原先在某个具体分格内: 就地保留在当前分格组, 确保边框层黑框压顶
        ensurePanelBordersOnTop(s)
    }
}

internal fun PaintViewModel.addLayer() {
    discardTransientTransformSelection()
    val defaultName = generateDefaultLayerName()
    Breadcrumbs.record("Layer", "Add layer: $defaultName")
    addLayerWithType(defaultName, LayerNodeType.PAINT)
}

internal fun PaintViewModel.importImageToNewLayer(
    bitmap: Bitmap,
    layerName: String = "",
    onComplete: () -> Unit = {},
) {
    val session = documentTasks
    clearLayerSelection()
    val defaultImportName = getString(R.string.layer_default_import_image).ifBlank { "Imported Image" }
    val finalName = layerName.ifBlank { defaultImportName }
    val insertion = newLayerInsertion()
    var added = false
    var stamped = false
    val pids = currentPaintingPanelIds()
    val wasInside = pids.isNotEmpty()
    if (wasInside) {
        collapsedPanelIds = collapsedPanelIds - pids
    }
    runCore(
        after = {
            if (documentTasks !== session) return@runCore
            clearLayerSelection()
            notifyLayerChanged(pixelChanged = stamped, contentChanged = added)
            if (stamped) onComplete() else showActionToast(R.string.canvas_toast_image_load_failed)
        },
    ) {
        try {
            executeAddLayerSafely(wasInside) {
                added = insertion.addLayer(finalName)
                if (!added) return@runCore
                initializeNewAnimationCel()
            }
            val placement = ImageImportHelper.calculateFitPlacement(
                docW = coreW,
                docH = coreH,
                imgW = bitmap.width,
                imgH = bitmap.height,
                maxRatio = 0.8f,
            )
            val scaledBmp = if (placement.targetW != bitmap.width || placement.targetH != bitmap.height) {
                Bitmap.createScaledBitmap(bitmap, placement.targetW, placement.targetH, true)
            } else {
                bitmap
            }
            val stampBmp = ImageImportHelper.swapRedAndBlueForStamp(scaledBmp)
            try {
                ReverieCoreBridge.stampBitmap(placement.x, placement.y, stampBmp)
                stamped = true
            } finally {
                stampBmp.recycle()
            }
            if (scaledBmp != bitmap) {
                scaledBmp.recycle()
            }
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}

internal fun PaintViewModel.removeLayer() {
    removeLayer(currentLayerIndex)
}

internal fun PaintViewModel.removeLayer(index: Int) {
    if (isLayerBackendBusy()) return
    // 引擎侧 `ReverieCore::removeLayer` 对「背景层 / 锁定图层 / 越界索引」是**静默 return**
    // (JNI 不返回值), 表现就是「点了删除、面板关了、图层还在」, 日志里连一行都没有 ——
    // 真机反馈里「删不掉图层」就是这么来的。这里先在镜像上挡一层并给出明确反馈,
    // 不再把注定被拒绝的请求发进引擎。
    if (index < 0) {
        showActionToast(R.string.toast_layer_delete_stale, R.drawable.ic_trash)
        return
    }
    if (index == 0) {
        showActionToast(R.string.toast_layer_delete_background, R.drawable.ic_trash)
        return
    }
    val target = layers.getOrNull(index)
    if (target == null) {
        showActionToast(R.string.toast_layer_delete_stale, R.drawable.ic_trash)
        return
    }
    if (target.locked) {
        showActionToast(R.string.toast_layer_delete_locked, R.drawable.ic_lock)
        return
    }
    if (!ensureCollabLayerDeletable(index)) {
        return
    }
    if (anim.enabled) {
        // 动画文档里"轨道就是图层": 图层面板的删除只清当前帧格的内容,
        // 不删图层/轴 (整条轴删除走时间轴长按标题的确认入口)。
        if (target.nodeType == 0 && index != anim.backgroundLayerIndex &&
            index != anim.foregroundLayerIndex
        ) {
            animationRemoveKeyframe(index)
        } else {
            animationRequestDeleteTrack(index)
        }
        return
    }
    discardTransientTransformSelection()
    clearLayerSelection()
    cancelLayerContentFlash()
    if (active3DLayers.containsKey(target.id)) {
        active3DLayers = active3DLayers - target.id
    }
    if (activeTextLayers.containsKey(target.id)) {
        activeTextLayers = activeTextLayers - target.id
        if (editingTextLayerId == target.id) {
            editingTextLayerId = null
            editingTextItemId = null
            isTypographyEditing = false
            typographySnapGuides = emptyList()
        }
    }
    Breadcrumbs.record("Layer", "Remove layer: $index")
    runLayerCore(after = {
        clearLayerSelection()
        notifyLayerChanged()
    }) {
        ReverieCoreBridge.removeLayer(index)
    }
}

internal fun PaintViewModel.removeSelectedLayers() {
    if (isLayerBackendBusy()) return
    val selected = selectedLayerIndices.filter { it > 0 }.distinct()
    if (selected.isEmpty()) return

    val selectedLayers = selected.mapNotNull { layers.getOrNull(it) }
    val deletable = selectedLayers.filter { !it.isBackground && !it.locked && canDeleteLayerInCollab(it) }
    if (deletable.isEmpty()) {
        val toastRes = if (collab.isActive && selectedLayers.any { !it.isBackground && !it.locked }) {
            R.string.collab_layer_delete_no_permission
        } else {
            R.string.toast_layer_delete_locked
        }
        showActionToast(toastRes, R.drawable.ic_lock)
        return
    }
    val hasLockedSkipped = deletable.size < selectedLayers.size
    val targetIds = deletable.map { it.id }.toSet()

    if (anim.enabled) {
        for (layer in deletable.sortedByDescending { it.index }) {
            removeLayer(layer.index)
        }
        return
    }

    discardTransientTransformSelection()
    clearLayerSelection()
    cancelLayerContentFlash()
    for (layer in deletable) {
        if (active3DLayers.containsKey(layer.id)) {
            active3DLayers = active3DLayers - layer.id
        }
        if (activeTextLayers.containsKey(layer.id)) {
            activeTextLayers = activeTextLayers - layer.id
            if (editingTextLayerId == layer.id) {
                editingTextLayerId = null
                editingTextItemId = null
                isTypographyEditing = false
                typographySnapGuides = emptyList()
            }
        }
    }
    val undoLabel = appContext.getString(R.string.layer_batch_delete_undo)
    Breadcrumbs.record("Layer", "Batch remove layers: ${targetIds.size}")
    runLayerCore(after = {
        clearLayerSelection()
        notifyLayerChanged()
        if (hasLockedSkipped) {
            showActionToast(R.string.toast_layer_delete_locked, R.drawable.ic_lock)
        }
    }) {
        ReverieCoreBridge.beginUndoMacro(undoLabel)
        try {
            for (idx in (ReverieCoreBridge.layerCount() - 1) downTo 1) {
                val id = ReverieCoreBridge.layerId(idx)
                if (id in targetIds && !ReverieCoreBridge.layerLocked(idx)) {
                    ReverieCoreBridge.removeLayer(idx)
                }
            }
        } finally {
            ReverieCoreBridge.endUndoMacro()
        }
    }
}

internal fun findCoreLayerIndexById(layerId: Long): Int {
    val count = ReverieCoreBridge.layerCount()
    for (idx in 0 until count) {
        if (ReverieCoreBridge.layerId(idx) == layerId) return idx
    }
    return -1
}

internal fun PaintViewModel.selectLayerById(layerId: Long) {
    val idx = layers.indexOfFirst { it.id == layerId }
    if (idx >= 0) {
        setCurrentLayer(idx)
    }
}

internal fun PaintViewModel.setCurrentLayer(i: Int) {
    val newLayer = layers.getOrNull(i) ?: return
    val targetLayerId = newLayer.id
    val session = documentTasks
    Breadcrumbs.record("Layer", "Set current layer: $i")
    val changed = currentLayerIndex != i

    currentLayerIndex = i
    if (changed) {
        discardTransientTransformSelection()
        // 选中索引随切后台时的静默保存落盘，不单独触发自动保存。
        selectionDirty = true
    }

    if (com.reverie.paint.model.TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(
            isTypographyEditing = isTypographyEditing,
            editingTextLayerId = editingTextLayerId,
            targetLayerId = targetLayerId,
            layerSwitched = changed,
        )
    ) {
        if (typographyConfig.text.isNotBlank()) {
            commitTypographyToCanvas()
        } else {
            cancelTypographyEditing()
        }
    }

    // 切层闪现提示: 短暂闪现新层内容, 帮用户确认当前画在哪一层
    // ("隐藏-查看-恢复"确认动作的自动化), 重复点当前层或隐藏层不触发
    if (changed && layerFlashEnabled && newLayer.visible) {
        requestLayerContentFlash(i)
    }

    if (changed && active3DLayers.containsKey(targetLayerId)) {
        // 进入 3D 参考图层时，清空引擎中可能留存的静止像素，完全交由实时 120Hz Canvas3DDrawer 接管
        ensure3DLayerClearedInCore(targetLayerId)
    }
    syncTextLayerToolLockState()
    // 纯选中: 不改内容, 不标脏、不拉自动保存引信 (见 notifyLayerChanged 注释)
    var confirmed = false
    runLayerCore(after = {
        if (session !== documentTasks) return@runLayerCore
        notifyLayerChanged(forceThumbs = false, contentChanged = false)
        // 异步切层期间可能发生重排或另一次切层。只发布仍选中目标的引擎索引。
        val active = currentLayerIndex
        if (changed && confirmed && layers.getOrNull(active)?.id == targetLayerId) {
            com.reverie.paint.core.plugin.PluginEvents.post("layer.activeChanged", active.toString())
        }
    }) {
        if (session !== documentTasks) return@runLayerCore
        // 目标已删除时不能回退到旧下标，否则会选中补位的另一层。
        val coreIdx = findCoreLayerIndexById(targetLayerId)
        if (coreIdx < 0) return@runLayerCore
        ReverieCoreBridge.setCurrentLayer(coreIdx)
        confirmed = ReverieCoreBridge.currentLayerIndex() == coreIdx
    }
}

internal fun PaintViewModel.layerBlendMode(i: Int) = ReverieCoreBridge.layerBlendMode(i)

internal fun PaintViewModel.setLayerBlendMode(
    i: Int,
    opId: String,
) {
    if (!ensureCollabLayerPropsEditable(i)) return
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(blendMode = opId) else item
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false) }) {
        ReverieCoreBridge.setLayerBlendMode(i, opId)
    }
}

internal fun PaintViewModel.toggleLayerVisible(i: Int) {
    if (i !in layers.indices) return
    if (layers[i].isBackground) {
        if (!ensureCollabHostForBackground()) return
    } else if (!ensureCollabLayerPropsEditable(i)) {
        return
    }
    val current = layers[i].visible
    val target = !current
    val perfT0 = android.os.SystemClock.elapsedRealtimeNanos()

    // 1. 立即乐观更新 UI 状态 (主线程即时响应，眼睛图标无延迟翻转)
    layers = layers.mapIndexed { idx, item ->
        if (idx == i) item.copy(visible = target) else item
    }
    layerRevision++

    if (!target && isTypographyEditing && editingTextLayerId != null) {
        val editIdx = layers.indexOfFirst { it.id == editingTextLayerId }
        if (editIdx >= 0 && isLayerEffectivelyHidden(editIdx)) {
            if (typographyConfig.text.isNotBlank()) {
                commitTypographyToCanvas()
            } else {
                cancelTypographyEditing()
            }
        }
    }

    // Record the TARGET visibility so replay sets it directly

    // 2. 异步在渲染线程调用 C++ 引擎切换显隐并重组投影 (runLayerCore 完成后自动触发 scheduleRender)
    val isSolo = ReverieCoreBridge.soloActive()
    val perfIdx = i
    runLayerCore(render = true, after = {
        PerfTrace.event(
            "toggleVisible",
            "roundTripMs" to (android.os.SystemClock.elapsedRealtimeNanos() - perfT0) / 1_000_000L,
            "idx" to perfIdx.toLong(),
            "visible" to (if (target) 1L else 0L),
        )
        isModified = true
        hasPendingMajorOp = true
        onPaintingActivity()
        if (isSolo) {
            // 独显模式下显隐联动可能影响多行，做全量同步
            syncLayersFromNative()
            soloRawMode = ReverieCoreBridge.layerSoloRawMode()
        } else {
            // 局部校验：若底层执行失败或与预期不一致，回滚为真实状态
            val actual = ReverieCoreBridge.layerVisible(i)
            if (i in layers.indices && layers[i].visible != actual) {
                layers = layers.mapIndexed { idx, item ->
                    if (idx == i) item.copy(visible = actual) else item
                }
            }
        }
        layerRevision++
        if (anim.enabled) {
            anim.thumbRevision++
            syncAnimationFromNativeAfter()
        }
    }) {
        ReverieCoreBridge.setLayerVisible(i, target)
    }
}

internal fun PaintViewModel.layerName(i: Int) = ReverieCoreBridge.layerName(i)

internal fun PaintViewModel.layerVisible(i: Int) = ReverieCoreBridge.layerVisible(i)

// ---- Full layer system ----
internal fun PaintViewModel.addGroupLayer() {
    if (isLayerBackendBusy()) return
    val selected = selectedLayerIndices.filter { it > 0 }.sorted()
    val selectedIds = selected.mapNotNull {
        layers.getOrNull(it)?.takeIf { l ->
            !l.locked && !l.isBackground && canModifyLayerPropsInCollab(l)
        }?.id
    }.toSet()
    clearLayerSelection()
    val groupName = generateDefaultGroupName()
    val insertion = newLayerInsertion(selectedIds)
    var added = false
    runLayerCore(after = {
        clearLayerSelection()
        notifyLayerChanged(contentChanged = added)
    }) {
        val allSelectedClipped = selectedIds.isNotEmpty() && (1 until ReverieCoreBridge.layerCount()).all { i ->
            ReverieCoreBridge.layerId(i) !in selectedIds || ReverieCoreBridge.layerClipped(i)
        }
        if (selectedIds.isNotEmpty()) {
            ReverieCoreBridge.beginUndoMacro(groupName)
        }
        try {
            added = insertion.addLayer(groupName, LayerNodeType.GROUP)
            if (selectedIds.isNotEmpty() && added) {
                val groupIdx = ReverieCoreBridge.currentLayerIndex()
                if (!allSelectedClipped && ReverieCoreBridge.layerClipped(groupIdx)) {
                    ReverieCoreBridge.setLayerClipped(groupIdx, false)
                }
                val indicesToMove = (1 until ReverieCoreBridge.layerCount()).filter { i ->
                    i != groupIdx && ReverieCoreBridge.layerId(i) in selectedIds && !ReverieCoreBridge.layerLocked(i)
                }
                if (indicesToMove.isNotEmpty()) {
                    ReverieCoreBridge.moveLayersToGroup(indicesToMove.toIntArray(), groupIdx)
                }
            }
        } finally {
            if (selectedIds.isNotEmpty()) {
                ReverieCoreBridge.endUndoMacro()
            }
        }
    }
}

internal fun PaintViewModel.copyLayer(i: Int) {
    if (isCopyingLayer) return
    if (!ensureCollabLayerTypeSupported(i)) return
    val source = layers.getOrNull(i) ?: return
    if (source.isGroup) {
        if (i == panelRootGroupIdx || i == panelCrossContainerIdx) return
        val panelId = panelIdForGroupRow(i)
        if (panelId != null) duplicatePanel(panelId) else copyLayerGroup(source)
        return
    }
    isCopyingLayer = true
    clearLayerSelection()
    val src3DState = active3DLayers[source.id]
    val srcTextState = activeTextLayers[source.id]
    runCore(after = {
        isCopyingLayer = false
        clearLayerSelection()
        notifyLayerChanged()
        if (src3DState != null) {
            val newLayer = layers.getOrNull(currentLayerIndex)
            if (newLayer != null) {
                active3DLayers = active3DLayers + (newLayer.id to src3DState.copy(layerId = newLayer.id))
                ensure3DLayerClearedInCore(newLayer.id)
            }
        }
        if (srcTextState != null) {
            val newLayer = layers.getOrNull(currentLayerIndex)
            if (newLayer != null) {
                activeTextLayers = activeTextLayers + (newLayer.id to srcTextState.map { it.copy(id = java.util.UUID.randomUUID().toString()) })
                syncTextLayerToolLockState()
            }
        }
    }) {
        val newIdx = ReverieCoreBridge.copyLayer(i)
        if (newIdx >= 0 && newIdx < ReverieCoreBridge.layerCount()) {
            val createdName = ReverieCoreBridge.layerName(newIdx)
            if (createdName.endsWith(" 副本")) {
                val base = createdName.removeSuffix(" 副本")
                val localizedName = getString(R.string.project_default_copy_name, base)
                if (localizedName.isNotBlank() && localizedName != createdName) {
                    ReverieCoreBridge.setLayerName(newIdx, localizedName)
                }
            }
        }
    }
}

internal fun PaintViewModel.isLayerEffectivelyLocked(index: Int): Boolean {
    val layer = layers.getOrNull(index) ?: return true
    if (layer.locked) return true
    var depth = layer.depth
    for (i in index - 1 downTo 0) {
        if (depth == 0) break
        val parent = layers[i]
        if (parent.depth < depth) {
            if (parent.locked) return true
            depth = parent.depth
        }
    }
    return false
}

private fun PaintViewModel.blockLockedVectorEdit(index: Int): Boolean {
    if (layers.getOrNull(index)?.nodeType != LayerNodeType.VECTOR || !isLayerEffectivelyLocked(index)) return false
    showActionToast(R.string.canvas_toast_layer_locked, R.drawable.ic_lock)
    return true
}

internal fun PaintViewModel.clearLayer(i: Int) {
    val layer = layers.getOrNull(i) ?: return
    if (isHistoryBlockedByTransform || isQuickShapeEditing || isStrokeSessionActive ||
        isFilterAdjustActive || historySession.busy || isBlockingLoading
    ) {
        showActionToast(R.string.layer_toast_finish_edit_before_clear, R.drawable.ic_clear_layer)
        return
    }
    if (blockLockedVectorEdit(i)) return
    if (layer.locked) {
        showActionToast(R.string.canvas_toast_layer_locked, R.drawable.ic_lock)
        return
    }
    if (layer.isBackground || layer.isGroup || layer.nodeType == LayerNodeType.ADJUSTMENT) {
        return
    }
    if (!ensureCollabLayerEditable(i)) {
        return
    }
    if (active3DLayers.containsKey(layer.id)) {
        // 像素撤销无法恢复 3D 模型和姿势，不能在清空时丢弃模型。
        showActionToast(R.string.layer_toast_clear_3d_unsupported, R.drawable.ic_clear_layer)
        return
    }
    if (activeTextLayers.containsKey(layer.id)) {
        showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
        return
    }
    val isMask = LayerNodeType.isMask(layer.nodeType)
    val session = documentTasks
    var cleared = false
    runLayerCore(render = false, after = {
        if (session !== documentTasks || !cleared) return@runLayerCore
        notifyLayerChanged(pixelChanged = true)
        showActionToast(
            if (isMask) R.string.layer_mask_toast_cleared else R.string.layer_toast_cleared,
            R.drawable.ic_clear_layer,
        )
    }) {
        // 等待引擎队列时，文档或图层顺序可能已经改变。
        if (session === documentTasks && i in 0 until ReverieCoreBridge.layerCount() &&
            ReverieCoreBridge.layerId(i) == layer.id
        ) {
            cleared = ReverieCoreBridge.clearLayer(i)
        }
    }
}

internal fun PaintViewModel.renameLayer(
    i: Int,
    name: String,
) {
    if (name.isBlank()) return
    if (!ensureCollabLayerPropsEditable(i)) return
    val trimmed = name.trim()
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(name = trimmed) else item
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false, immediateRender = false) }) {
        ReverieCoreBridge.setLayerName(i, trimmed)
    }
}

internal fun PaintViewModel.layerOpacity(i: Int) = ReverieCoreBridge.layerOpacity(i)

internal fun PaintViewModel.setLayerOpacity(
    i: Int,
    v: Double,
    preview: Boolean = false,
) {
    if (!ensureCollabLayerPropsEditable(i, showToast = !preview)) return
    if (preview) {
        if (!layerOpacityDragStarts.containsKey(i)) {
            val cur = layers.getOrNull(i)?.opacity ?: 1.0
            layerOpacityDragStarts[i] = cur
        }
        // Slider drag preview: apply without an undo step and render through
        // the 16ms throttle - no layer sync / thumbnail refresh / immediate
        // frame per tick, so dragging the slider stays smooth
        runCore(after = { scheduleRender(immediate = false) }) {
            ReverieCoreBridge.setLayerOpacityDirect(i, v)
        }
    } else {
        val startVal = layerOpacityDragStarts.remove(i)
        if (startVal != null && kotlin.math.abs(startVal - v) < 1e-4) {
            runCore(after = { scheduleRender(immediate = false) }) {
                ReverieCoreBridge.setLayerOpacityDirect(i, startVal)
            }
            return
        }
        if (i in layers.indices) {
            layers = layers.mapIndexed { idx, item ->
                if (idx == i) item.copy(opacity = v) else item
            }
            layerRevision++
        }
        // Slider release commit: single undo step + full refresh.
        // If a drag preview was active, reset to startVal first so KisNodeOpacityCommand
        // captures startVal as oldOpacity instead of the preview opacity.
        runLayerCore(after = { notifyLayerChanged(forceThumbs = false) }) {
            if (startVal != null) {
                ReverieCoreBridge.setLayerOpacityDirect(i, startVal)
            }
            ReverieCoreBridge.setLayerOpacity(i, v)
        }
    }
}

/**
 * 不透明度拖动 (行内药丸 / 详情页滑杆) 的提交: 先把引擎退回**起手值** (不产生撤销步), 再提交终值。
 *
 * `KisNodeOpacityCommand` 的撤销旧值是在 redo 时读节点当前值, 而拖动中
 * [setLayerOpacity] 的 preview 分支已经把节点改成了最后一个预览值 —— 直接提交
 * 会让"撤销一次"只回到最后一个预览值, 而不是拖动前的值。这里在同一个引擎任务里
 * 先 direct 回起手值再提交, 命令记录的旧值就是拖动前的值, 撤销一次即回到拖动前。
 * 两次调用同在 renderHandler 上执行, 中间不会出帧。
 */
internal fun PaintViewModel.commitLayerOpacityScrub(
    i: Int,
    from: Double,
    to: Double,
) {
    if (!ensureCollabLayerPropsEditable(i)) return
    layerOpacityDragStarts.remove(i)
    if (kotlin.math.abs(from - to) < 1e-4) {
        runCore(after = { scheduleRender(immediate = false) }) {
            ReverieCoreBridge.setLayerOpacityDirect(i, from)
        }
        return
    }
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(opacity = to) else item
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false) }) {
        ReverieCoreBridge.setLayerOpacityDirect(i, from)
        ReverieCoreBridge.setLayerOpacity(i, to)
    }
}

internal fun PaintViewModel.layerLocked(i: Int) = ReverieCoreBridge.layerLocked(i)

internal fun PaintViewModel.setLayerLocked(
    i: Int,
    locked: Boolean,
) {
    if (!ensureCollabLayerLockToggleAllowed(i)) return
    val cur = layers.getOrNull(i)
    if (locked && isTypographyEditing && cur != null && editingTextLayerId == cur.id) {
        if (typographyConfig.text.isNotBlank()) {
            commitTypographyToCanvas()
        } else {
            cancelTypographyEditing()
        }
    }
    val clearedPerm = if (!locked && collab.isActive && cur != null &&
        cur.collabPermission == LayerCollabPermission.LOCKED.code
    ) {
        if (cur.ownerPeerId.isNotEmpty()) LayerCollabPermission.OWNER_ONLY.code else LayerCollabPermission.SHARED.code
    } else {
        null
    }
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) {
                item.copy(locked = locked, collabPermission = clearedPerm ?: item.collabPermission)
            } else {
                item
            }
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false, immediateRender = false) }) {
        ReverieCoreBridge.setLayerLocked(i, locked)
        if (clearedPerm != null) {
            ReverieCoreBridge.setLayerCollabPermission(i, clearedPerm)
        }
    }
}

internal fun PaintViewModel.layerAlphaLocked(i: Int) = ReverieCoreBridge.layerAlphaLocked(i)

internal fun PaintViewModel.setLayerAlphaLocked(
    i: Int,
    locked: Boolean,
) {
    if (!requireRasterLayer(i)) return
    if (layers.getOrNull(i)?.let { activeTextLayers.containsKey(it.id) } == true) {
        showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
        return
    }
    if (!ensureCollabLayerPropsEditable(i)) return
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(alphaLocked = locked) else item
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false, immediateRender = false) }) {
        ReverieCoreBridge.setLayerAlphaLocked(i, locked)
    }
}

internal fun PaintViewModel.layerColorLabel(i: Int) = ReverieCoreBridge.layerColorLabel(i)

internal fun PaintViewModel.setLayerColorLabel(
    i: Int,
    label: Int,
) {
    if (!ensureCollabLayerPropsEditable(i)) return
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(colorLabel = label) else item
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false, immediateRender = false) }) {
        ReverieCoreBridge.setLayerColorLabel(i, label)
    }
}

internal fun PaintViewModel.layerIsGroup(i: Int) = ReverieCoreBridge.layerIsGroup(i)

internal fun PaintViewModel.layerDepth(i: Int) = ReverieCoreBridge.layerDepth(i)

internal fun PaintViewModel.layerBackground(i: Int) = ReverieCoreBridge.layerBackground(i)

internal fun PaintViewModel.layerClipped(i: Int) = ReverieCoreBridge.layerClipped(i)

internal fun PaintViewModel.setLayerClipped(
    i: Int,
    clipped: Boolean,
) {
    if (!ensureCollabLayerPropsEditable(i)) return
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(clipped = clipped) else item
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false) }) {
        ReverieCoreBridge.setLayerClipped(i, clipped)
    }
}

internal fun PaintViewModel.layerAlphaInherited(i: Int) = ReverieCoreBridge.layerAlphaInherited(i)

internal fun PaintViewModel.setLayerAlphaInherited(
    i: Int,
    enable: Boolean,
) {
    if (!ensureCollabLayerPropsEditable(i)) return
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(alphaInherited = enable) else item
        }
        layerRevision++
    }
    runLayerCore(after = { notifyLayerChanged(forceThumbs = false) }) {
        ReverieCoreBridge.setLayerAlphaInherited(i, enable)
    }
}

internal fun PaintViewModel.flipLayerHorizontal(i: Int) {
    if (blockLockedVectorEdit(i)) return
    if (layers.getOrNull(i)?.let { activeTextLayers.containsKey(it.id) } == true) {
        showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
        return
    }
    if (!ensureCollabLayerEditable(i)) return
    runCore(after = { notifyLayerChanged(pixelChanged = true) }) {
        ReverieCoreBridge.flipLayerHorizontal(i)
    }
}

internal fun PaintViewModel.flipLayerVertical(i: Int) {
    if (blockLockedVectorEdit(i)) return
    if (layers.getOrNull(i)?.let { activeTextLayers.containsKey(it.id) } == true) {
        showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
        return
    }
    if (!ensureCollabLayerEditable(i)) return
    runCore(after = { notifyLayerChanged(pixelChanged = true) }) {
        ReverieCoreBridge.flipLayerVertical(i)
    }
}

internal fun PaintViewModel.flipCanvasHorizontal() {
    runCore(after = { notifyLayerChanged(pixelChanged = true) }) {
        ReverieCoreBridge.flipCanvasHorizontal()
    }
}

internal fun PaintViewModel.flipCanvasVertical() {
    runCore(after = { notifyLayerChanged(pixelChanged = true) }) {
        ReverieCoreBridge.flipCanvasVertical()
    }
}

/**
 * 视图翻转 (水平): 只镜像显示, 不动像素。
 *
 * 与 [flipCanvasHorizontal] 的区别: 后者要逐层镜像 paint device, 图层多时会明显卡顿,
 * 而且进撤销栈。临时翻过来看一眼/对照着画两笔用这个 —— 坐标反算走
 * CanvasViewTransform 的 signX, 所以"看到哪就画到哪"依旧成立。
 */
internal fun PaintViewModel.toggleViewFlipHorizontal() {
    viewFlipX = !viewFlipX
    // 画布是硬件直出的, 必须让 AndroidView 重跑一次 update 才会重绘
    displayRevision++
    // 以**当前视图中心**为轴翻转 (CSP 行为): 翻转后视图中心看到的还是同一处
    // 内容, 不用手动把画布拖回去找。平移量只有 UI 侧持有, 这里发一次性命令,
    // 由 PaintingPage 用自己的 rotation/pan 做补偿 (公式见 viewFlipMirroredPan)。
    requestUiCommand(UI_CMD_VIEW_FLIP_X)
    showActionToast(
        if (viewFlipX) R.string.toast_view_flip_h_on else R.string.toast_view_flip_h_off,
        R.drawable.ic_flip_horizontal,
    )
}

/** 视图翻转 (垂直), 见 [toggleViewFlipHorizontal]。 */
internal fun PaintViewModel.toggleViewFlipVertical() {
    viewFlipY = !viewFlipY
    displayRevision++
    requestUiCommand(UI_CMD_VIEW_FLIP_Y)
    showActionToast(
        if (viewFlipY) R.string.toast_view_flip_v_on else R.string.toast_view_flip_v_off,
        R.drawable.ic_flip_vertical,
    )
}

/**
 * 完全翻转 (水平): 真的镜像每一层像素, 并把该轴的视图翻转复位。
 *
 * 复位是必须的 —— 视图翻转是"临时看", 完全翻转是"改数据"; 两者叠在一次操作上,
 * 用户预期是"翻转完就回到未翻转的基准", 否则画面会翻两次, 看起来像没生效。
 */
internal fun PaintViewModel.flipCanvasHorizontalFull() {
    viewFlipX = false
    flipCanvasHorizontal()
    showActionToast(R.string.toast_canvas_flip_h_done, R.drawable.ic_flip_horizontal)
}

/** 完全翻转 (垂直), 见 [flipCanvasHorizontalFull]。 */
internal fun PaintViewModel.flipCanvasVerticalFull() {
    viewFlipY = false
    flipCanvasVertical()
    showActionToast(R.string.toast_canvas_flip_v_done, R.drawable.ic_flip_vertical)
}

/** 用当前前景色填充整层 (区别于 floodFill 的角点连通区填充)。 */
internal fun PaintViewModel.fillLayerForeground(i: Int) {
    if (!requireRasterLayer(i)) return
    if (layers.getOrNull(i)?.let { activeTextLayers.containsKey(it.id) } == true) {
        showActionToast(R.string.toast_text_layer_unsupported_op, R.drawable.ic_text)
        return
    }
    if (!ensureCollabLayerEditable(i)) return
    runCore(after = { notifyLayerChanged(pixelChanged = true) }) {
        ReverieCoreBridge.fillLayer(i)
    }
}

/** 修改填充图层的颜色 (区别于 fillLayerForeground, 不污染画笔颜色且支持填充图层与预填色颜料层)。 */
internal fun PaintViewModel.setFillLayerColor(index: Int, colorInt: Int) {
    if (!ensureCollabLayerEditable(index)) return
    runCore(after = { notifyLayerChanged(pixelChanged = true) }) {
        ReverieCoreBridge.setFillLayerColor(index, colorInt)
    }
}

internal fun PaintViewModel.stampVisibleLayers() {
    clearLayerSelection()
    val stampName = getString(R.string.layer_default_stamp)
    runCore(after = {
        clearLayerSelection()
        notifyLayerChanged()
    }) {
        val newIdx = ReverieCoreBridge.stampVisibleLayers()
        if (newIdx >= 0 && stampName.isNotBlank()) {
            ReverieCoreBridge.setLayerName(newIdx, stampName)
        }
    }
}

internal fun PaintViewModel.setBackgroundColor(
    color: Int,
    commit: Boolean = true,
) {
    if (!ensureCollabHostForBackground(showToast = commit)) return
    if (commit) {
        runCore(after = ::notifyLayerChanged) {
            ReverieCoreBridge.setBackgroundColor(color, true)
        }
    } else {
        runCore {
            ReverieCoreBridge.setBackgroundColor(color, false)
            scheduleRender(immediate = true)
        }
    }
}

private fun PaintViewModel.applyOptimisticLayerReorder(
    placements: List<OptimisticLayerPlacement>?,
    selectedIds: Set<Long> = emptySet(),
    selectedNames: Set<String> = emptySet(),
) {
    if (placements == null || placements.size != layers.size) return
    val activeId = layers.getOrNull(currentLayerIndex)?.id
    val reordered = placements.mapIndexed { newIdx, p ->
        layers[p.originalIndex].copy(index = newIdx, depth = p.newDepth)
    }
    layers = reordered
    if (activeId != null) {
        val newActiveIdx = reordered.indexOfFirst { it.id == activeId }
        if (newActiveIdx >= 0) currentLayerIndex = newActiveIdx
    }
    if (selectedIds.isNotEmpty() || selectedNames.isNotEmpty()) {
        selectedLayerIndices = reordered
            .filter { it.id in selectedIds || it.name in selectedNames }
            .map { it.index }
            .toSet()
    }
    layerRevision++
}

private fun PaintViewModel.layerOrderNodes(): List<LayerOrderNode> =
    layers.map {
        LayerOrderNode(
            id = it.id,
            depth = it.depth,
            isGroup = it.isGroup,
            isMask = LayerNodeType.isMask(it.nodeType),
        )
    }

internal fun PaintViewModel.moveLayer(
    from: Int,
    to: Int,
) {
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.moveLayer(from, to)
    }
}

internal fun PaintViewModel.moveLayerAbove(
    from: Int,
    above: Int,
) {
    if (!ensureCollabLayerPropsEditable(from)) return
    if (above >= 0) {
        val parentGrp = collabEnclosingGroupIndex(above)
        if (parentGrp >= 0 && !ensureCollabInsertIntoGroup(parentGrp)) return
    }
    applyOptimisticLayerReorder(
        computeOptimisticMoveRelative(layerOrderNodes(), listOf(from), above, placeAbove = true),
    )
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.moveLayerAbove(from, above)
    }
}

internal fun PaintViewModel.moveLayerToGroup(
    from: Int,
    group: Int,
) {
    moveLayersToGroup(listOf(from), group)
}

internal fun PaintViewModel.moveLayersToGroup(
    fromIndices: List<Int>,
    group: Int,
) {
    if (fromIndices.isEmpty()) return
    if (!ensureCollabInsertIntoGroup(group)) return
    val allowedIndices = if (collab.isActive) {
        fromIndices.filter { canModifyLayerPropsInCollab(layers.getOrNull(it)) }
    } else {
        fromIndices
    }
    if (allowedIndices.isEmpty()) {
        showActionToast(R.string.collab_layer_props_no_permission, R.drawable.ic_lock)
        return
    }
    val effectiveIndices = mutableListOf<Int>()
    val fromSet = allowedIndices.toSet()
    for (idx in allowedIndices) {
        if (idx !in effectiveIndices) {
            effectiveIndices.add(idx)
        }
        val attachedMasks = collectAttachedMaskIndices(
            layers = layers,
            parentIndex = idx,
            depth = { it.depth },
            isMask = { LayerNodeType.isMask(it.nodeType) },
        )
        for (maskIdx in attachedMasks) {
            if (maskIdx !in fromSet && maskIdx !in effectiveIndices) {
                effectiveIndices.add(maskIdx)
            }
        }
    }
    val selectedIds = layers.filter { it.index in effectiveIndices }.map { it.id }.toSet()
    val selectedNames = layers.filter { it.index in effectiveIndices }.map { it.name }.toSet()
    applyOptimisticLayerReorder(
        computeOptimisticMoveToGroup(layerOrderNodes(), effectiveIndices, group),
        selectedIds = selectedIds,
        selectedNames = selectedNames,
    )
    runLayerCore(after = {
        notifyLayerChanged()
        selectedLayerIndices = layers.filter { it.id in selectedIds || it.name in selectedNames }.map { it.index }.toSet()
    }) {
        ReverieCoreBridge.moveLayersToGroup(effectiveIndices.toIntArray(), group)
        ensurePanelBordersOnTop(scanEnginePanels())
    }
}

internal fun PaintViewModel.moveLayersRelative(
    fromIndices: List<Int>,
    target: Int,
    placeAbove: Boolean,
) {
    if (fromIndices.isEmpty()) return
    val allowedIndices = if (collab.isActive) {
        fromIndices.filter { canModifyLayerPropsInCollab(layers.getOrNull(it)) }
    } else {
        fromIndices
    }
    if (allowedIndices.isEmpty()) {
        showActionToast(R.string.collab_layer_props_no_permission, R.drawable.ic_lock)
        return
    }
    // 落点是蒙版时改以宿主为锚 (下方): 引擎侧同样会这样归一, 这里保证乐观预览一致 (issue #216)
    val anchorTarget = if (placeAbove) target else com.reverie.paint.model.resolveMaskAnchorHost(
        index = target,
        layerCount = layers.size,
        isMaskAt = { com.reverie.paint.model.LayerNodeType.isMask(layers[it].nodeType) },
    )
    val dstParentGrp = collabEnclosingGroupIndex(anchorTarget)
    if (dstParentGrp >= 0 && !ensureCollabInsertIntoGroup(dstParentGrp)) return
    // 强制绑定: 若移动父图层，自动附带其直接附属的透明度/滤镜等蒙版图层 (idx + 1 且 depth = parent.depth + 1) 一同移动
    val effectiveIndices = mutableListOf<Int>()
    val fromSet = allowedIndices.toSet()
    for (idx in allowedIndices) {
        if (idx !in effectiveIndices) {
            effectiveIndices.add(idx)
        }
        val attachedMasks = collectAttachedMaskIndices(
            layers = layers,
            parentIndex = idx,
            depth = { it.depth },
            isMask = { LayerNodeType.isMask(it.nodeType) },
        )
        for (maskIdx in attachedMasks) {
            if (maskIdx !in fromSet && maskIdx !in effectiveIndices) {
                effectiveIndices.add(maskIdx)
            }
        }
    }
    val selectedIds = layers.filter { it.index in effectiveIndices }.map { it.id }.toSet()
    val selectedNames = layers.filter { it.index in effectiveIndices }.map { it.name }.toSet()
    applyOptimisticLayerReorder(
        computeOptimisticMoveRelative(layerOrderNodes(), effectiveIndices, anchorTarget, placeAbove),
        selectedIds = selectedIds,
        selectedNames = selectedNames,
    )
    runLayerCore(after = {
        notifyLayerChanged()
        selectedLayerIndices = layers.filter { it.id in selectedIds || it.name in selectedNames }.map { it.index }.toSet()
    }) {
        ReverieCoreBridge.moveLayersRelative(effectiveIndices.toIntArray(), anchorTarget, placeAbove)
    }
}

internal fun PaintViewModel.moveLayerRelative(
    from: Int,
    target: Int,
    placeAbove: Boolean,
) {
    moveLayersRelative(listOf(from), target, placeAbove)
}

internal fun PaintViewModel.moveLayerUp(i: Int) {
    if (!ensureCollabLayerPropsEditable(i)) return
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.moveLayerUp(i)
    }
}

internal fun PaintViewModel.moveLayerDown(i: Int) {
    if (!ensureCollabLayerPropsEditable(i)) return
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.moveLayerDown(i)
    }
}

internal fun PaintViewModel.moveLayerOut(i: Int) {
    if (!ensureCollabLayerPropsEditable(i)) return
    val enclosing = collabEnclosingGroupIndex(i)
    if (enclosing >= 0 && !ensureCollabInsertIntoGroup(enclosing)) return
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.moveLayerOut(i)
    }
}

internal fun PaintViewModel.addMaskToLayer(
    layerIndex: Int,
    maskType: Int = 4,
) {
    if (collab.isActive && maskType != LayerMaskType.TRANSPARENCY) {
        showActionToast(R.string.collab_layer_type_unsupported, R.drawable.ic_lock)
        return
    }
    if (!ensureCollabLayerPropsEditable(layerIndex)) return
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.addMaskToLayer(layerIndex, maskType)
    }
}

internal fun PaintViewModel.removeMask(layerIndex: Int) {
    if (isLayerBackendBusy()) return
    if (!ensureCollabLayerPropsEditable(layerIndex)) return
    val next = layers.getOrNull(layerIndex + 1)
    if (next != null && next.nodeType == LayerNodeType.TRANSPARENCY_MASK &&
        !ensureCollabLayerPropsEditable(layerIndex + 1)
    ) {
        return
    }
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.removeMask(layerIndex)
    }
}

internal fun PaintViewModel.invertMask(layerIndex: Int) {
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.invertMask(layerIndex)
    }
}

internal fun PaintViewModel.applyMask(layerIndex: Int) {
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.applyMask(layerIndex)
    }
}

internal fun PaintViewModel.rasterizeLayer(i: Int) {
    val layer = layers.getOrNull(i)
    if (layer?.nodeType == LayerNodeType.ADJUSTMENT && !requireRasterLayers()) return
    if (blockLockedVectorEdit(i)) return
    if (layer?.isGroup == true) {
        flattenGroup(i)
        return
    }
    if (layer != null && active3DLayers.containsKey(layer.id)) {
        rasterize3DLayer(layer.id)
        return
    }
    if (layer != null && activeTextLayers.containsKey(layer.id)) {
        rasterizeTextLayer(layer.id)
        return
    }
    if (!ensureCollabLayerDeletable(i) || !ensureCollabLayerTypeSupported(i)) return
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.rasterizeLayer(i)
    }
}

private fun PaintViewModel.canMergeLayers(): Boolean {
    if (transformSession.blocksLayerMerge) {
        showActionToast(R.string.toast_transform_blocks_undo, R.drawable.ic_tf_standard)
        return false
    }
    return !isLayerBackendBusy()
}

internal fun PaintViewModel.flattenGroup(i: Int, onResult: ((Boolean) -> Unit)? = null) {
    if (!canMergeLayers() || !ensureCollabLayerDeletable(i) || !ensureCollabLayerTypeSupported(i)) {
        onResult?.invoke(false)
        return
    }
    val parentGrp = collabEnclosingGroupIndex(i)
    if (parentGrp >= 0 && !ensureCollabInsertIntoGroup(parentGrp)) {
        onResult?.invoke(false)
        return
    }
    val groupLayer = layers.getOrNull(i)
    if (groupLayer?.isGroup != true) {
        onResult?.invoke(false)
        return
    }
    discardTransientTransformSelection()
    var ok = false
    runLayerCore(after = {
        if (ok) {
            setGroupCollapsed(groupLayer.id, collapsed = false)
            notifyLayerChanged()
        }
        onResult?.invoke(ok)
    }) {
        ok = ReverieCoreBridge.flattenGroup(i)
    }
}

internal fun PaintViewModel.setGroupPassThrough(
    i: Int,
    passThrough: Boolean,
) {
    if (!ensureCollabLayerPropsEditable(i)) return
    if (i in layers.indices) {
        layers = layers.mapIndexed { idx, item ->
            if (idx == i) item.copy(passThrough = passThrough) else item
        }
        layerRevision++
    }
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.setGroupPassThrough(i, passThrough)
    }
}

internal fun PaintViewModel.mergeDown(i: Int, onResult: ((Boolean) -> Unit)? = null) {
    val upper = layers.getOrNull(i)
    if (upper == null || upper.isBackground || upper.locked || upper.nodeType == LayerNodeType.ADJUSTMENT) {
        if (upper?.locked == true) {
            showActionToast(R.string.canvas_toast_layer_locked, R.drawable.ic_lock)
        }
        onResult?.invoke(false)
        return
    }
    if (upper.isGroup) {
        flattenGroup(i, onResult)
        return
    }
    if (!canMergeLayers() || !ensureCollabLayerDeletable(i)) {
        onResult?.invoke(false)
        return
    }
    var ti = i - 1
    while (ti > 0 && layers.getOrNull(ti)?.isGroup == true) {
        ti--
    }
    if (!requireRasterLayer(ti) || (collab.isActive && !ensureCollabLayerEditable(ti))) {
        onResult?.invoke(false)
        return
    }
    discardTransientTransformSelection()
    var ok = false
    runLayerCore(after = {
        if (ok) {
            notifyLayerChanged(pixelChanged = true)
        }
        onResult?.invoke(ok)
    }) {
        ok = ReverieCoreBridge.mergeDown(i)
    }
}

internal fun PaintViewModel.soloLayer(i: Int) {
    runLayerCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.soloLayer(i)
    }
}

internal fun PaintViewModel.layerSoloed(i: Int) = ReverieCoreBridge.layerSoloed(i)

/** 是否处于独显模式（任意层被独显） */
val PaintViewModel.soloActive: Boolean
    get() = layers.any { layerSoloed(it.index) }

/** 独显浮窗：常规 ↔ 取消所有效果 切换 */
internal fun PaintViewModel.toggleSoloRawMode() {
    runCore(after = ::notifyLayerChanged) {
        ReverieCoreBridge.toggleLayerSoloRawMode()
    }
}

// ---- Multi-select (right-swipe in the layer panel) ----
// State lives in PaintViewModel (selectedLayerIndices); these are helpers.

internal fun PaintViewModel.toggleLayerSelection(index: Int) {
    val current = currentLayerIndex
    val curLayer = layers.getOrNull(current)
    val canIncludeCurrent = curLayer != null && !curLayer.isBackground && current > 0

    val base = if (selectedLayerIndices.isEmpty() && canIncludeCurrent && index != current) {
        setOf(current)
    } else {
        selectedLayerIndices
    }

    val newSet = if (index in base) {
        base - index
    } else {
        base + index
    }
    selectedLayerIndices = if (newSet.size == 1 && current in newSet) {
        emptySet()
    } else {
        newSet
    }
    android.util.Log.d("ReverieLq", "toggle($index) -> $selectedLayerIndices")
}

internal fun PaintViewModel.clearLayerSelection() {
    selectedLayerIndices = emptySet()
}

/** 独显模式下选中其他图层时自动取消独显 (FolioLayers 行为) */
internal fun PaintViewModel.cancelSoloIfSwitchingLayer() {
    val soloed = layers.firstOrNull { layerSoloed(it.index) } ?: return
    soloLayer(soloed.index)
}


internal fun PaintViewModel.selectionFromLayer(i: Int, mode: Int = 0) {
    var ov: SelectionOverlay? = null
    runCore(render = false, after = {
        selectionSession.overlay = ov
        com.reverie.paint.core.plugin.PluginEvents.post("selection.changed")
        notifyLayerChanged()
        if (hasSelection) {
            val msgRes = when (mode) {
                1 -> R.string.selection_toast_added
                2 -> R.string.selection_toast_subtracted
                3 -> R.string.selection_toast_intersected
                else -> R.string.toast_selection_from_layer_success
            }
            showActionToast(msgRes, R.drawable.ic_select)
        } else {
            showActionToast(R.string.toast_selection_layer_empty, R.drawable.ic_select)
        }
    }) {
        val ok = ReverieCoreBridge.selectionFromLayer(i, mode)
        if (ok && ReverieCoreBridge.hasSelection()) {
            ov = buildSelectionOverlayLocked()
        }
    }
}

internal fun PaintViewModel.clearSelection() {
    selectionSession.overlay = null
    runCore(render = false, after = {
        com.reverie.paint.core.plugin.PluginEvents.post("selection.changed")
        notifyLayerChanged()
    }) {
        ReverieCoreBridge.clearSelection()
    }
}

internal fun PaintViewModel.addLayerWithType(
    name: String = "",
    type: Int = LayerNodeType.PAINT,
    fillColor: Int = 0xFFFFFFFF.toInt(),
) {
    clearLayerSelection()
    val insertion = newLayerInsertion()
    val pids = currentPaintingPanelIds()
    val wasInside = pids.isNotEmpty()
    if (wasInside) {
        collapsedPanelIds = collapsedPanelIds - pids
    }
    var added = false
    runCore(after = {
        clearLayerSelection()
        notifyLayerChanged(contentChanged = added)
    }) {
        executeAddLayerSafely(wasInside) {
            added = insertion.addLayer(name, type, fillColor)
            if (!added) return@runCore
            if (type == LayerNodeType.PAINT) initializeNewAnimationCel()
        }
    }
}

internal fun PaintViewModel.addFillLayer(colorHex: String = brushColor) {
    val colorInt = try {
        android.graphics.Color.parseColor(colorHex)
    } catch (_: Exception) {
        0xFFFFFFFF.toInt()
    }
    addLayerWithType(generateDefaultFillLayerName(), LayerNodeType.FILL, colorInt)
}

internal fun PaintViewModel.addFilterLayer(onOpenFilters: (Int) -> Unit) {
    clearLayerSelection()
    val filterLayerName = generateDefaultFilterLayerName()
    val pids = currentPaintingPanelIds()
    val wasInside = pids.isNotEmpty()
    if (wasInside) {
        collapsedPanelIds = collapsedPanelIds - pids
    }
    runCore(after = {
        clearLayerSelection()
        notifyLayerChanged()
        val cur = currentLayerIndex
        if (cur >= 0) {
            renameLayer(cur, filterLayerName)
            onOpenFilters(cur)
        }
    }) {
        executeAddLayerSafely(wasInside) {
            ReverieCoreBridge.stampVisibleLayers()
        }
    }
}

internal fun PaintViewModel.addStrokeLayer() {
    if (collab.isActive) {
        showActionToast(R.string.collab_layer_type_unsupported, R.drawable.ic_lock)
        return
    }
    addLayerWithType(generateDefaultStrokeLayerName(), LayerNodeType.STROKE, 0)
}

internal fun PaintViewModel.updateLayerStrokeParams(
    layerIndex: Int,
    size: Int,
    color: Int,
    position: Int,
    opacity: Int,
    preview: Boolean = false,
) {
    if (preview) {
        // Fast drag preview: no undo command, no thumbnail invalidation, just immediate render
        runCore(render = true) {
            ReverieCoreBridge.setLayerStrokeParamsDirect(layerIndex, size, color, position, opacity)
        }
    } else {
        runCore(after = {
            notifyLayerChanged()
        }) {
            ReverieCoreBridge.setLayerStrokeParams(layerIndex, size, color, position, opacity)
        }
    }
}

internal fun PaintViewModel.rasterizeCurrentLayerStroke(layerIndex: Int) {
    runCore(after = {
        notifyLayerChanged()
    }) {
        ReverieCoreBridge.rasterizeLayerStroke(layerIndex)
    }
}
