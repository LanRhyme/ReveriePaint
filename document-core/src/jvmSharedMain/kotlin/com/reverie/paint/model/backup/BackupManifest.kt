/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model.backup

data class BackupFileEntry(
    val relativePath: String,
    val size: Long,
    val sha256: String = "",
)

data class BackupManifest(
    val version: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val appVersion: String = "",
    val categories: List<String> = emptyList(),
    val projects: List<BackupFileEntry> = emptyList(),
    val autosaves: List<BackupFileEntry> = emptyList(),
    val brushPresets: List<String> = emptyList(),
    val brushTips: List<String> = emptyList(),
    val brushPatterns: List<String> = emptyList(),
    val palettesCount: Int = 0,
    val shortcutsCount: Int = 0,
    val brushThumbsCount: Int = 0,
    val autosaveHistoryCount: Int = 0,
    val referencesCount: Int = 0,
    val fontsCount: Int = 0,
    val models3dCount: Int = 0,
    val timelapseFramesCount: Int = 0,
    val totalFilesBytes: Long = 0L,
    val fileChecksums: Map<String, String> = emptyMap(),
)
