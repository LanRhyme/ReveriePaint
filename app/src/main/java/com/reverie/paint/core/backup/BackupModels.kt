/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.backup

typealias BackupCategory = com.reverie.paint.model.backup.BackupCategory
typealias BackupManifest = com.reverie.paint.model.backup.BackupManifest
typealias BackupFileEntry = com.reverie.paint.model.backup.BackupFileEntry

data class BackupInspectionResult(
    val manifest: BackupManifest,
    val existingProjectConflicts: List<String> = emptyList(),
    val existingBrushConflicts: List<String> = emptyList(),
)

enum class ConflictResolution {
    KEEP_BOTH_COPY,
    OVERWRITE,
    SKIP_EXISTING,
}

data class RestoreOptions(
    val selectedCategories: Set<BackupCategory>,
    val projectConflictResolution: ConflictResolution = ConflictResolution.KEEP_BOTH_COPY,
    val brushConflictResolution: ConflictResolution = ConflictResolution.SKIP_EXISTING,
    val verifyChecksums: Boolean = true,
)

data class RestoreOutcome(
    val restoredProjects: Int = 0,
    val restoredAutosaves: Int = 0,
    val restoredAutosaveHistory: Int = 0,
    val restoredBrushes: Int = 0,
    val restoredBrushThumbs: Int = 0,
    val restoredBrushOverrides: Int = 0,
    val restoredPalettes: Boolean = false,
    val restoredPreferences: Boolean = false,
    val restoredShortcuts: Boolean = false,
    val restoredReferences: Int = 0,
    val restoredFonts: Int = 0,
    val restored3dModels: Int = 0,
    val restoredTimelapseFrames: Int = 0,
    val restoredCustomBg: Boolean = false,
    val restoredCustomIcons: Int = 0,
    val restoredCreationStats: Boolean = false,
    /** 并入本机 identity.json 的导入笔刷条目数（跨设备恢复后常用/分组靠它对上 id） */
    val restoredBrushIdentities: Int = 0,
    /** 因名字撞了本机另一支笔、或恢复后磁盘上没有对应预设文件而没并入的条目数 */
    val skippedBrushIdentities: Int = 0,
    /** brush_groups（分组/排序/工具槽）已并入 */
    val restoredBrushGroups: Boolean = false,
    val skippedProjects: Int = 0,
    val skippedBrushes: Int = 0,
    val copiedProjects: Int = 0,
    val copiedBrushes: Int = 0,
    val checksumMismatches: Int = 0,
    val errors: List<String> = emptyList(),
)
