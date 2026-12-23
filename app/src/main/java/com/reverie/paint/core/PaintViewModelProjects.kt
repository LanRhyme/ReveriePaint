/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.model.AutoSaveSnapshot
import com.reverie.paint.model.FrontBufferQuiet
import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.ProjectRenameError
import com.reverie.paint.model.ProjectRenameResult
import com.reverie.paint.model.checkProjectRenameError
import com.reverie.paint.model.hasArtworkNameConflictInDir
import com.reverie.paint.model.renameProjectFileSafely
import com.reverie.paint.model.resolveUniqueMoveDestination
import com.reverie.paint.model.validateProjectName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile

/** 自动保存连续失败达到该次数时提醒一次；成功一次即复位（按失败次数计数，成功/跳过不计） */
private const val AUTOSAVE_FAILURE_WARN_THRESHOLD = 3

private const val DISK_PRECHECK_RECORD_INTERVAL_MS = 5 * 60_000L

/** 即使已经标记为脏，再次修改也必须使旧快照失效。 */
internal class SaveDirtyFlag {
    private val revision = AtomicLong()
    val version: Long get() = revision.get()
    var dirty: Boolean
        get() = version != 0L
        set(value) {
            if (value) revision.incrementAndGet() else revision.set(0L)
        }

    fun acknowledge(submitted: Long) {
        revision.compareAndSet(submitted, 0L)
    }
}

internal class AutoSaveSession {
    val majorOperation = SaveDirtyFlag()
    val selection = SaveDirtyFlag()
    private val failures = AtomicInteger()
    private val lastDiskRecord = AtomicLong(0L)

    fun noteFailure(): Boolean = failures.incrementAndGet() == AUTOSAVE_FAILURE_WARN_THRESHOLD

    fun resetFailures() = failures.set(0)

    fun shouldRecordDiskFailure(now: Long): Boolean {
        val last = lastDiskRecord.get()
        return (last == 0L || now - last >= DISK_PRECHECK_RECORD_INTERVAL_MS) &&
            lastDiskRecord.compareAndSet(last, now)
    }
}

/** 自动保存本次尝试的结果；SKIPPED 表示因手势/变换中提前退出，既不算成功也不算失败 */
internal enum class AutoSaveOutcome {
    SKIPPED, ACCEPTED, REJECTED;

    fun remainingStrokes(current: Int, submitted: Int): Int =
        if (this == ACCEPTED) (current - submitted).coerceAtLeast(0) else current
}

internal fun PaintViewModel.projectDir(): java.io.File {
    val intDir = java.io.File(appContext.filesDir, "projects")
    if (!intDir.exists()) intDir.mkdirs()
    return intDir
}

internal fun PaintViewModel.autoSaveDir(): File {
    val dir = File(appContext.filesDir, "autosave")
    if (!dir.exists()) dir.mkdirs()
    return dir
}

internal fun estimateProjectSaveBytes(w: Int, h: Int, layerCount: Int, currentFileSize: Long): Long {
    val minBuffer = 50L * 1024 * 1024 // 50MB 安全保留余量
    return if (currentFileSize > 0L) {
        currentFileSize * 2 + minBuffer
    } else {
        val rawBytes = w.toLong() * h * 4 * layerCount.coerceAtLeast(1)
        (rawBytes * 35 / 100) + minBuffer
    }
}

internal fun checkProjectDiskSpace(targetFile: File, requiredBytes: Long): Boolean {
    val dir = targetFile.parentFile?.takeIf { it.exists() } ?: targetFile
    return try {
        val stat = android.os.StatFs(dir.absolutePath)
        stat.availableBytes >= requiredBytes
    } catch (_: Throwable) {
        true
    }
}

private fun PaintViewModel.layersTextJson(): String {
    val snapshot = if (isTypographyEditing && editingTextLayerId != null && typographyConfig.text.isNotBlank()) {
        val lid = editingTextLayerId!!
        val existing = activeTextLayers[lid] ?: emptyList()
        val idx = existing.indexOfFirst { it.id == typographyConfig.id }
        val merged = if (idx >= 0) {
            existing.toMutableList().apply { set(idx, typographyConfig) }
        } else {
            existing + typographyConfig
        }
        activeTextLayers + (lid to merged)
    } else {
        activeTextLayers
    }
    if (snapshot.isEmpty()) return ""
    return snapshot.entries.joinToString(",") { (layerId, items) ->
        val idx = layers.indexOfFirst { it.id == layerId }
        val name = if (idx in 0 until layers.size) layers[idx].name else ""
        val itemsArr = items.joinToString(",") { it.toJsonObject().toString() }
        """{"layerId":$layerId,"layerIndex":$idx,"layerName":${org.json.JSONObject.quote(name)},"items":[$itemsArr]}"""
    }
}

// Blocking loading overlay state (used during canvas loading, saving, creating)

/** Calls [onComplete] only after a successful save; failures keep the current document open and dirty state intact. */
internal fun PaintViewModel.saveProject(
    name: String,
    onComplete: (() -> Unit)? = null,
) {
    if (isHistoryBlockedByTransform) {
        showActionToast(R.string.toast_transform_blocks_undo, R.drawable.ic_tf_standard)
        return
    }
    if (isCollabFullSaveRestricted()) {
        showActionToast(R.string.collab_own_only_in_room_blocked, R.drawable.ic_lock)
        return
    }
    val fileToSave =
        currentProjectFile?.let { File(it) }?.takeIf { it.parentFile?.exists() == true && !it.name.contains(".autosave") }
            ?: run {
                val targetDir = currentFolder?.let { File(it.filePath) }?.takeIf { it.exists() && it.isDirectory }
                    ?: projectDir()
                File(targetDir, "$name.revp")
            }
    val finalFile =
        if (fileToSave.nameWithoutExtension != name || !fileToSave.extension.equals("revp", ignoreCase = true)) {
            File(fileToSave.parentFile, "$name.revp")
        } else {
            fileToSave
        }

    val requiredSpace = estimateProjectSaveBytes(
        docWidth,
        docHeight,
        layers.size,
        if (finalFile.exists()) finalFile.length() else 0L,
    )
    if (!checkProjectDiskSpace(finalFile, requiredSpace)) {
        lowStorageMessage = getString(R.string.dialog_storage_insufficient_desc)
        showLowStorageDialog = true
        showActionToast(R.string.toast_project_save_low_storage, R.drawable.ic_alert_triangle)
        return
    }

    val referenceProfile = referenceProfileId
    val doc = documentTasks
    val session = doc.autoSave
    val previousReferencePath = currentProjectFile
    if (isMemoryTight()) {
        releaseReclaimableCaches(aggressive = true)
        realInkSink?.trimMemory()
        Breadcrumbs.record("Memory", "Released reclaimable caches before saveProject")
    }
    tickPaintingTimer()
    flushPendingTimelapseCapture()
    isBlockingLoading = true
    blockingLoadingMessage = getString(R.string.project_saving_progress)
    var savedFile: File? = null
    // 失败信息由 engine 线程在本文件内产出，after 回调（主线程）直接消费，
    // 不再到磁盘读 SaveFailureRecorder 最近一条记录（那条可能是上一次失败，且是 UI 线程 IO）。
    var saveError: SaveErrorInfo? = null
    // 退出/手动保存前在 UI 线程先取方向：进引擎线程后读触摸视图不可靠，保存失败不执行退出回调（原有路径）。
    val orientationJson = canvasOrientationJsonFragment()
    runCore(
        after = {
            if (documentTasks.autoSave !== session) return@runCore
            isBlockingLoading = false
            val targetFile = savedFile
            if (targetFile == null) {
                val failure = saveError
                val stage = failure?.stage ?: SaveErrorInfo.STAGE_OP_FAILED
                val errno = failure?.errno ?: 0
                Breadcrumbs.record("Save", "saveProject FAILED for: $name (stage=$stage, errno=$errno)")
                if (failure == null) {
                    // op 在产出结构化错误前就被异常打断（或引擎未就绪）：补一条记录，避免诊断报告缺现场
                    val synthetic = SaveErrorInfo(
                        ok = false,
                        stage = SaveErrorInfo.STAGE_OP_FAILED,
                        detail = "saveProject aborted before structured error was produced",
                        targetPath = finalFile.absolutePath,
                        isAutoSave = false,
                        docWidth = docWidth,
                        docHeight = docHeight,
                        layerCount = layers.size,
                    )
                    viewModelScope.launch(Dispatchers.IO) {
                        SaveFailureRecorder.recordFailure(appContext, synthetic)
                    }
                }
                when {
                    stage == SaveErrorInfo.STAGE_NO_DOCUMENT ->
                        showActionToast(R.string.toast_save_failed_no_document, R.drawable.ic_alert_triangle)
                    failure?.failureKind() == SaveFailureKind.DISK_FULL -> {
                        lowStorageMessage = getString(R.string.toast_save_failed_disk_full)
                        showLowStorageDialog = true
                        showActionToast(R.string.toast_save_failed_disk_full, R.drawable.ic_alert_triangle)
                    }
                    failure?.failureKind() == SaveFailureKind.OUT_OF_MEMORY -> {
                        lowMemoryMessage = getString(R.string.toast_save_failed_memory)
                        showLowMemoryDialog = true
                        showActionToast(R.string.toast_save_failed_memory, R.drawable.ic_alert_triangle)
                    }
                    failure?.failureKind() == SaveFailureKind.IO ->
                        showActionToast(R.string.toast_save_failed_io, R.drawable.ic_alert_triangle)
                    else ->
                        showActionToast(R.string.toast_project_save_failed, R.drawable.ic_save)
                }
                return@runCore
            }
            Breadcrumbs.record("Save", "saveProject SUCCESS: $name ($totalStrokes strokes)")
            // 手动保存成功说明存储链路可用，连续自动保存失败计数没有继续累计的意义
            session.resetFailures()
            // 只上报"自上次上报以来"的增量 (工程累计值在 recordCreationSession 内部求差)
            recordCreationSession()
            currentProjectFile = targetFile.absolutePath
            // Renaming from the save dialog moves this working association; do not let the
            // previous file and the renamed artwork share a mutable reference selection.
            previousReferencePath?.takeIf { it != targetFile.absolutePath }?.let { oldPath ->
                referenceStore.forgetPath(oldPath)
                val oldFile = File(oldPath)
                renameTimelapseData(oldFile, targetFile)
                if (oldFile.exists() && oldFile.extension.equals("psd", ignoreCase = true)) {
                    try { oldFile.delete() } catch (_: Throwable) {}
                }
            }
            referenceStore.bind(targetFile.absolutePath, referenceProfile)
            initialStrokeCount = totalStrokes
            isModified = false
            selectionDirty = false
            docName = name

            // 显式保存成功后，才清理对应的自动保存草稿
            val autoSaveFile = File(autoSaveDir(), "$name.autosave.revp")
            if (autoSaveFile.exists()) {
                autoSaveFile.delete()
            }
            referenceStore.forgetPath(autoSaveFile.absolutePath)
            val autoSaveTmp = File(autoSaveDir(), "$name.autosave.revp.tmp")
            if (autoSaveTmp.exists()) {
                autoSaveTmp.delete()
            }
            for (layerId in active3DLayers.keys) {
                ensure3DLayerClearedInCore(layerId)
            }
            refreshProjects()
            maybeAutoBackup()
            com.reverie.paint.core.plugin.PluginEvents.post("document.saved", name)
            onComplete?.invoke()
        },
    ) {
        if (active3DLayers.isNotEmpty()) {
            commitAllActive3DLayersSync()
        }
        if (isTypographyEditing) {
            commitTypographyToCanvas()
        }

        val layers3DJson = active3DLayers.values.joinToString(",") { st ->
            val idx = layers.indexOfFirst { it.id == st.layerId }
            val name = if (idx in 0 until layers.size) layers[idx].name else ""
            st.copy(layerIndex = idx, layerName = name).toJsonString()
        }
        val layersTextJson = layersTextJson()
        val extraJson =
            """
            {
                $orientationJson
                "strokeCount": $totalStrokes,
                "elapsedSeconds": $elapsedSeconds,
                "createdTime": $canvasCreatedTime,
                "colorMode": "$colorMode",
                "layerCount": ${layers.size},
                "dpi": $docDpi,
                "layer_comps": ${doc.layerComps.value.toJson()},
                "panelDefaults": ${panelDefaultsJson()},
                "selectedLayerIndex": $currentLayerIndex,
                "activeLayerIndex": $currentLayerIndex,
                "collapsedGroups": [${collapsedGroupsForSave().joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }}],
                "collapsedPanels": [${collapsedPanelIds.joinToString(",")}],
                "active3DLayers": [$layers3DJson],
                "activeTextLayers": [$layersTextJson]
            }
            """.trimIndent()
        val saveT0 = android.os.SystemClock.elapsedRealtime()
        val detailedJson = ReverieCoreBridge.saveRevpDetailed(finalFile.absolutePath, extraJson, null)
        val errorInfo = SaveErrorInfo.parseNativeJson(
            nativeJson = detailedJson,
            targetPath = finalFile.absolutePath,
            isAutoSave = false,
            docWidth = docWidth,
            docHeight = docHeight,
            layerCount = layers.size,
            context = appContext,
            undoCount = ReverieCoreBridge.undoCount(),
        )
        val saved = errorInfo.ok
        PerfTrace.event(
            "saveProject",
            "ms" to (android.os.SystemClock.elapsedRealtime() - saveT0),
            "layers" to layers.size.toLong(),
            "mb" to (finalFile.length() / (1024L * 1024L)),
        )
        android.util.Log.d("RP_IO", "saveRevp result=$saved, stage=${errorInfo.stage}, errno=${errorInfo.errno}, file exists=${finalFile.exists()}, length=${finalFile.length()}")
        // An old non-empty file is not evidence that this save succeeded.
        // Leave the result unset on false or exception so runCore's after callback cannot report success.
        if (saved && finalFile.isFile && finalFile.length() > 0) {
            savedFile = finalFile
        } else {
            // saveRevp 自报成功但产物缺失/为空：按校验失败记录，避免 diagnostics 里"成功"无迹可查
            val failure = if (errorInfo.ok) {
                errorInfo.copy(
                    ok = false,
                    stage = SaveErrorInfo.STAGE_VERIFY_FAILED,
                    detail = "saveRevp reported success but output is missing or empty: ${finalFile.absolutePath}",
                )
            } else {
                errorInfo
            }
            saveError = failure
            SaveFailureRecorder.recordFailure(appContext, failure)
            android.util.Log.w("RP_IO", "saveRevp failed: stage=${failure.stage}, errno=${failure.errno}, detail=${failure.detail}")
        }
    }
}

