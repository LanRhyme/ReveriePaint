/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.backup.BackupFrequency
import com.reverie.paint.core.backup.BackupInspectionResult
import com.reverie.paint.core.backup.LocalBackupDirectory
import com.reverie.paint.core.backup.LocalBackupPlan
import com.reverie.paint.core.backup.ConflictResolution
import com.reverie.paint.core.backup.LocalBackupEngine
import com.reverie.paint.core.backup.RestoreOptions
import com.reverie.paint.core.backup.RestoreOutcome
import com.reverie.paint.core.brushstore.BrushIdentity
import com.reverie.paint.core.brushstore.BrushOverrideStore
import com.reverie.paint.core.brushstore.BrushStoreBootstrap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class LocalBackupStatus {
    IDLE,
    EXPORTING,
    EXPORT_SUCCESS,
    EXPORT_FAILED,
    INSPECTING,
    READY_TO_RESTORE,
    RESTORING,
    RESTORE_SUCCESS,
    RESTORE_FAILED,
}

internal class LocalBackupState {
    var plan by mutableStateOf(LocalBackupPlan())
    var updatingPlan by mutableStateOf(false)
    var status by mutableStateOf(LocalBackupStatus.IDLE)
    var currentItem by mutableStateOf("")
    var doneCount by mutableIntStateOf(0)
    var totalCount by mutableIntStateOf(0)
    var errorMessage by mutableStateOf<String?>(null)

    var showExportDialog by mutableStateOf(false)
    var showRestoreDialog by mutableStateOf(false)
    var showOutcomeDialog by mutableStateOf(false)

    var selectedExportCategories by mutableStateOf(BackupCategory.defaultExportSelection())
    var exportEstimates by mutableStateOf<Map<BackupCategory, LocalBackupEngine.CategoryEstimate>>(emptyMap())
    var isEstimating by mutableStateOf(false)

    var pendingRestoreUri by mutableStateOf<Uri?>(null)
    var inspectionResult by mutableStateOf<BackupInspectionResult?>(null)
    var selectedRestoreCategories by mutableStateOf(emptySet<BackupCategory>())

    var projectConflictResolution by mutableStateOf(ConflictResolution.KEEP_BOTH_COPY)
    var brushConflictResolution by mutableStateOf(ConflictResolution.SKIP_EXISTING)

    var lastRestoreOutcome by mutableStateOf<RestoreOutcome?>(null)
}

internal fun PaintViewModel.observeLocalBackupPlan(): () -> Unit {
    val settings = LocalBackupDirectory.preferences(appContext)
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        localBackupState.plan = LocalBackupDirectory.read(appContext)
    }
    settings.registerOnSharedPreferenceChangeListener(listener)
    localBackupState.plan = LocalBackupDirectory.read(appContext)
    return { settings.unregisterOnSharedPreferenceChangeListener(listener) }
}

private fun PaintViewModel.updateLocalBackupPlan(change: () -> Unit) {
    if (localBackupState.updatingPlan) return
    localBackupState.updatingPlan = true
    viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { LocalBackupDirectory.operation.withLock { change() } }
        } catch (_: Exception) {
            showActionToast(R.string.backup_plan_error, R.drawable.ic_alert_triangle)
        } finally {
            localBackupState.plan = LocalBackupDirectory.read(appContext)
            localBackupState.updatingPlan = false
        }
    }
}

internal fun PaintViewModel.chooseBackupDirectory(tree: Uri?) = updateLocalBackupPlan {
    LocalBackupDirectory.choose(appContext, tree)
}

internal fun PaintViewModel.setLocalBackupFrequency(frequency: BackupFrequency) = updateLocalBackupPlan {
    LocalBackupDirectory.setFrequency(appContext, frequency)
}

internal fun PaintViewModel.openExportBackupDialog() {
    localBackupState.selectedExportCategories = BackupCategory.defaultExportSelection()
    localBackupState.errorMessage = null
    localBackupState.status = LocalBackupStatus.IDLE
    localBackupState.showExportDialog = true
    refreshExportEstimates()
}

