// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.backup

enum class BackupFrequency(val days: Int) {
    OFF(0), DAILY(1), WEEKLY(7);

    companion object {
        fun fromDays(days: Int) = entries.firstOrNull { it.days == days } ?: OFF
    }
}

data class LocalBackupPlan(
    val tree: String = "",
    val label: String = "",
    val frequency: BackupFrequency = BackupFrequency.OFF,
    val lastSuccess: Long = 0L,
    val failed: Boolean = false,
) {
    // Changing the destination requires a fresh opt-in to background writes.
    fun withDirectory(uri: String, name: String): LocalBackupPlan =
        if (uri == tree) copy(label = name, failed = false) else LocalBackupPlan(uri, name)
}

enum class SettingsTransfer { TWO_WAY, UPLOAD, RESTORE }