internal fun PaintViewModel.autoSaveProject(isPeriodic: Boolean = true) {
    if (isCollabFullSaveRestricted() || isHistoryBlockedByTransform) return
    if (isAutoSaving || isBlockingLoading || isFilterAdjustActive || pluginFilterSession != null) return
    val doc = documentTasks
    val session = doc.autoSave
    val touchView = canvasHost
    if (touchView?.isInteracting == true || touchView?.isTransformActive == true) return

    val name = docName.ifBlank { getString(R.string.project_default_name).ifBlank { "Untitled Artwork" } }
    val autoSaveFile = File(autoSaveDir(), "$name.autosave.revp")
    val requiredSpace = estimateProjectSaveBytes(
        docWidth,
        docHeight,
        layers.size,
        if (autoSaveFile.exists()) autoSaveFile.length() else 0L,
    )
    if (!checkProjectDiskSpace(autoSaveFile, requiredSpace)) {
        android.util.Log.w("RP_IO", "autoSaveProject: insufficient disk space ($requiredSpace bytes required), suspending autosave")
        val freeBytes = runCatching {
            android.os.StatFs((autoSaveFile.parentFile ?: autoSaveFile).absolutePath).availableBytes
        }.getOrDefault(0L)
        val failure = SaveErrorInfo(
            ok = false,
            stage = SaveErrorInfo.STAGE_DISK_PRECHECK,
            detail = "auto-save precheck: $requiredSpace bytes required, $freeBytes available",
            targetPath = autoSaveFile.absolutePath,
            isAutoSave = true,
            docWidth = docWidth,
            docHeight = docHeight,
            layerCount = layers.size,
            availableDiskBytes = freeBytes,
        )
        val now = android.os.SystemClock.elapsedRealtime()
        if (session.shouldRecordDiskFailure(now)) {
            viewModelScope.launch(Dispatchers.IO) { SaveFailureRecorder.recordFailure(appContext, failure) }
        }
        if (session.noteFailure()) {
            showActionToast(R.string.toast_autosave_consecutive_failed, R.drawable.ic_alert_triangle)
        }
        return
    }

    val submittedStrokes = strokesSinceLastAutoSave
    val submittedSelection = session.selection.version
    val submittedOperation = session.majorOperation.version
    val savedWidth = docWidth
    val savedHeight = docHeight
    isAutoSaving = true
    tickPaintingTimer()
    val strokeCount = totalStrokes
    val layerCount = layers.size
    val currentMasterPath = currentProjectFile?.takeIf { !it.contains(".autosave") && !it.contains(".emergency") } ?: ""
    val referenceProfile = referenceProfileId
    // 自动保存同步写方向，未手动保存就切换/崩溃时也能按最后快照恢复。
    val orientationJson = canvasOrientationJsonFragment()
    // engine 线程产出，after（主线程）消费：避免在主线程读 native 结果/磁盘记录
    var autoSaveOutcome = AutoSaveOutcome.SKIPPED
    var rejectedError: SaveErrorInfo? = null

    runCore(
        render = false,
        after = {
            if (documentTasks.autoSave !== session) return@runCore
            if (autoSaveOutcome != AutoSaveOutcome.SKIPPED) {
                lastAutoSaveTimeMs = android.os.SystemClock.elapsedRealtime()
            }
            strokesSinceLastAutoSave = autoSaveOutcome.remainingStrokes(strokesSinceLastAutoSave, submittedStrokes)
            if (autoSaveOutcome == AutoSaveOutcome.ACCEPTED) {
                session.majorOperation.acknowledge(submittedOperation)
                session.selection.acknowledge(submittedSelection)
            }
            isAutoSaving = false
            // 自动保存同样是"把这段作画落定"的时刻: 顺手把增量记进每日统计, 否则
            // 进程被系统杀掉时这一段时长会永远丢掉 (只记增量, 不会重复计数)
            recordCreationSession()
            when (autoSaveOutcome) {
                AutoSaveOutcome.ACCEPTED -> if (isPeriodic && autoSaveToastEnabled) {
                    showActionToast(R.string.toast_project_autosaved, R.drawable.ic_save)
                }
                AutoSaveOutcome.REJECTED -> {
                    val failure = rejectedError ?: SaveErrorInfo(
                        ok = false,
                        stage = SaveErrorInfo.STAGE_ASYNC_REJECTED,
                        detail = "saveRevpAsync rejected the request",
                        targetPath = autoSaveFile.absolutePath,
                        isAutoSave = true,
                        docWidth = savedWidth,
                        docHeight = savedHeight,
                        layerCount = layerCount,
                    )
                    viewModelScope.launch(Dispatchers.IO) {
                        SaveFailureRecorder.recordFailure(appContext, failure)
                    }
                    if (session.noteFailure()) {
                        showActionToast(R.string.toast_autosave_consecutive_failed, R.drawable.ic_alert_triangle)
                    }
                }
                // 手势/变换中提前退出：既没保存也没失败，不计入连续失败，也不弹"已自动保存"
                AutoSaveOutcome.SKIPPED -> Unit
            }
        },
    ) {
        val tv = canvasHost
        val isTransformToolActive = currentToolId == com.reverie.paint.model.Tool.TRANSFORM.id ||
            transformSession.blocksHistory
        if (tv?.isInteracting == true || tv?.isTransformActive == true || isTransformToolActive) {
            return@runCore
        }

        val layers3DJson = active3DLayers.values.joinToString(",") { st ->
            val idx = layers.indexOfFirst { it.id == st.layerId }
            val name = if (idx in 0 until layers.size) layers[idx].name else ""
            st.copy(layerIndex = idx, layerName = name).toJsonString()
        }
        val layersTextJson = layersTextJson()
        val extraJson =
            """
            {
                $orientationJson
                "strokeCount": $totalStrokes,
                "elapsedSeconds": $elapsedSeconds,
                "createdTime": $canvasCreatedTime,
                "colorMode": "$colorMode",
                "layerCount": ${layers.size},
                "isAutoSave": true,
                "masterFilePath": "$currentMasterPath",
                "docName": "$name",
                "dpi": $docDpi,
                "layer_comps": ${doc.layerComps.value.toJson()},
                "panelDefaults": ${panelDefaultsJson()},
                "selectedLayerIndex": $currentLayerIndex,
                "activeLayerIndex": $currentLayerIndex,
                "collapsedGroups": [${collapsedGroupsForSave().joinToString(",") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" }}],
                "collapsedPanels": [${collapsedPanelIds.joinToString(",")}],
                "active3DLayers": [$layers3DJson],
                "activeTextLayers": [$layersTextJson]
            }
            """.trimIndent()
        val backupFile = File(autoSaveFile.parentFile, "${autoSaveFile.name}.bak")
        val oldFileSize = if (autoSaveFile.exists()) autoSaveFile.length() else 0L
        if (oldFileSize > 50_000L) {
            try {
                autoSaveFile.copyTo(backupFile, overwrite = true)
            } catch (_: Throwable) {}
        }
        val saveStartTime = System.currentTimeMillis()
        val saved = ReverieCoreBridge.saveRevpAsync(autoSaveFile.absolutePath, extraJson, null)
        android.util.Log.d("RP_IO", "autoSaveRevpAsync triggered=$saved")
        if (!saved) {
            // 拒绝（上一次异步保存仍在跑 / 无文档）时先把结构化错误取出来；
            // 提示与落盘统一交给 after 回调，避免在 engine 线程写 Compose 状态或磁盘
            rejectedError = SaveErrorInfo.parseNativeJson(
                nativeJson = ReverieCoreBridge.getLastSaveError(),
                targetPath = autoSaveFile.absolutePath,
                isAutoSave = true,
                docWidth = savedWidth,
                docHeight = savedHeight,
                layerCount = layerCount,
                context = appContext,
            )
            // busy = 上一次异步保存还在写，本次快照只是让位，不是失败：不计数也不落盘
            autoSaveOutcome = if (rejectedError?.stage == "busy") {
                AutoSaveOutcome.SKIPPED
            } else {
                AutoSaveOutcome.REJECTED
            }
            return@runCore
        }
        autoSaveOutcome = AutoSaveOutcome.ACCEPTED

        viewModelScope.launch(Dispatchers.IO) {
            var waitMs = 0
            var success = false
            while (waitMs < 60_000) {
                delay(300)
                waitMs += 300
                if (autoSaveFile.exists() && autoSaveFile.lastModified() >= saveStartTime) {
                    val isValid = try {
                        ZipFile(autoSaveFile).use { it.getEntry("meta.json") != null }
                    } catch (_: Throwable) {
                        false
                    }
                    if (isValid) {
                        success = true
                        session.resetFailures()
                        if (backupFile.exists() && oldFileSize > 100_000L && autoSaveFile.length() < oldFileSize * 0.3) {
                            android.util.Log.w("RP_IO", "autoSaveRevpAsync: size dropped drastically (${oldFileSize} -> ${autoSaveFile.length()}), backup preserved at ${backupFile.name}")
                        } else if (backupFile.exists()) {
                            backupFile.delete()
                        }
                        referenceStore.bind(autoSaveFile.absolutePath, referenceProfile)
                        AutoSaveHistoryManager.recordSnapshot(
                            context = appContext,
                            sourceRevpFile = autoSaveFile,
                            displayName = name,
                            masterPath = currentMasterPath,
                            strokeCount = strokeCount,
                            layerCount = layerCount,
                        )
                        break
                    }
                }
            }
            if (!success) {
                val native = SaveErrorInfo.parseNativeJson(
                    nativeJson = ReverieCoreBridge.getLastSaveError(),
                    targetPath = autoSaveFile.absolutePath,
                    isAutoSave = true,
                    docWidth = savedWidth,
                    docHeight = savedHeight,
                    layerCount = layerCount,
                    context = appContext,
                )
                // 超时/产物校验失败时 getLastSaveError 可能还停在上一次成功（ok=true），
                // 这时必须落一条超时记录，否则 recordFailure 会被 ok 短路、现场丢失
                val failure = if (native.ok) {
                    native.copy(
                        ok = false,
                        stage = SaveErrorInfo.STAGE_AUTOSAVE_TIMEOUT,
                        detail = "auto-save did not produce a valid archive within 60s",
                    )
                } else {
                    native
                }
                SaveFailureRecorder.recordFailure(appContext, failure)
                if (session.noteFailure()) {
                    launch(Dispatchers.Main) notify@{
                        if (documentTasks.autoSave !== session) return@notify
                        showActionToast(R.string.toast_autosave_consecutive_failed, R.drawable.ic_alert_triangle)
                    }
                }
            }
        }
    }
}