internal fun PaintViewModel.refreshExportEstimates() {
    if (!isAppContextReady()) return
    localBackupState.isEstimating = true
    viewModelScope.launch(Dispatchers.IO) {
        val map = runCatching {
            BackupCategory.values().associateWith { LocalBackupEngine.estimateCategory(appContext, it) }
        }.getOrDefault(emptyMap())
        withContext(Dispatchers.Main) {
            localBackupState.exportEstimates = map
            localBackupState.isEstimating = false
        }
    }
}

internal fun PaintViewModel.closeExportBackupDialog() {
    localBackupState.showExportDialog = false
}

internal fun PaintViewModel.closeRestoreBackupDialog() {
    localBackupState.showRestoreDialog = false
    localBackupState.pendingRestoreUri = null
    localBackupState.inspectionResult = null
}

internal fun PaintViewModel.closeBackupOutcomeDialog() {
    localBackupState.showOutcomeDialog = false
}

internal fun PaintViewModel.executeExportBackup(uri: Uri? = null) {
    if (!isAppContextReady()) return
    val categories = localBackupState.selectedExportCategories
    if (categories.isEmpty()) return

    localBackupState.status = LocalBackupStatus.EXPORTING
    localBackupState.doneCount = 0
    localBackupState.totalCount = 0
    localBackupState.currentItem = ""
    localBackupState.errorMessage = null

    viewModelScope.launch(Dispatchers.IO) {
        try {
            LocalBackupDirectory.operation.withLock {
                LocalBackupDirectory.export(appContext, categories, destination = uri) { done, total, label ->
                    localBackupState.doneCount = done
                    localBackupState.totalCount = total
                    localBackupState.currentItem = label
                }
            }

            withContext(Dispatchers.Main) {
                localBackupState.status = LocalBackupStatus.EXPORT_SUCCESS
                localBackupState.showExportDialog = false
                showActionToast(R.string.backup_export_success_toast, R.drawable.ic_cloud)
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                localBackupState.status = LocalBackupStatus.EXPORT_FAILED
                localBackupState.errorMessage = e.message ?: e.javaClass.simpleName
                showActionToast(R.string.backup_export_failed_toast, R.drawable.ic_cloud)
            }
        }
    }
}

internal fun PaintViewModel.startInspectBackup(uri: Uri) {
    if (!isAppContextReady()) return
    localBackupState.status = LocalBackupStatus.INSPECTING
    localBackupState.doneCount = 0
    localBackupState.totalCount = 0
    localBackupState.currentItem = ""
    localBackupState.errorMessage = null
    localBackupState.pendingRestoreUri = uri

    viewModelScope.launch(Dispatchers.IO) {
        try {
            val inStream = appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException(getString(R.string.backup_error_read_file))

            val result = inStream.use { stream ->
                LocalBackupEngine.inspectBackup(appContext, stream)
            }

            withContext(Dispatchers.Main) {
                localBackupState.inspectionResult = result
                val availableCategories = result.manifest.categories
                    .mapNotNull { BackupCategory.fromIdOrNull(it) }
                    .toSet()
                localBackupState.selectedRestoreCategories = availableCategories
                localBackupState.projectConflictResolution = ConflictResolution.KEEP_BOTH_COPY
                localBackupState.brushConflictResolution = ConflictResolution.SKIP_EXISTING
                localBackupState.status = LocalBackupStatus.READY_TO_RESTORE
                localBackupState.showRestoreDialog = true
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                localBackupState.status = LocalBackupStatus.RESTORE_FAILED
                localBackupState.errorMessage = e.message ?: e.javaClass.simpleName
                showActionToast(R.string.backup_inspect_failed_toast, R.drawable.ic_cloud)
            }
        }
    }
}