internal fun PaintViewModel.emergencySaveOnCrash() {
    if (currentPage != Page.PAINTING) return
    if (isCollabFullSaveRestricted()) return
    try {
        val name = docName.ifBlank { getString(R.string.project_default_name).ifBlank { "Untitled Artwork" } }
        val emergencyFile = File(autoSaveDir(), "$name.emergency.revp")
        val masterPath = currentProjectFile?.takeIf { !it.contains(".autosave") && !it.contains(".emergency") } ?: ""
        val layers3DJson = active3DLayers.values.joinToString(",") { st ->
            val idx = layers.indexOfFirst { it.id == st.layerId }
            val name = if (idx in 0 until layers.size) layers[idx].name else ""
            st.copy(layerIndex = idx, layerName = name).toJsonString()
        }
        val layersTextJson = layersTextJson()
        // 崩溃抢救同样带方向：恢复的工程按抢救快照的方向打开，与自动保存一致。
        val orientationJson = canvasOrientationJsonFragment()
        val extraJson =
            """
            {
                $orientationJson
                "strokeCount": $totalStrokes,
                "elapsedSeconds": $elapsedSeconds,
                "createdTime": $canvasCreatedTime,
                "colorMode": "$colorMode",
                "layerCount": ${layers.size},
                "isEmergencySave": true,
                "isAutoSave": true,
                "masterFilePath": "$masterPath",
                "docName": "$name",
                "dpi": $docDpi,
                "layer_comps": ${layerComps.toJson()},
                "panelDefaults": ${panelDefaultsJson()},
                "selectedLayerIndex": $currentLayerIndex,
                "activeLayerIndex": $currentLayerIndex,
                "active3DLayers": [$layers3DJson],
                "activeTextLayers": [$layersTextJson]
            }
            """.trimIndent()
        val saved = ReverieCoreBridge.saveRevp(emergencyFile.absolutePath, extraJson, null)
        if (saved && emergencyFile.exists() && emergencyFile.length() > 0) {
            referenceStore.bind(emergencyFile.absolutePath, referenceProfileId)
            AutoSaveHistoryManager.recordSnapshot(
                context = appContext,
                sourceRevpFile = emergencyFile,
                displayName = getString(R.string.auto_save_emergency_display_name, name),
                masterPath = masterPath,
                strokeCount = totalStrokes,
                layerCount = layers.size,
                isEmergency = true,
            )
        } else {
            // 崩溃抢救本身失败同样要留下现场：否则用户"崩溃后没有快照"时无从查起
            val info = SaveErrorInfo.parseNativeJson(
                nativeJson = ReverieCoreBridge.getLastSaveError(),
                targetPath = emergencyFile.absolutePath,
                isAutoSave = true,
                docWidth = docWidth,
                docHeight = docHeight,
                layerCount = layers.size,
                context = appContext,
            )
            val failure = if (info.ok) {
                info.copy(
                    ok = false,
                    stage = SaveErrorInfo.STAGE_VERIFY_FAILED,
                    detail = "emergency save reported success but output is missing or empty",
                )
            } else {
                info
            }
            SaveFailureRecorder.recordFailure(appContext, failure)
            android.util.Log.w("RP_IO", "emergencySaveOnCrash failed: stage=${failure.stage}, errno=${failure.errno}")
        }
    } catch (t: Throwable) {
        android.util.Log.e("RP_IO", "emergencySaveOnCrash failed", t)
    }
}

internal fun PaintViewModel.restoreAutoSaveSnapshot(snapshot: AutoSaveSnapshot, asCopy: Boolean = false) {
    val dir = AutoSaveHistoryManager.getHistoryDir(appContext)
    val snapFile = File(dir, snapshot.fileName)
    if (!snapFile.exists()) return

    val targetFile: File
    val projectName: String
    val localizedEmergencySuffix = " (${getString(R.string.auto_save_badge_emergency)})"
    val cleanName = snapshot.displayName
        .removeSuffix(localizedEmergencySuffix)
        .removeSuffix(" (崩溃抢救)")
        .removeSuffix(" (Emergency Rescue)")
    if (asCopy) {
        val rootDir = projectDir()
        var candidateName = getString(R.string.project_default_copy_name, cleanName)
        var candidateFile = File(rootDir, "$candidateName.revp")
        var copyIdx = 2
        while (candidateFile.exists()) {
            candidateName = getString(R.string.project_default_copy_name_indexed, cleanName, copyIdx)
            candidateFile = File(rootDir, "$candidateName.revp")
            copyIdx++
        }
        projectName = candidateName
        targetFile = candidateFile
        snapFile.copyTo(targetFile, overwrite = true)
    } else {
        targetFile = if (snapshot.masterPath.isNotBlank() && File(snapshot.masterPath).parentFile?.exists() == true) {
            File(snapshot.masterPath)
        } else {
            File(projectDir(), "$cleanName.revp")
        }
        projectName = targetFile.nameWithoutExtension
        snapFile.copyTo(targetFile, overwrite = true)
    }

    val project = parseProjectFromFile(targetFile).copy(
        name = projectName,
        filePath = targetFile.absolutePath,
        isAutoSaved = false,
    )
    // Reference copies are local working aids, not historical snapshot contents.
    // A restored copy starts without references; restoring the original may reuse its local mapping.
    if (asCopy) referenceStore.forgetPath(targetFile.absolutePath)
    loadProject(project)
    showActionToast(appContext.getString(R.string.toast_project_restored_autosave), R.drawable.ic_check)
}

internal fun PaintViewModel.discardAndExit() {
    val name = docName.ifBlank { getString(R.string.project_default_name).ifBlank { "Untitled Artwork" } }
    // 1. 删除本次会话产生的所有自动保存临时草稿与抢救文件
    val autoSaveFile = File(autoSaveDir(), "$name.autosave.revp")
    if (autoSaveFile.exists()) {
        autoSaveFile.delete()
    }
    forgetLocalReferences(autoSaveFile)
    val autoSaveTmp = File(autoSaveDir(), "$name.autosave.revp.tmp")
    if (autoSaveTmp.exists()) {
        autoSaveTmp.delete()
    }
    val emergencyFile = File(autoSaveDir(), "$name.emergency.revp")
    if (emergencyFile.exists()) {
        emergencyFile.delete()
    }
    forgetLocalReferences(emergencyFile)
    if (currentProjectFile != null && (currentProjectFile!!.contains(".autosave") || currentProjectFile!!.contains(".emergency"))) {
        val f = File(currentProjectFile!!)
        if (f.exists()) f.delete()
    }
    // 若当前为未保存过的新建工程，丢弃作画时同步清理本次录制的延时摄影残留帧
    val masterFile = currentProjectFile?.let { File(it) }
    if (masterFile == null || !masterFile.exists()) {
        purgeTimelapseFrames()
    }
    // 2. 退出到画廊主页
    goHome()
}

/**
 * 从画廊卡片触发打开工程: 优先交由顶层扭曲波转场托管 (蓄力等待首帧 -> 卡片荡波揭幕);
 * 若转场宿主暂未就绪则回落到直接 [loadProject]。
 */
internal fun PaintViewModel.openProjectFromGallery(
    p: com.reverie.paint.model.Project,
    cardBoundsPx: com.reverie.paint.model.WaveRect? = null,
    focusPx: com.reverie.paint.model.WaveOffset? = null,
    delayCaptureFrames: Int = 0,
) {
    val host = waveTransitionHost
    if (host != null && host.tryOpenProjectFromGallery(p, cardBoundsPx, focusPx, delayCaptureFrames)) {
        return
    }
    lastOpenedProjectPath = p.filePath
    lastOpenedCardBoundsPx = cardBoundsPx
    loadProject(p)
}

/** 画廊转场蓄力期间发生工程加载失败时安全退回画廊 (不触发返回收拢波, 避免暴露空白画布)。 */
internal fun PaintViewModel.abortFailedGalleryLoadToHome() {
    resetDocumentTasks()
    isBlockingLoading = false
    collab.pendingCreateMode = false
    cancelAwaitingFirstFrameAfterLoad()
    pendingCanvasOrientation = null
    currentProjectFile = null
    docName = ""
    isModified = false
    currentPage = Page.HOME
}