internal fun PaintViewModel.executeRestoreBackup() {
    val uri = localBackupState.pendingRestoreUri ?: return
    val selected = localBackupState.selectedRestoreCategories
    if (selected.isEmpty()) return
    if (!isAppContextReady()) return

    localBackupState.status = LocalBackupStatus.RESTORING
    localBackupState.doneCount = 0
    localBackupState.totalCount = 0
    localBackupState.currentItem = ""
    localBackupState.errorMessage = null

    val options = RestoreOptions(
        selectedCategories = selected,
        projectConflictResolution = localBackupState.projectConflictResolution,
        brushConflictResolution = localBackupState.brushConflictResolution,
    )

    viewModelScope.launch(Dispatchers.IO) {
        LocalBackupDirectory.operation.lock()
        try {
            if (selected.contains(BackupCategory.BRUSHES)) {
                BrushStoreBootstrap.beginReconcilePending(appContext.filesDir)
            }
            val inStream = appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException(getString(R.string.backup_error_read_file))

            val outcome = inStream.use { stream ->
                LocalBackupEngine.restoreBackup(
                    context = appContext,
                    inputStream = stream,
                    options = options,
                    onProgress = { done, total, label ->
                        localBackupState.doneCount = done
                        localBackupState.totalCount = total
                        localBackupState.currentItem = label
                    },
                )
            }

            val storeRoot = BrushStoreBootstrap.storeRoot(appContext.filesDir)
            if (outcome.restoredBrushIdentities > 0) {
                BrushIdentity.open(storeRoot)
            }
            if (outcome.restoredBrushOverrides > 0) {
                BrushOverrideStore.open(storeRoot)
            }
            if (BrushStoreBootstrap.hasReconcilePending(appContext.filesDir)) {
                BrushStoreBootstrap.reconcileDisk(appContext.filesDir)
            }

            withContext(Dispatchers.Main) {
                localBackupState.status = if (outcome.errors.isEmpty()) {
                    LocalBackupStatus.RESTORE_SUCCESS
                } else {
                    LocalBackupStatus.RESTORE_FAILED
                }
                localBackupState.lastRestoreOutcome = outcome
                localBackupState.showRestoreDialog = false
                localBackupState.showOutcomeDialog = true

                // 热刷新系统状态
                if (outcome.restoredPreferences || outcome.restoredShortcuts || outcome.restoredCustomIcons > 0) {
                    syncSettingsFromPrefs()
                }
                if (outcome.restoredCustomBg || outcome.restoredPreferences) {
                    homeCustomBgVersion = System.currentTimeMillis()
                }
                if (outcome.restoredShortcuts) {
                    loadShortcuts()
                }
                if (outcome.restoredPalettes) {
                    reloadPalettesFromPrefs()
                }
                if (outcome.restoredProjects > 0 || outcome.restoredAutosaves > 0 || outcome.restoredAutosaveHistory > 0) {
                    refreshProjects()
                }
                if (outcome.restoredBrushes > 0 || outcome.restoredBrushIdentities > 0 ||
                    outcome.restoredBrushGroups || outcome.restoredBrushOverrides > 0 ||
                    outcome.restoredBrushThumbs > 0 || outcome.restoredPreferences
                ) {
                    loadBrushPresets(force = true)
                }
                if (outcome.restoredCreationStats) {
                    runCatching { appContext.appServices?.refreshCreationStatsWidget() }
                }

                showActionToast(
                    if (outcome.errors.isEmpty()) R.string.backup_restore_success_toast else R.string.backup_restore_partial_toast,
                    R.drawable.ic_cloud,
                )
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                localBackupState.status = LocalBackupStatus.RESTORE_FAILED
                localBackupState.errorMessage = e.message ?: e.javaClass.simpleName
                showActionToast(R.string.backup_restore_failed_toast, R.drawable.ic_cloud)
            }
        } finally {
            LocalBackupDirectory.operation.unlock()
        }
    }
}