internal fun PaintViewModel.loadProject(p: com.reverie.paint.model.Project) {
    resetDocumentTasks()
    android.util.Log.d("RP_IO", "loadProject START: name=${p.name}, path=${p.filePath}, isAutoSaved=${p.isAutoSaved}")
    if (quickShapeDraft?.nativeOriginalActive == true) {
        touchCancel()
        quickShapeDraft = null
        activeQuickShape = null
        isQuickShapeEditing = false
    }
    stopPaintingTimer()
    resetAnimationState()
    resetProjectReferences(loading = true)
    releaseReclaimableCaches(aggressive = true)
    // 注: 这里曾试过在加载前放开 displayBitmap 以压内存峰值, 但会造成首帧空白与
    // 同一工程二次进入失败, 已撤掉; 内存峰值改由 releaseReclaimableCaches 处理。
    val referenceLoadSession = referenceSession
    // 进画面前先作废上一份文档的瓦片网格, 并把尺寸镜像同步成新文档的声明尺寸:
    // 否则首帧 CanvasView.onSizeChanged 会拿旧 coreW/coreH 算 fitScale, 与渲染线程的
    // newDocument(w, h) 并发覆写 renderW/renderH, 画布按旧尺寸拼出新文档的瓦片。
    discardTileGridForDocumentSwitch()
    val preW = if (p.width > 0) p.width else docWidth
    val preH = if (p.height > 0) p.height else docHeight
    if (preW > 0 && preH > 0) {
        docWidth = preW
        docHeight = preH
        coreW = preW
        coreH = preH
        renderW = preW
        renderH = preH
    }
    // Navigate to painting page first, then show loading overlay while reading native file
    currentPage = Page.PAINTING
    isBlockingLoading = true
    blockingLoadingMessage = getString(R.string.project_loading_progress)
    val isRecovered = p.isAutoSaved || p.filePath.contains(".autosave")
    docName = p.name
    lastAutoSaveTimeMs = 0L
    lowMemoryWarnedInSession = false
    val masterFile = if (p.masterFilePath.isNotBlank()) File(p.masterFilePath) else File(projectDir(), "${p.name}.revp")
    currentProjectFile = if (!isRecovered) {
        p.filePath
    } else if (masterFile.exists() && masterFile.absolutePath != p.filePath) {
        masterFile.absolutePath
    } else {
        null
    }

    var loadedCollapsedGroups: Set<String> = emptySet()
    var loadedCollapsedPanels: Set<Long> = emptySet()
    // 旧工程 extraJson 没有 collapsedPanels 字段: 首次打开按"每格默认折叠"补一次;
    // 字段存在 (哪怕空数组 = 用户全部展开过) 则尊重存档, 不再回填
    var loadedCollapsedPanelsPresent = false
    var loadedCanvasOrientation: com.reverie.paint.model.CanvasOrientation? = null
    var loaded3DStates: List<com.reverie.paint.model.Model3DState> = emptyList()
    var loadedTextStates: List<Triple<Long, String, List<com.reverie.paint.model.TypographyConfig>>> = emptyList()
    val compSession = documentTasks
    var loadedComps = LayerComps()
    var loadedPanelDefaults: com.reverie.paint.model.PanelDefaults? = null
    var loadedInfinite = false
    var loadedPigmentMixing = false
    var loadedCreatedTime = 0L
    var documentLoaded = false
    var isHealed = false
    val loadT0 = android.os.SystemClock.elapsedRealtime()
    runCore(
        after = {
            PerfTrace.event(
                "loadProject",
                "ms" to (android.os.SystemClock.elapsedRealtime() - loadT0),
                "layers" to layers.size.toLong(),
                "w" to docWidth.toLong(),
                "h" to docHeight.toLong(),
            )
            if (!documentLoaded) {
                collab.pendingCreateMode = false
                Breadcrumbs.record("IO", "loadProject FAILED for: ${p.name}")
                isBlockingLoading = false
                if (!suppressPaintingLoadingOverlay) {
                    showActionToast(R.string.toast_project_import_unsupported, R.drawable.ic_alert_triangle)
                }
                // 加载失败不留旧方向。
                pendingCanvasOrientation = null
                // 换文档标记必须收掉: 失败时不会再有"新文档首帧", 否则画布会一直不画东西。
                cancelAwaitingFirstFrameAfterLoad()
                lastLoadProjectSucceeded = false
                loadProjectOutcomeVersion++
                return@runCore
            }
            Breadcrumbs.record("IO", "loadProject SUCCESS: ${p.name} (healed=$isHealed)")
            if (referenceSession == referenceLoadSession) {
                if (documentLoaded) restoreLocalProjectReferences(p.filePath)
                else referenceLoading = false
            }
            // 折叠状态要等图层表同步后再还原 (见下方 syncLayersFromNative 之后)
            // 只在加载成功后交出方向；无记录时 pending 为 null，走默认横向。
            pendingCanvasOrientation = loadedCanvasOrientation
            // 先清空上一份文档的全部分格会话镜像 (含 panelCrossMaskStamp 等跨格缓存),
            // 再还原本工程的折叠状态与分格默认值
            resetPanelSessionState()
            selectionSession.reset()
            clearLayerThumbs()
            resetPluginRuntimeState()
            collapsedPanelIds = loadedCollapsedPanels
            isInfiniteCanvas = loadedInfinite
            pigmentMixing = loadedPigmentMixing
            panelDefaults = loadedPanelDefaults ?: DEFAULT_PANEL_DEFAULTS
            initialStrokeCount = p.strokeCount
            totalStrokes = p.strokeCount
            isModified = isRecovered || isHealed // 异常恢复或自愈的工程标记为未保存
            selectionDirty = false // 刚读出来的选中层就是磁盘上的状态
            docWidth = if (coreW > 0) coreW else p.width
            docHeight = if (coreH > 0) coreH else p.height
            docDpi = if (p.dpi > 0) p.dpi else 300
            docName = p.name
            checkBrushSizeLimit()

            val masterFile = if (p.masterFilePath.isNotBlank()) File(p.masterFilePath) else File(projectDir(), "${p.name}.revp")
            currentProjectFile = if (!isRecovered) {
                p.filePath
            } else if (masterFile.exists() && masterFile.absolutePath != p.filePath) {
                masterFile.absolutePath
            } else {
                null
            }

            elapsedSeconds = p.elapsedSeconds
            // 统计基线对齐存档值: 重开工程时不该把历史时长再记进今天一次
            resetStatsBaseline()
            canvasCreatedTime = when {
                loadedCreatedTime > 0L -> loadedCreatedTime
                p.createdTime > 0L -> p.createdTime
                p.lastModified > 0L -> p.lastModified
                else -> System.currentTimeMillis()
            }
            colorMode = p.colorMode
            syncLayersFromNative()
            if (documentTasks === compSession) {
                compSession.layerComps.value = loadedComps
                rememberCompLayerIds()
            }
            // 折叠状态按"名字/名字@序号"还原成层 id 键 —— 必须晚于 syncLayersFromNative,
            // 否则 layers 还是旧文档/空表, 一个都对不上
            applyCollapsedGroupsFromFile(loadedCollapsedGroups)
            // 文档加载完成后重建分格镜像 (工程里的分格结构/侧表元数据随 maindoc.xml 恢复)
            refreshPanels()
            // 旧档没有 collapsedPanels: 现有格补一次默认折叠 (之后用户展开会写回字段, 不再回填)
            if (!loadedCollapsedPanelsPresent && panels.isNotEmpty()) {
                collapsedPanelIds = collapsedPanelIds + panels.map { it.panelId }
            }
            // 工程刚载入时图层面板可能早已打开: 面板打开时的强制刷新跑在 loadRevp 之前,
            // 那一刻 layerCount() 还是 0 (或旧文档), 之后没人再触发, 面板就停在透明缩略图上,
            // 直到第一次落笔 (afterLayerMutation) 才恢复。这里补一次。
            refreshLayerThumbs(force = layerThumbsVisible)
            val targetLayer = p.selectedLayerIndex
            if (targetLayer in 0 until layers.size && currentLayerIndex != targetLayer) {
                currentLayerIndex = targetLayer
            }

            // 恢复 3D 参考图层 (保证在 syncLayersFromNative 更新 layers 之后准确绑定)
            if (loaded3DStates.isNotEmpty()) {
                val map = HashMap<Long, com.reverie.paint.model.Model3DState>()
                for (st in loaded3DStates) {
                    val target = layers.find { it.name == st.layerName && it.name.isNotBlank() && !map.containsKey(it.id) }
                        ?: (if (st.layerIndex in 0 until layers.size && !map.containsKey(layers[st.layerIndex].id)) layers[st.layerIndex] else null)
                        ?: layers.find { it.name.contains("3D", ignoreCase = true) && !map.containsKey(it.id) }
                    if (target != null) {
                        map[target.id] = st.copy(layerId = target.id, layerIndex = target.index, layerName = target.name)
                    }
                }
                active3DLayers = map
                // 清空底层 Krita 颜料图层的烘焙静态像素，交由实时 120Hz 视口 Canvas3DDrawer 渲染，避免重影叠画
                for (layerId in map.keys) {
                    ensure3DLayerClearedInCore(layerId)
                }
                // 后台预热模型解析, 避免打开工程后第一帧在主线程解析 GLB 卡顿
                for (st in map.values) {
                    prewarm3DModel(st)
                }
            } else {
                active3DLayers = emptyMap()
            }

            // 恢复文字图层 (保证在 syncLayersFromNative 更新 layers 之后准确绑定)
            if (loadedTextStates.isNotEmpty()) {
                val map = HashMap<Long, List<com.reverie.paint.model.TypographyConfig>>()
                for ((oldId, name, items) in loadedTextStates) {
                    val target = layers.find { it.name == name && it.name.isNotBlank() && !map.containsKey(it.id) }
                        ?: layers.find { it.id == oldId && !map.containsKey(it.id) }
                        ?: layers.find { (it.name.startsWith("文本") || it.name.startsWith("Text")) && !map.containsKey(it.id) }
                    if (target != null) {
                        map[target.id] = items
                    }
                }
                activeTextLayers = map
            } else {
                activeTextLayers = emptyMap()
            }
            editingTextLayerId = null
            editingTextItemId = null
            toolBeforeTextLayer = null
            com.reverie.paint.core.plugin.PluginEvents.post("document.opened", docName)
            frontBufferQuietUntilMs = FrontBufferQuiet.onDocumentLoaded(
                android.os.SystemClock.uptimeMillis(),
                PaintViewModel.NEW_CANVAS_FRONT_BUFFER_QUIET_MS,
            )
            startPaintingTimer()
            if (isBrushPresetsLoading || !brushPresetsLoaded || brushPresets.isEmpty()) {
                val waitForBrushSync = isUpdatingBuiltInBrushes || needsBuiltInBrushSync()
                loadBrushPresets()
                if (waitForBrushSync) {
                    isBlockingLoading = true
                    blockingLoadingMessage = getString(R.string.brush_presets_updating)
                } else {
                    isBlockingLoading = false
                    primeActiveBrushForCanvasEntry()
                }
            } else {
                isBlockingLoading = false
                val targetTool = currentToolId.ifBlank { "brush" }
                applyTool(targetTool, force = true)
            }
            syncTextLayerToolLockState()
            // 遮罩留到新文档的第一帧真的上屏为止: 从 discardTileGridForDocumentSwitch 起
            // 画布就不画任何文档像素了 (旧网格已作废、旧整图缓冲已放掉), 提前撤遮罩只会
            // 让用户看到一片空白 —— 那正是上一次"加载前清 displayBitmap"被回退的原因。
            beginAwaitingFirstFrameAfterLoad()
            lastLoadProjectSucceeded = true
            loadProjectOutcomeVersion++
            if (collab.pendingCreateMode) {
                hostRoomOnCreatedCanvas(docWidth, docHeight)
            }
            if (isRecovered) {
                showActionToast(R.string.toast_project_restored_autosave, R.drawable.ic_save)
            } else if (isHealed) {
                showActionToast(R.string.toast_project_healed_recovery, R.drawable.ic_alert_triangle)
            }
            android.util.Log.d("RP_IO", "loadProject AFTER: docW=$docWidth, docH=$docHeight, currentProjectFile=$currentProjectFile, isModified=$isModified, layers=${layers.size}, currentLayer=$currentLayerIndex, isHealed=$isHealed")
        },
    ) {
        val file = java.io.File(p.filePath)
        android.util.Log.d("RP_IO", "loadProject OP: file exists=${file.exists()}, length=${file.length()}")
        if (file.exists()) {
            val actualFormat = sniffFileFormat(file) ?: file.extension.lowercase()
            val ok =
                if (actualFormat == "revp" || actualFormat == "kra") {
                    if (actualFormat == "revp") {
                        try {
                            java.util.zip.ZipFile(file).use { zip ->
                                val metaEntry = zip.getEntry("meta.json")
                                if (metaEntry != null) {
                                    val text = zip.getInputStream(metaEntry).bufferedReader().use { it.readText() }
                                    val json = org.json.JSONObject(text)
                                    val arr = json.optJSONArray("collapsedGroups")
                                    if (arr != null) {
                                        val set = mutableSetOf<String>()
                                        for (i in 0 until arr.length()) {
                                            set.add(arr.getString(i))
                                        }
                                        loadedCollapsedGroups = set
                                    }
                                    val panelArr = json.optJSONArray("collapsedPanels")
                                    if (panelArr != null) {
                                        loadedCollapsedPanelsPresent = true
                                        val panelSet = mutableSetOf<Long>()
                                        for (i in 0 until panelArr.length()) {
                                            val v = panelArr.optLong(i, Long.MIN_VALUE)
                                            if (v != Long.MIN_VALUE) panelSet.add(v)
                                        }
                                        loadedCollapsedPanels = panelSet
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("RP_IO", "Failed to parse collapsedGroups", e)
                        }
                    }
                    val res = ReverieCoreBridge.loadRevp(file.absolutePath)
                    android.util.Log.d("RP_IO", "loadRevp returned $res, nativeDocW=${ReverieCoreBridge.docWidth()}, nativeDocH=${ReverieCoreBridge.docHeight()}, nativeLayers=${ReverieCoreBridge.layerCount()}")
                    res
                } else if (actualFormat == "psd") {
                    val res = ReverieCoreBridge.loadPsd(file.absolutePath)
                    android.util.Log.d("RP_IO", "loadPsd returned $res, nativeDocW=${ReverieCoreBridge.docWidth()}, nativeDocH=${ReverieCoreBridge.docHeight()}, nativeLayers=${ReverieCoreBridge.layerCount()}")
                    res
                } else {
                    ReverieCoreBridge.loadPng(file.absolutePath)
                }
            if (ok) {
                loadedInfinite = ReverieCoreBridge.isInfiniteCanvas()
                coreInfinite = loadedInfinite
                loadedPigmentMixing = ReverieCoreBridge.pigmentMixing()
                documentLoaded = true
                // 非 .revp 加载不会重建资源表; 清掉上一个工程的 SRT/音频, 避免串进新文档。
                // .revp 由 loadRevp 自己覆盖, 不能清, 否则会把刚载入的字幕抹掉。
                if (actualFormat != "revp") clearInheritedRevAssets()
                isHealed = ReverieCoreBridge.isLastLoadHealed()
                coreW = ReverieCoreBridge.docWidth()
                coreH = ReverieCoreBridge.docHeight()
                renderW = coreW
                renderH = coreH
                displayBufferInvalid = true
                // 新文档的撤销栈是 C++ 侧新建的, 每次都要重新应用历史上限
                ReverieCoreBridge.setUndoLimit(maxUndoSteps)
                ReverieCoreBridge.setMinDabStepEnabled(largeBrushGuardEnabled)
                ReverieCoreBridge.setBrushColor(brushColor)
                ReverieCoreBridge.setBrushSecondaryColor(brushSecondaryColor)
                refreshSavedSelections()

                // 恢复退出时选中的图层
                val nLayers = ReverieCoreBridge.layerCount()
                var targetLayer = p.selectedLayerIndex
                if (actualFormat == "revp") {
                    try {
                        ZipFile(file).use { zip ->
                            val metaEntry = zip.getEntry("meta.json")
                            if (metaEntry != null) {
                                val text = zip.getInputStream(metaEntry).bufferedReader().use { it.readText() }
                                val json = JSONObject(text)
                                loadedCreatedTime = com.reverie.paint.model.RevpMetadataTime.parseCreatedTimeMillis(
                                    json.opt("createdTime"),
                                )
                                val idx = json.optInt("selectedLayerIndex", json.optInt("activeLayerIndex", json.optInt("currentLayerIndex", -1)))
                                if (idx in 0 until nLayers) {
                                    targetLayer = idx
                                }
                                // 只读二值方向，不恢复缩放/平移/视图中心；缺失或非法值返回 null。
                                loadedCanvasOrientation = com.reverie.paint.model.CanvasOrientation.fromJsonValue(
                                    json.optString(com.reverie.paint.model.CanvasOrientation.META_KEY),
                                )
                                val arr3D = json.optJSONArray("active3DLayers")
                                if (arr3D != null && arr3D.length() > 0) {
                                    val parsedStates = ArrayList<com.reverie.paint.model.Model3DState>()
                                    for (k in 0 until arr3D.length()) {
                                        val obj = arr3D.optJSONObject(k)
                                        if (obj != null) {
                                            val st = com.reverie.paint.model.Model3DState.fromJsonObject(obj)
                                            parsedStates.add(st)
                                        }
                                    }
                                    loaded3DStates = parsedStates
                                }
                                val arrText = json.optJSONArray("activeTextLayers")
                                if (arrText != null && arrText.length() > 0) {
                                    val parsedText = ArrayList<Triple<Long, String, List<com.reverie.paint.model.TypographyConfig>>>()
                                    for (k in 0 until arrText.length()) {
                                        val obj = arrText.optJSONObject(k)
                                        if (obj != null) {
                                            val oldId = obj.optLong("layerId", 0L)
                                            val name = obj.optString("layerName", "")
                                            val parsed = parseTextLayerJson(obj)
                                            if (parsed != null && parsed.second.isNotEmpty()) {
                                                parsedText.add(Triple(oldId, name, parsed.second))
                                            }
                                        }
                                    }
                                    loadedTextStates = parsedText
                                }
                                loadedComps = LayerComps.fromJson(json.optJSONObject("layer_comps"))
                                // 分格默认样式 (无则恢复为出厂默认)
                                json.optJSONObject("panelDefaults")?.let { pdObj ->
                                    loadedPanelDefaults = com.reverie.paint.model.PanelDefaults(
                                        borderWidth = pdObj.optDouble("borderWidth", DEFAULT_PANEL_DEFAULTS.borderWidth.toDouble()).toFloat(),
                                        borderColor = pdObj.optInt("borderColor", DEFAULT_PANEL_DEFAULTS.borderColor),
                                        hGap = pdObj.optDouble("hGap", DEFAULT_PANEL_DEFAULTS.hGap.toDouble()).toFloat(),
                                        vGap = pdObj.optDouble("vGap", DEFAULT_PANEL_DEFAULTS.vGap.toDouble()).toFloat(),
                                        fillColor = pdObj.optInt("fillColor", DEFAULT_PANEL_DEFAULTS.fillColor),
                                        fillEnabled = pdObj.optBoolean("fillEnabled", DEFAULT_PANEL_DEFAULTS.fillEnabled),
                                        cornerRadius = pdObj.optDouble("cornerRadius", DEFAULT_PANEL_DEFAULTS.cornerRadius.toDouble()).toFloat(),
                                        cropEnabled = pdObj.optBoolean("cropEnabled", true),
                                    )
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
                if (targetLayer in 0 until nLayers) {
                    ReverieCoreBridge.setCurrentLayer(targetLayer)
                }

                // 打开的工程可能是动画工程 (KRA/REVP 内已存有关键帧通道)。这里在
                // 渲染线程上补同步一次动画状态, 并让时间轴自动展开 —— 否则用户
                // 重新打开逐帧工程时会看不到任何帧的证据, 以为帧全丢了。
                val animated = ReverieCoreBridge.animationEnabled()
                if (animated) {
                    syncAnimationFromNative()
                }
                mainHandler.post {
                    if (animated) {
                        anim.enabled = true
                        anim.panelOpen = true
                    } else {
                        resetAnimationState()
                    }
                }
                android.util.Log.d("RP_IO", "loadProject OP OK: coreW=$coreW, coreH=$coreH, nativeLayers=${ReverieCoreBridge.layerCount()}, animated=$animated")
            } else {
                mainHandler.post { if (referenceSession == referenceLoadSession) referenceLoading = false }
                android.util.Log.e("RP_IO", "loadProject OP FAILED for ${file.absolutePath}")
            }
        }
    }
}

// Current folder stack navigation: null means Root, otherwise the folder Project

internal fun PaintViewModel.createFolder(name: String) {
    val root = projectDir()
    val folder = File(root, name.trim())
    if (!folder.exists()) {
        folder.mkdirs()
    }
    refreshProjects()
}

internal fun PaintViewModel.createStackWithProjects(
    name: String,
    projects: List<com.reverie.paint.model.Project>,
) {
    val root = projectDir()
    val folder = File(root, name.trim())
    if (!folder.exists()) {
        folder.mkdirs()
    }
    moveProjectsToFolder(projects, name.trim())
}

internal fun generateDefaultStackName(
    existingProjects: List<com.reverie.paint.model.Project>,
    baseName: String,
    indexedFormat: String,
): String {
    val existingNames = existingProjects.filter { it.isFolder }.map { it.name }.toSet()
    if (!existingNames.contains(baseName)) {
        return baseName
    }
    var i = 1
    while (true) {
        val candidate = String.format(Locale.getDefault(), indexedFormat, i)
        if (!existingNames.contains(candidate)) {
            return candidate
        }
        i++
    }
}

private fun PaintViewModel.moveSingleProjectFile(srcFile: File, destDir: File) {
    if (!srcFile.exists()) return
    val destFile = resolveUniqueMoveDestination(srcFile, destDir) ?: return
    if (destFile.exists()) return
    if (srcFile.renameTo(destFile)) {
        referenceStore.move(srcFile, destFile)
        renameTimelapseData(oldFile = srcFile, newFile = destFile)
        projectLibrary.metadata.remove(srcFile.absolutePath)
        projectLibrary.metadata.remove(destFile.absolutePath)
        dropProjectThumbCache(srcFile.nameWithoutExtension)
        dropProjectThumbCache(destFile.nameWithoutExtension)
    }
}

internal fun PaintViewModel.moveProjectToFolder(
    p: com.reverie.paint.model.Project,
    targetFolderName: String?,
) {
    val srcFile = File(p.filePath)
    if (!srcFile.exists()) return
    val root = projectDir()
    val destDir = if (targetFolderName.isNullOrBlank()) root else File(root, targetFolderName)
    if (!destDir.exists()) destDir.mkdirs()
    moveSingleProjectFile(srcFile, destDir)
    refreshProjects()
}

internal fun PaintViewModel.moveProjectsToFolder(
    projects: List<com.reverie.paint.model.Project>,
    targetFolderName: String?,
) {
    val root = projectDir()
    val destDir = if (targetFolderName.isNullOrBlank()) root else File(root, targetFolderName)
    if (!destDir.exists()) destDir.mkdirs()
    projects.forEach { p ->
        if (!p.isFolder) {
            moveSingleProjectFile(File(p.filePath), destDir)
        }
    }
    refreshProjects()
}

internal fun PaintViewModel.setFolderCover(
    folder: com.reverie.paint.model.Project,
    coverProject: com.reverie.paint.model.Project,
) {
    if (!folder.isFolder) return
    val folderDir = File(folder.filePath)
    if (!folderDir.exists() || !folderDir.isDirectory) return
    val coverFile = File(folderDir, ".cover")
    val projectFile = File(coverProject.filePath)
    coverFile.writeText(projectFile.name)
    refreshProjects()
}

internal fun PaintViewModel.clearFolderCover(
    folder: com.reverie.paint.model.Project,
) {
    if (!folder.isFolder) return
    val coverFile = File(folder.filePath, ".cover")
    if (coverFile.exists()) coverFile.delete()
    refreshProjects()
}

/**
 * 画廊缩略图的磁盘缓存文件 (`cacheDir/<工程名>_thumb.png`, 见 `buildProjectList`)。
 *
 * 缓存 key 是**工程名**而不是路径, 所以删除/重命名工程时必须同步清掉, 否则同名工程
 * (恢复备份、从别处拷回同一个 .revp) 会命中**已被删除的那个工程**的预览图 ——
 * `lastModified()` 比 .revp 新时, 刷新条件 `cacheThumb.lastModified() < f.lastModified()`
 * 甚至不会再生成, 于是画廊里一直挂着删掉的那张图。
 */
internal fun PaintViewModel.projectThumbCacheFile(projectName: String): File =
    File(appContext.cacheDir, "${projectName}_thumb.png")

/** 删掉某个工程名对应的画廊缩略图磁盘缓存 (删除/重命名时调用)。 */
internal fun PaintViewModel.dropProjectThumbCache(projectName: String) {
    if (projectName.isBlank()) return
    runCatching {
        val f = projectThumbCacheFile(projectName)
        if (f.exists()) f.delete()
        // 迁移前的命名: `<文件名>_thumb.png` 与本函数同源, 但 autosave 的 nameWithoutExtension
        // 可能带 .autosave 后缀, 两种都清一遍。
        val alt = File(appContext.cacheDir, "${projectName.removeSuffix(".autosave")}_thumb.png")
        if (alt.exists()) alt.delete()
    }
}

internal fun PaintViewModel.deleteProject(p: com.reverie.paint.model.Project) {
    if (p.isFolder) {
        val dir = File(p.filePath)
        if (dir.exists() && dir.isDirectory) {
            dir.walkTopDown().forEach { subFile ->
                if (subFile.isFile && subFile.extension.lowercase() in listOf("revp", "kra", "psd")) {
                    val subProj = com.reverie.paint.model.Project(
                        name = subFile.nameWithoutExtension.removeSuffix(".autosave"),
                        filePath = subFile.absolutePath,
                    )
                    deleteTimelapseData(subProj)
                    dropProjectThumbCache(subFile.nameWithoutExtension)
                }
            }
            dir.deleteRecursively()
        }
        cleanTimelapseFolder(dir.name)
    } else {
        val file = File(p.filePath)
        if (file.exists()) file.delete()
        dropProjectThumbCache(file.nameWithoutExtension)
        deleteTimelapseData(p)
    }
    if (!File(p.filePath).exists()) forgetLocalReferences(File(p.filePath))
    refreshProjects()
}

private fun PaintViewModel.renameConflictContext(
    p: com.reverie.paint.model.Project,
    file: File,
): Pair<List<File>, Set<String>> {
    if (p.isFolder) return emptyList<File>() to emptySet()
    val autoDir = autoSaveDir()
    val rootDir = projectDir()
    val parentCanonical = file.parentFile?.canonicalFile
    val extraDirs = when {
        parentCanonical == autoDir.canonicalFile -> {
            val galleryDir = p.masterFilePath
                .takeIf { it.isNotBlank() }
                ?.let { File(it).parentFile }
                ?.takeIf { it.exists() && it.isDirectory }
                ?: currentFolder?.let { File(it.filePath) }?.takeIf { it.exists() && it.isDirectory }
                ?: rootDir
            listOf(galleryDir)
        }
        parentCanonical == rootDir.canonicalFile -> listOf(autoDir)
        else -> emptyList()
    }
    val extraNames = projects
        .asSequence()
        .filter { !it.isFolder && it.isAutoSaved && it.filePath != p.filePath }
        .map { it.name }
        .toSet()
    return extraDirs to extraNames
}

internal fun PaintViewModel.validateProjectRename(
    p: com.reverie.paint.model.Project,
    newName: String,
): ProjectRenameError? {
    val file = File(p.filePath)
    val (extraDirs, extraNames) = renameConflictContext(p, file)
    return checkProjectRenameError(
        source = file,
        isFolder = p.isFolder,
        newName = newName,
        extraConflictDirs = extraDirs,
        extraConflictNames = extraNames,
    )
}

internal fun PaintViewModel.validateSaveAsName(newName: String): ProjectRenameError? {
    validateProjectName(newName)?.let { return it }
    val trimmed = newName.trim()
    val currentFile = currentProjectFile
        ?.let { File(it) }
        ?.takeIf { it.parentFile?.exists() == true && !it.name.contains(".autosave") }
    val targetDir = currentFile?.parentFile
        ?: currentFolder?.let { File(it.filePath) }?.takeIf { it.exists() && it.isDirectory }
        ?: projectDir()
    val finalFile = File(targetDir, "$trimmed.revp")
    if (currentFile != null && finalFile.absolutePath == currentFile.absolutePath) {
        return null
    }
    if (finalFile.exists() || hasArtworkNameConflictInDir(targetDir, trimmed, ignoreFile = currentFile)) {
        return ProjectRenameError.ALREADY_EXISTS
    }
    return null
}

internal fun PaintViewModel.renameProject(
    p: com.reverie.paint.model.Project,
    newName: String,
): ProjectRenameResult {
    val file = File(p.filePath)
    val (extraDirs, extraNames) = renameConflictContext(p, file)
    val result = renameProjectFileSafely(
        source = file,
        isFolder = p.isFolder,
        newName = newName,
        extraConflictDirs = extraDirs,
        extraConflictNames = extraNames,
    )
    if (result is ProjectRenameResult.Success) {
        val oldFile = result.oldFile
        val target = result.newFile
        referenceStore.move(oldFile, target)
        projectLibrary.metadata.remove(oldFile.absolutePath)
        projectLibrary.metadata.remove(target.absolutePath)
        if (p.isFolder) {
            renameTimelapseFolder(p.name, target.name)
            if (currentFolder?.filePath == oldFile.absolutePath) {
                currentFolder = currentFolder?.copy(
                    name = target.name,
                    filePath = target.absolutePath,
                    folderPath = target.absolutePath,
                )
            }
        } else {
            renameTimelapseData(oldFile = oldFile, newFile = target)
            // 缩略图缓存按工程名索引: 旧名与目标名缓存都清掉, 避免改名后命中历史同名预览。
            dropProjectThumbCache(oldFile.nameWithoutExtension)
            dropProjectThumbCache(target.nameWithoutExtension)
            oldFile.parentFile?.let { parentDir ->
                val coverFile = File(parentDir, ".cover")
                if (coverFile.isFile) {
                    runCatching {
                        if (coverFile.readText().trim() == oldFile.name) {
                            coverFile.writeText(target.name)
                        }
                    }
                }
            }
        }
        refreshProjects()
    }
    return result
}

internal fun PaintViewModel.duplicateProject(p: com.reverie.paint.model.Project) {
    duplicateProjectFiles(listOf(p), single = true)
}

internal fun PaintViewModel.deleteProjects(projects: List<com.reverie.paint.model.Project>) {
    projects.forEach { p ->
        if (p.isFolder) {
            val dir = File(p.filePath)
            if (dir.exists() && dir.isDirectory) {
                dir.walkTopDown().forEach { subFile ->
                    if (subFile.isFile && subFile.extension.lowercase() in listOf("revp", "kra", "psd")) {
                        val subProj = com.reverie.paint.model.Project(
                            name = subFile.nameWithoutExtension.removeSuffix(".autosave"),
                            filePath = subFile.absolutePath,
                        )
                        deleteTimelapseData(subProj)
                        dropProjectThumbCache(subFile.nameWithoutExtension)
                    }
                }
                dir.deleteRecursively()
            }
            cleanTimelapseFolder(dir.name)
        } else {
            val file = File(p.filePath)
            if (file.exists()) file.delete()
            dropProjectThumbCache(file.nameWithoutExtension)
            deleteTimelapseData(p)
        }
        if (!File(p.filePath).exists()) forgetLocalReferences(File(p.filePath))
    }
    refreshProjects()
}

internal fun PaintViewModel.duplicateProjects(projects: List<com.reverie.paint.model.Project>) {
    duplicateProjectFiles(projects, single = false)
}

private fun PaintViewModel.duplicateProjectFiles(
    projects: List<com.reverie.paint.model.Project>,
    single: Boolean,
) {
    if (isBlockingLoading) return
    val sources = projects.filter { !it.isFolder }
    if (sources.isEmpty()) return
    isBlockingLoading = true
    blockingLoadingMessage = getString(R.string.project_copying_progress, 1, sources.size)
    viewModelScope.launch {
        var count = 0
        var lastName = ""
        try {
            for ((index, project) in sources.withIndex()) {
                blockingLoadingMessage = getString(R.string.project_copying_progress, index + 1, sources.size)
                val copiedName = withContext(Dispatchers.IO) {
                    val source = File(project.filePath)
                    var target: File? = null
                    var ownsTarget = false
                    try {
                        check(source.isFile && source.length() > 0L) { "Source is missing or empty" }
                        val directory = source.parentFile ?: error("Source has no parent directory")
                        var name = getString(R.string.project_default_copy_name, project.name)
                        var counter = 2
                        // Reserve the destination without replacing an existing artwork.
                        while (true) {
                            val candidate = File(directory, "$name.${source.extension}")
                            if (candidate.createNewFile()) {
                                target = candidate
                                ownsTarget = true
                                break
                            }
                            name = getString(R.string.project_default_copy_name_indexed, project.name, counter++)
                        }
                        source.inputStream().use { input ->
                            requireNotNull(target).outputStream().use { output -> input.copyTo(output) }
                        }
                        val srcFrames = getTimelapseFramesDir(project)
                        val dstProject = com.reverie.paint.model.Project(name = name, filePath = target.absolutePath)
                        val dstFrames = getTimelapseFramesDir(dstProject)
                        if (srcFrames?.exists() == true && dstFrames != null) {
                            srcFrames.copyRecursively(dstFrames, overwrite = true)
                        }
                        name
                    } catch (e: Exception) {
                        if (ownsTarget) target?.delete()
                        android.util.Log.e("RP_PROJECT", "duplicateProject failed", e)
                        null
                    }
                }
                if (copiedName != null) {
                    count++
                    lastName = copiedName
                }
            }
            if (count < sources.size) {
                showPluralToast(R.plurals.project_copy_result, R.drawable.ic_copy, count, count, sources.size - count)
            } else if (single) {
                showActionToast(R.string.toast_project_duplicate_created, R.drawable.ic_copy, lastName)
            } else {
                showPluralToast(R.plurals.gallery_toast_batch_duplicated, R.drawable.ic_copy, count, count)
            }
        } finally {
            isBlockingLoading = false
            blockingLoadingMessage = ""
            refreshProjects()
        }
    }
}

fun shareProjectFile(context: android.content.Context, p: com.reverie.paint.model.Project) {
    if (p.isFolder) return
    val file = File(p.filePath)
    if (!file.exists()) return
    try {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val ext = file.extension.lowercase()
        val mime = when (ext) {
            "revp" -> "application/x-reveriepaint"
            "kra" -> "application/x-krita"
            "psd" -> "image/vnd.adobe.photoshop"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "*/*"
        }
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = mime
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            android.content.Intent.createChooser(
                intent,
                context.getString(R.string.project_share_chooser_single, p.name),
            ),
        )
    } catch (e: Exception) {
        android.widget.Toast.makeText(
            context,
            context.getString(R.string.project_share_failed, e.message.orEmpty()),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }
}

fun shareProjectFiles(context: android.content.Context, projects: List<com.reverie.paint.model.Project>) {
    val nonFolders = projects.filter { !it.isFolder }
    if (nonFolders.isEmpty()) return
    if (nonFolders.size == 1) {
        shareProjectFile(context, nonFolders[0])
        return
    }
    try {
        val uris = ArrayList<android.net.Uri>()
        for (p in nonFolders) {
            val file = File(p.filePath)
            if (file.exists()) {
                uris.add(
                    androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                )
            }
        }
        if (uris.isEmpty()) return
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            android.content.Intent.createChooser(
                intent,
                context.resources.getQuantityString(R.plurals.project_share_chooser_batch, uris.size, uris.size),
            ),
        )
    } catch (e: Exception) {
        android.widget.Toast.makeText(
            context,
            context.getString(R.string.project_share_batch_failed, e.message.orEmpty()),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }
}

internal fun PaintViewModel.parseProjectFromFile(f: File): com.reverie.paint.model.Project {
    // Metadata cache: parsing re-opens the ZIP per file per refresh, which
    // adds up quickly with many projects on the home page. The entry is
    // valid while the file's mtime and size are unchanged.
    val mtime = f.lastModified()
    val size = f.length()
    val cached = projectLibrary.metadata[f.absolutePath]
    if (cached != null && cached.mtime == mtime && cached.size == size) {
        return cached.project
    }
    var w = 1080
    var h = 1920
    var strokes = 0
    var elapsed = 0L
    var createdTime = 0L
    var dpi = 300
    var layerCount = 1
    var selectedLayerIndex = -1
    var colorModeStr = "RGB 8-bit"
    var previewPath = ""
    var hasRec = false
    var masterPath = ""
    var isAnimation = false
    var isCollab = false
    var collabRoomCode = ""

    val ext = f.extension.lowercase()
    if (ext == "revp" || ext == "kra") {
        try {
            val zip = ZipFile(f)
            try {
                val metaEntry = zip.getEntry("meta.json")
                if (metaEntry != null) {
                    val stream = zip.getInputStream(metaEntry)
                    val text = stream.bufferedReader().use { it.readText() }
                    val json = JSONObject(text)
                    w = json.optInt(if (json.optBoolean("infiniteCanvas")) "canvasWidth" else "width", 1080)
                    h = json.optInt(if (json.optBoolean("infiniteCanvas")) "canvasHeight" else "height", 1920)
                    dpi = json.optInt("dpi", 300)
                    strokes = json.optInt("strokeCount", 0)
                    elapsed = json.optLong("elapsedSeconds", 0L)
                    createdTime = com.reverie.paint.model.RevpMetadataTime.parseCreatedTimeMillis(json.opt("createdTime"))
                    colorModeStr = json.optString("colorMode", "RGB 8-bit")
                    layerCount = json.optJSONArray("layers")?.length() ?: 1
                    selectedLayerIndex = json.optInt("selectedLayerIndex", json.optInt("activeLayerIndex", json.optInt("currentLayerIndex", -1)))
                    masterPath = json.optString("masterFilePath", "")
                    // 动画项目: 任一图层带关键帧通道 (meta.layers[].animated)
                    isAnimation = json.optJSONArray("layers")?.let { arr ->
                        (0 until arr.length()).any { arr.optJSONObject(it)?.optBoolean("animated", false) == true }
                    } ?: false
                    isCollab = json.optBoolean("isCollab", false)
                    collabRoomCode = json.optString("collabRoomCode", "")
                }
                val prevEntry = zip.getEntry("thumbnail.png") ?: zip.getEntry("preview.png")
                if (prevEntry != null) {
                    val cacheThumb = File(appContext.cacheDir, "${f.nameWithoutExtension}_thumb.png")
                    if (!cacheThumb.exists() || cacheThumb.lastModified() < f.lastModified()) {
                        zip.getInputStream(prevEntry).use { input ->
                            cacheThumb.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    previewPath = cacheThumb.absolutePath
                }
                val framesDir = getTimelapseFramesDir(f)
                hasRec = framesDir?.exists() == true && framesDir.isDirectory &&
                    (framesDir.list { _, name -> name.startsWith("frame_") && (name.endsWith(".webp") || name.endsWith(".png")) }?.isNotEmpty() == true)
            } finally {
                zip.close()
            }
        } catch (e: Exception) {
            android.util.Log.e("ReveriePaint", "Failed to parse revp metadata: ${f.name}", e)
        }
    } else if (ext == "psd") {
        val psdMeta = PsdMetadataReader.readMetadata(f)
        if (psdMeta != null) {
            w = psdMeta.width
            h = psdMeta.height
            dpi = psdMeta.dpi
            layerCount = psdMeta.layerCount
            val cacheThumb = File(appContext.cacheDir, "${f.nameWithoutExtension}_thumb.png")
            if (!cacheThumb.exists() || cacheThumb.lastModified() < f.lastModified()) {
                if (PsdMetadataReader.extractThumbnail(f, cacheThumb)) {
                    previewPath = cacheThumb.absolutePath
                }
            } else {
                previewPath = cacheThumb.absolutePath
            }
        }
    } else if (ext == "png") {
        previewPath = f.absolutePath
    }

    val isAutoSaveFile = f.name.contains(".autosave")
    val displayName = if (f.nameWithoutExtension.endsWith(".autosave")) {
        f.nameWithoutExtension.removeSuffix(".autosave")
    } else {
        f.nameWithoutExtension
    }

    return com.reverie.paint.model
        .Project(
            name = displayName,
            width = w,
            height = h,
            dpi = dpi,
            filePath = f.absolutePath,
            previewPath = previewPath,
            strokeCount = strokes,
            elapsedSeconds = elapsed,
            createdTime = createdTime,
            lastModified = f.lastModified(),
            layerCount = layerCount,
            selectedLayerIndex = selectedLayerIndex,
            colorMode = colorModeStr,
            fileSize = f.length(),
            isFolder = false,
            hasRecording = hasRec,
            isAutoSaved = isAutoSaveFile,
            masterFilePath = masterPath,
            isAnimation = isAnimation,
            isCollab = isCollab,
            collabRoomCode = collabRoomCode,
        ).also { p ->
            if (mtime == f.lastModified() && size == f.length()) {
                projectLibrary.metadata[f.absolutePath] = ProjectMetaCacheEntry(mtime, size, p)
            }
        }
}

internal class ProjectMetaCacheEntry(
    val mtime: Long,
    val size: Long,
    val project: com.reverie.paint.model.Project,
)

internal class ProjectLibraryState {
    val metadata = java.util.concurrent.ConcurrentHashMap<String, ProjectMetaCacheEntry>()
    var refreshJob: Job? = null
}

/**
 * 刷新工程列表。
 *
 * 目录扫描与 .revp 元数据解析要走 ZIP 解压和磁盘 IO, 因此整体放到 IO 线程执行,
 * 结果回主线程赋值; 刷新期间保留旧列表 (不置空), 数据就绪后一次性替换。
 *
 * 旧实现同步跑在主线程: 保存刚写出的文件 mtime 已变、元数据缓存必然失效, 于是
 * **每次保存之后都要在主线程重解析一遍刚写出的 .revp**(大画布可达几十 MB),
 * 工程一多就是明显的卡顿 —— 这是"保存很慢"体感的重要来源之一。
 */
internal fun PaintViewModel.refreshProjects() {
    projectLibrary.refreshJob?.cancel()
    projectLibrary.refreshJob =
        viewModelScope.launch {
            val folder = currentFolder
            if (folder != null && folder.isFolder && !File(folder.filePath).exists()) {
                currentFolder = null
            }
            val target = currentFolder
            val list = withContext(Dispatchers.IO) { buildProjectList(target) }
            if (currentFolder?.filePath != target?.filePath) return@launch
            projects = list
            try {
                appContext.appServices?.refreshRecentProjectWidget()
            } catch (_: Throwable) {}
        }
}

/** 纯 IO 部分: 扫描目录并把每个工程解析成 [Project] (带 mtime/size 元数据缓存) */
private fun PaintViewModel.buildProjectList(
    folder: com.reverie.paint.model.Project?,
): List<com.reverie.paint.model.Project> {
    migrateLegacyTimelapseStorage()
    val rootDir = projectDir()
    if (!rootDir.exists()) return emptyList()

    // If currently inside a folder, read projects inside that subfolder
    if (folder != null && folder.isFolder) {
        val dir = File(folder.filePath)
        if (!dir.exists()) return emptyList()
        val files: Array<File> =
            dir
                .listFiles { f: File -> f.isFile && f.extension.lowercase() in listOf("revp", "kra", "psd", "png") }
                ?.newestProjectsFirst()
                ?.toTypedArray() ?: emptyArray()

        val coverFile = File(dir, ".cover")
        val coverName = if (coverFile.exists()) coverFile.readText().trim() else null

        val folderList = files.map { file ->
            val p = parseProjectFromFile(file)
            if (coverName != null && file.name == coverName) {
                p.copy(isFolderCover = true)
            } else {
                p
            }
        }.toMutableList()

        val autoDir = autoSaveDir()
        val autoFiles: Array<File> =
            autoDir
                .listFiles { f: File -> f.isFile && f.extension.lowercase() in listOf("revp", "kra") }
                ?: emptyArray()

        for (autoFile in autoFiles) {
            val parsedAuto = parseProjectFromFile(autoFile)
            val autoProject = parsedAuto.copy(isAutoSaved = true)
            val matchesFolder = if (autoProject.masterFilePath.isNotBlank()) {
                File(autoProject.masterFilePath).parentFile?.absolutePath == dir.absolutePath
            } else {
                false
            }
            if (matchesFolder) {
                val existingIdx = folderList.indexOfFirst { !it.isFolder && it.filePath == autoProject.masterFilePath }
                if (existingIdx != -1) {
                    val existing = folderList[existingIdx]
                    if (autoFile.lastModified() >= existing.lastModified) {
                        folderList[existingIdx] = autoProject
                    }
                } else {
                    folderList.add(0, autoProject)
                }
            }
        }
        return folderList
    }

    // Root level: read both standalone files and folders (画集)
    val list = mutableListOf<com.reverie.paint.model.Project>()
    val allEntries: Array<File> =
        rootDir
            .listFiles()
            ?.newestProjectsFirst()
            ?.toTypedArray() ?: emptyArray()

    for (entry in allEntries) {
        if (entry.isDirectory) {
            // Folder / Stack (画集)
            val subFiles: Array<File> =
                entry
                    .listFiles { f: File -> f.isFile && f.extension.lowercase() in listOf("revp", "kra", "psd", "png") }
                    ?.newestProjectsFirst()
                    ?.toTypedArray() ?: emptyArray()

            val coverFile = File(entry, ".cover")
            val chosenCoverName = if (coverFile.exists()) coverFile.readText().trim() else null

            val subProjects = subFiles.map { file ->
                val p = parseProjectFromFile(file)
                if (chosenCoverName != null && file.name == chosenCoverName) {
                    p.copy(isFolderCover = true)
                } else {
                    p
                }
            }
            val coverProject = subProjects.firstOrNull { it.isFolderCover }
            val orderedSubProjects = if (coverProject != null) {
                listOf(coverProject) + (subProjects - coverProject)
            } else {
                subProjects
            }
            val topThumb = orderedSubProjects.firstOrNull()?.previewPath ?: ""
            val topModified = maxOf(entry.lastModified(), subProjects.maxOfOrNull { it.lastModified } ?: 0L)

            list.add(
                com.reverie.paint.model.Project(
                    name = entry.name,
                    filePath = entry.absolutePath,
                    previewPath = topThumb,
                    lastModified = topModified,
                    isFolder = true,
                    folderPath = entry.absolutePath,
                    items = orderedSubProjects,
                ),
            )
        } else if (entry.isFile && entry.extension.lowercase() in listOf("revp", "kra", "psd", "png")) {
            list.add(parseProjectFromFile(entry))
        }
    }

    // 扫描未正常消费的自动保存异常恢复草稿 (清后台或崩溃后恢复)
    val autoDir = autoSaveDir()
    val autoFiles: Array<File> =
        autoDir
            .listFiles { f: File -> f.isFile && f.extension.lowercase() in listOf("revp", "kra") }
            ?: emptyArray()

    for (autoFile in autoFiles) {
        val parsedAuto = parseProjectFromFile(autoFile)
        val autoProject = parsedAuto.copy(isAutoSaved = true)
        val belongsToSubfolder = autoProject.masterFilePath.isNotBlank() &&
            File(autoProject.masterFilePath).parentFile?.absolutePath != rootDir.absolutePath
        if (belongsToSubfolder) {
            continue
        }
        val existingIdx = if (autoProject.masterFilePath.isNotBlank()) {
            list.indexOfFirst { !it.isFolder && it.filePath == autoProject.masterFilePath }
        } else {
            val candidateMaster = File(rootDir, "${autoProject.name}.revp").absolutePath
            list.indexOfFirst { !it.isFolder && it.filePath == candidateMaster }
        }
        if (existingIdx != -1) {
            val existing = list[existingIdx]
            if (autoFile.lastModified() >= existing.lastModified) {
                list[existingIdx] = autoProject
            }
        } else {
            list.add(0, autoProject)
        }
    }

    return list
}

/**
 * Export the current artwork into various formats:
 * PNG, JPG, PSD, TIFF, KRA, REVP
 */
internal fun PaintViewModel.exportDocument(
    format: String,
    targetFile: java.io.File,
    embedAuthor: Boolean = true,
    onSuccess: (java.io.File) -> Unit,
    infiniteArea: com.reverie.paint.model.InfiniteExportArea? = null,
    onError: (String) -> Unit = {},
) {
    if (isCollabFullSaveRestricted()) {
        val msg = getString(R.string.collab_own_only_in_room_blocked)
        showActionToast(msg, R.drawable.ic_lock)
        onError(msg)
        return
    }
    val fmt = format.lowercase()
    if (isInfiniteCanvas && fmt != "revp" && (fmt != "png" || infiniteArea?.valid != true)) {
        onError(getString(R.string.infinite_export_hint))
        return
    }
    val doc = documentTasks
    if (isTypographyEditing) {
        commitTypographyToCanvas()
    }
    runCore(render = false) {
        if (active3DLayers.isNotEmpty()) {
            commitAllActive3DLayersSync()
        }
        if (!embedAuthor || !authorProfile.enabled) {
            ReverieCoreBridge.setAuthorProfile("")
        } else {
            ReverieCoreBridge.setAuthorProfile(authorProfile.toJson())
        }

        val ok = try {
            when (fmt) {
                "png" -> {
                    // 分格边框已栅格化在图层树内的「格边框」图层，由引擎 renderMergedQImage
                    // 按真实 Z 轴层级、可见性与蒙版裁剪统一合成，不再在导出位图顶层二次重描
                    if (infiniteArea != null) writeInfinitePng(infiniteArea, targetFile, embedAuthor)
                    else ReverieCoreBridge.savePng(targetFile.absolutePath)
                }

                "jpg", "jpeg" -> {
                    val tempPng = java.io.File(appContext.cacheDir, "temp_jpg_${System.currentTimeMillis()}.png")
                    try {
                        if (ReverieCoreBridge.savePng(tempPng.absolutePath)) {
                            val bmp = android.graphics.BitmapFactory.decodeFile(tempPng.absolutePath)
                            if (bmp != null) {
                                // JPEG 不支持 Alpha 通道, 在纯白背景上合成后输出
                                val solidBmp = android.graphics.Bitmap.createBitmap(
                                    bmp.width,
                                    bmp.height,
                                    android.graphics.Bitmap.Config.ARGB_8888,
                                )
                                val canvas = android.graphics.Canvas(solidBmp)
                                canvas.drawColor(android.graphics.Color.WHITE)
                                canvas.drawBitmap(bmp, 0f, 0f, null)
                                bmp.recycle()
                                targetFile.outputStream().use { out ->
                                    solidBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
                                }
                                solidBmp.recycle()

                                if (embedAuthor && authorProfile.enabled && authorProfile.isNotEmpty()) {
                                    try {
                                        val exif = android.media.ExifInterface(targetFile.absolutePath)
                                        val author = authorProfile.name.trim().ifEmpty { authorProfile.nickname.trim() }
                                        if (author.isNotEmpty()) {
                                            exif.setAttribute(android.media.ExifInterface.TAG_ARTIST, author)
                                        }
                                        if (authorProfile.copyright.trim().isNotEmpty()) {
                                            exif.setAttribute(android.media.ExifInterface.TAG_COPYRIGHT, authorProfile.copyright.trim())
                                        }
                                        exif.setAttribute(android.media.ExifInterface.TAG_SOFTWARE, "ReveriePaint")
                                        exif.saveAttributes()
                                    } catch (_: Exception) {}
                                }
                                true
                            } else {
                                false
                            }
                        } else {
                            false
                        }
                    } finally {
                        tempPng.delete()
                    }
                }

                "psd" -> {
                    ReverieCoreBridge.exportPsd(targetFile.absolutePath)
                }

                "kra" -> {
                    ReverieCoreBridge.saveKra(targetFile.absolutePath)
                }

                "revp" -> {
                    val authorSnippet = if (embedAuthor && authorProfile.enabled && authorProfile.isNotEmpty()) {
                        ", \"author\": ${authorProfile.toJson()}"
                    } else ""
                    val extraJson =
                        """
                        {
                            "strokeCount": $totalStrokes,
                            "elapsedSeconds": $elapsedSeconds,
                            "createdTime": $canvasCreatedTime,
                            "colorMode": "$colorMode",
                            "layerCount": ${layers.size},
                            "layer_comps": ${doc.layerComps.value.toJson()},
                            "panelDefaults": ${panelDefaultsJson()},
                            "selectedLayerIndex": $currentLayerIndex,
                            "activeLayerIndex": $currentLayerIndex
                            $authorSnippet
                        }
                        """.trimIndent()
                    ReverieCoreBridge.saveRevp(targetFile.absolutePath, extraJson, null)
                }

                "webp" -> {
                    val tempPng = java.io.File(appContext.cacheDir, "temp_webp.png")
                    if (ReverieCoreBridge.savePng(tempPng.absolutePath)) {
                        val bmp = android.graphics.BitmapFactory.decodeFile(tempPng.absolutePath)
                        if (bmp != null) {
                            targetFile.outputStream().use { out ->
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                    bmp.compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS, 100, out)
                                } else {
                                    @Suppress("DEPRECATION")
                                    bmp.compress(android.graphics.Bitmap.CompressFormat.WEBP, 100, out)
                                }
                            }
                            tempPng.delete()
                            true
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                }

                "tiff", "tif" -> {
                    // Export TIFF via bitmap compression or lossless PNG container fallback
                    val tempPng = java.io.File(appContext.cacheDir, "temp_tiff.png")
                    if (ReverieCoreBridge.savePng(tempPng.absolutePath)) {
                        val bmp = android.graphics.BitmapFactory.decodeFile(tempPng.absolutePath)
                        if (bmp != null) {
                            targetFile.outputStream().use { out ->
                                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                            }
                            true
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                }

                else -> {
                    ReverieCoreBridge.savePng(targetFile.absolutePath)
                }
            }
        } finally {
            if (authorProfile.enabled) {
                ReverieCoreBridge.setAuthorProfile(authorProfile.toJson())
            }
        }
        mainHandler.post {
            for (layerId in active3DLayers.keys) {
                ensure3DLayerClearedInCore(layerId)
            }
            if (ok && targetFile.exists() && targetFile.length() > 0) {
                recordExport()
                onSuccess(targetFile)
            } else {
                onError(getString(R.string.toast_project_export_failed, format))
            }
        }
    }
}

/**
 * Export PNG/JPEG/WEBP image directly to Android MediaStore System Gallery
 */
internal fun PaintViewModel.exportImageToGallery(
    format: String,
    embedAuthor: Boolean = true,
    onSuccess: (android.net.Uri) -> Unit,
    infiniteArea: com.reverie.paint.model.InfiniteExportArea? = null,
    onError: (String) -> Unit = {},
) {
    val fmt = format.lowercase()
    val isJpg = fmt == "jpg" || fmt == "jpeg"
    val isWebp = fmt == "webp"
    val mimeType = when {
        isJpg -> "image/jpeg"
        isWebp -> "image/webp"
        else -> "image/png"
    }
    val ext = when {
        isJpg -> "jpg"
        isWebp -> "webp"
        else -> "png"
    }
    val fileName = "${docName}_${System.currentTimeMillis()}.$ext"

    val tempFile = java.io.File(appContext.cacheDir, fileName)
    exportDocument(
        format = ext,
        targetFile = tempFile,
        embedAuthor = embedAuthor,
        infiniteArea = infiniteArea,
        onSuccess = { file ->
            try {
                val resolver = appContext.contentResolver
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, mimeType)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_PICTURES}/ReveriePaint")
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { input ->
                            input.copyTo(out)
                        }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        values.clear()
                        values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                    }
                    tempFile.delete()
                    onSuccess(uri)
                } else {
                    onError(getString(R.string.toast_project_gallery_create_failed))
                }
            } catch (e: Exception) {
                onError(getString(R.string.toast_project_gallery_save_failed, e.message ?: ""))
            }
        },
        onError = onError,
    )
}

internal fun PaintViewModel.goHome() {
    val host = waveTransitionHost
    if (currentPage == Page.PAINTING && host != null) {
        // 保存退出时优先记住最新存档路径, 方便新建作品保存后也能对齐到画廊新卡片
        if (!currentProjectFile.isNullOrBlank()) {
            lastOpenedProjectPath = currentProjectFile
        }
        if (host.tryReturnToGallery { performGoHomeNow() }) {
            return
        }
    }
    performGoHomeNow()
}

private fun PaintViewModel.performGoHomeNow() {
    resetDocumentTasks()
    if (collab.isActive) {
        leaveCollabRoom()
    }
    resetProjectReferences()
    stopPaintingTimer()
    // 动画播放与状态镜像: 离开绘画页彻底停止并重置动画状态, 避免耗电和跨画布状态残留
    resetAnimationState()
    // 分格镜像同样是文档级缓存: 回主页即清, 下次进入任何画布都不会残留旧格框
    resetPanelSessionState()
    selectionSession.reset()
    resetPluginRuntimeState()
    com.reverie.paint.core.plugin.PluginEvents.post("document.closed")
    // 释放切层闪现位图池, 避免回到主页时常驻内存
    resetLayerFlashState()
    // 离开画布时清理笔刷/图元缓存并通知 C++ 资源池释放非活跃条目
    releaseReclaimableCaches(aggressive = true)
    // 释放 native 文档: g_core 是进程级单例, 不释放则旧 KisImage (所有图层
    // tile) 一直驻留内存, 重新打开时新旧文档共存推高峰值内存 (大文档被 LMK
    // 杀进程)。排队到渲染线程, FIFO 保证已排队的引擎操作先完成; 之后残留的
    // 渲染/保存调用在 C++ 侧空文档防护中安全返回。
    runCore(render = false) {
        ReverieCoreBridge.closeDocument()
        // 文档已关闭, 资源表仍是进程级单例: 清掉字幕/音频, 防止下次新建时继承
        clearInheritedRevAssets()
    }
    currentProjectFile = null
    // 退出即清待恢复方向；丢弃退出不写盘，方向回落到上次保存值。
    pendingCanvasOrientation = null
    docName = ""
    isModified = false
    selectionDirty = false
    recordCreationSession()
    initialStrokeCount = 0
    totalStrokes = 0
    resetStatsBaseline()
    lastAutoSaveTimeMs = 0L
    // Safety net: clear any stuck loading overlay (e.g. if a runCore op threw
    // before after() could set isBlockingLoading = false)
    isBlockingLoading = false
    // 同时收掉"换文档等首帧"的标记: 回到画廊后不会再有新文档的首帧, 留着会让下次进画布
    // 的画布前几帧什么都不画。
    cancelAwaitingFirstFrameAfterLoad()
    active3DLayers = emptyMap()
    activeTextLayers = emptyMap()
    editingTextLayerId = null
    editingTextItemId = null
    show3DPosePanel = false
    currentPage = Page.HOME
    refreshProjects()
}

internal fun PaintViewModel.goCreate() {
    stopPaintingTimer()
    resetAnimationState()
    resetLayerFlashState()
    currentPage = Page.CREATE
}

internal fun PaintViewModel.generateNextProjectName(): String {
    val existingNames = mutableSetOf<String>()
    val root = projectDir()
    root.walkTopDown().filter { it.isFile }.forEach { f ->
        existingNames.add(f.nameWithoutExtension.lowercase())
    }
    val autoDir = autoSaveDir()
    autoDir.walkTopDown().filter { it.isFile }.forEach { f ->
        val cleanName = if (f.nameWithoutExtension.endsWith(".autosave")) {
            f.nameWithoutExtension.removeSuffix(".autosave")
        } else {
            f.nameWithoutExtension
        }
        existingNames.add(cleanName.lowercase())
    }
    projects.forEach { p ->
        existingNames.add(p.name.lowercase())
        p.items.forEach { sub -> existingNames.add(sub.name.lowercase()) }
    }
    if (docName.isNotBlank()) {
        existingNames.add(docName.lowercase())
    }

    var index = 1
    val base = getString(R.string.project_default_name).ifBlank { "Untitled Artwork" }
    if (!existingNames.contains(base.lowercase())) {
        return base
    }
    var candidate = getString(R.string.project_default_name_indexed, index)
    while (existingNames.contains(candidate.lowercase())) {
        index++
        candidate = getString(R.string.project_default_name_indexed, index)
    }
    return candidate
}

internal fun PaintViewModel.startPainting(
    w: Int,
    h: Int,
    dpi: Int = 300,
    name: String? = null,
    initialBitmap: android.graphics.Bitmap? = null,
    initialSnapshotFile: java.io.File? = null,
    animation: Boolean = false,
    animationFps: Int = DEFAULT_ANIMATION_FPS,
    initialPigmentMixing: Boolean = false,
    infiniteCanvas: Boolean = false,
) {
    resetDocumentTasks()
    if (quickShapeDraft?.nativeOriginalActive == true) {
        touchCancel()
        quickShapeDraft = null
        activeQuickShape = null
        isQuickShapeEditing = false
    }
    lastOpenedProjectPath = null
    lastOpenedCardBoundsPx = null
    resetProjectReferences()
    val actualName = name?.ifBlank { null } ?: generateNextProjectName()
    val targetDir = currentFolder?.let { File(it.filePath) }?.takeIf { it.exists() && it.isDirectory }
        ?: projectDir()
    currentProjectFile = File(targetDir, "$actualName.revp").absolutePath
    // 新建画布：显式清空同名残留延时摄影帧目录，杜绝继承任何历史同名残留帧
    purgeTimelapseFrames()
    recordCanvasCreated()
    // 新建工程无记录：默认横向（0°），不继承上一工程的方向。
    pendingCanvasOrientation = null
    docName = actualName
    isModified = false
    selectionDirty = false
    lastAutoSaveTimeMs = 0L
    totalStrokes = 0
    elapsedSeconds = 0L
    resetStatsBaseline()
    canvasCreatedTime = System.currentTimeMillis()
    stopPaintingTimer()
    resetAnimationState()
    // 同 loadProject: 进画面前作废旧网格, 尺寸镜像按新画布先同步好。
    discardTileGridForDocumentSwitch()
    isInfiniteCanvas = infiniteCanvas
    if (w > 0 && h > 0) {
        docWidth = w
        docHeight = h
        coreW = w
        coreH = h
        renderW = w
        renderH = h
    }
    currentPage = Page.PAINTING
    isBlockingLoading = true
    blockingLoadingMessage = getString(R.string.project_creating_canvas)
    var appliedPigmentMixing = false
    runCore(
        after = {
            pigmentMixing = appliedPigmentMixing
            // 镜像只能在主线程写: 引擎线程读快照会与主线程争用 LayerSnapshotProbe 的共享缓冲
            syncLayersFromNative()
            initialStrokeCount = 0
            totalStrokes = 0
            isModified = false
            docWidth = w
            docHeight = h
            docDpi = dpi
            docName = actualName
            checkBrushSizeLimit()
            // 加载层关掉之后用户才能落笔。前缓冲要再静默一段时间，见 frontBufferQuietUntilMs。
            frontBufferQuietUntilMs = FrontBufferQuiet.onDocumentLoaded(
                android.os.SystemClock.uptimeMillis(),
                PaintViewModel.NEW_CANVAS_FRONT_BUFFER_QUIET_MS,
            )
            startPaintingTimer()
            if (isBrushPresetsLoading || !brushPresetsLoaded || brushPresets.isEmpty()) {
                val waitForBrushSync = isUpdatingBuiltInBrushes || needsBuiltInBrushSync()
                loadBrushPresets()
                if (waitForBrushSync) {
                    isBlockingLoading = true
                    blockingLoadingMessage = getString(R.string.brush_presets_updating)
                } else {
                    isBlockingLoading = false
                    primeActiveBrushForCanvasEntry()
                }
            } else {
                isBlockingLoading = false
                val targetTool = currentToolId.ifBlank { "brush" }
                applyTool(targetTool, force = true)
            }
            // 同 loadProject: 新画布第一帧上屏前不让画布画任何文档像素 (遮罩也留到那一刻)。
            beginAwaitingFirstFrameAfterLoad()
            if (animation) {
                anim.enabled = true
                anim.panelOpen = true
                anim.framerate = animationFps
                anim.currentTime = 0
                anim.length = 1
                anim.revision++
                syncAnimationFromNativeAfter()
            } else {
                resetAnimationState()
            }
            collapsedGroupKeys = emptySet()
            // 新文档无分格树: 清空旧文档的全部分格会话镜像, 避免旧格框残留在新画布
            resetPanelSessionState()
            selectionSession.reset()
            clearLayerThumbs()
            resetPluginRuntimeState()
            refreshLayerThumbs()
            refreshPanels()
            active3DLayers = emptyMap()
            activeTextLayers = emptyMap()
            toolBeforeTextLayer = null
            editingTextLayerId = null
            editingTextItemId = null
            show3DPosePanel = false
            com.reverie.paint.core.plugin.PluginEvents.post("document.opened", docName)
        },
    ) {
        try {
            if (ReverieCoreBridge.newDocumentEx(w, h, infiniteCanvas)) {
                coreInfinite = infiniteCanvas
                // newDocument resets mixing. Apply the requested mode before the first frame or stroke.
                appliedPigmentMixing = initialPigmentMixing && ReverieCoreBridge.setPigmentMixing(true)
                coreW = w
                coreH = h
                renderW = w
                renderH = h
                displayBufferInvalid = true
                val bgName = getString(R.string.layer_default_background)
                val layer1Name = getString(R.string.layer_default_paint_layer, 1)
                if (ReverieCoreBridge.layerCount() >= 2) {
                    ReverieCoreBridge.setLayerName(0, bgName)
                    ReverieCoreBridge.setLayerName(1, layer1Name)
                }
                if (initialBitmap != null) {
                    val stampBmp = ImageImportHelper.swapRedAndBlueForStamp(initialBitmap)
                    try {
                        ReverieCoreBridge.stampBitmap(0, 0, stampBmp)
                    } finally {
                        stampBmp.recycle()
                    }
                    ReverieCoreBridge.clearUndoHistory()
                }
                // 引擎资源表是进程级单例, newDocument 不会清: 不清理会让新工程继承
                // 上一个工程的 SRT/音频, 保存时还会把它们写进新 .revp
                clearInheritedRevAssets()
                ReverieCoreBridge.setUndoLimit(maxUndoSteps)
                ReverieCoreBridge.setMinDabStepEnabled(largeBrushGuardEnabled)
                ReverieCoreBridge.setBrushColor(brushColor)
                ReverieCoreBridge.setBrushSecondaryColor(brushSecondaryColor)
                if (animation) {
                    // 动画画布: 为最上面的可动画图层建关键帧通道并设帧率。
                    // 建工程阶段不计入撤销历史 (帧率现在是可撤销的文档设置,
                    // 否则新文档一打开就自带一步"改帧率")
                    ReverieCoreBridge.setUndoCaptureEnabled(false)
                    try {
                        nativeInitAnimation(animationFps)
                    } finally {
                        ReverieCoreBridge.setUndoCaptureEnabled(true)
                    }
                }
            }
        } finally {
            if (initialBitmap != null && !initialBitmap.isRecycled) {
                initialBitmap.recycle()
            }
            initialSnapshotFile?.delete()
        }
    }
}

/** 进入延时摄影序列帧回放页 */
internal fun PaintViewModel.goReplay(p: com.reverie.paint.model.Project? = null) {
    if (p == null) {
        flushPendingTimelapseCapture()
    }
    stopPaintingTimer()
    resetAnimationState()
    replayProject = p
    currentPage = Page.REPLAY
}

/** 退出回放页 */
internal fun PaintViewModel.exitReplay() {
    replayProject = null
    if (docWidth > 0 && currentProjectFile != null) {
        currentPage = Page.PAINTING
    } else {
        goHome()
    }
}

internal fun PaintViewModel.openProject(p: com.reverie.paint.model.Project) {
    loadProject(p)
}

internal fun PaintViewModel.refreshDisplay() {
    scheduleRender(immediate = true)
}

/** A document option. The engine snapshots it at pen-down, so no repaint is needed. */
internal fun PaintViewModel.updatePigmentMixing(enabled: Boolean) {
    if (isBlockingLoading || enabled == pigmentMixing) return
    val session = documentTasks
    var applied = false
    runCore(render = false, after = {
        if (session === documentTasks && applied) {
            pigmentMixing = enabled
            markMajorOp()
        }
    }) {
        if (session === documentTasks) applied = ReverieCoreBridge.setPigmentMixing(enabled)
    }
}
