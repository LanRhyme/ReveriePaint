// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.BackupFrequency
import com.reverie.paint.model.backup.LocalBackupPlan
import com.reverie.paint.model.backup.SettingsBackup
import com.reverie.paint.studio.home.SettingsScheduleActions
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.backup_plan_error
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Properties
import javax.swing.JFileChooser
import kotlinx.coroutines.*

internal data class DesktopBackupSchedule(
    val plan: LocalBackupPlan = LocalBackupPlan(), val due: Long = 0L,
) {
    fun isDue(now: Long) = plan.tree.isNotEmpty() && plan.frequency != BackupFrequency.OFF && due in 1L..now

    fun choose(folder: File?): DesktopBackupSchedule {
        if (folder == null) return DesktopBackupSchedule()
        val path = folder.toPath().toRealPath()
        require(Files.isDirectory(path, NOFOLLOW_LINKS) && Files.isWritable(path))
        val next = plan.withDirectory(path.toString(), path.toString())
        return DesktopBackupSchedule(next, if (next.frequency == BackupFrequency.OFF) 0 else due)
    }

    fun frequency(value: BackupFrequency, now: Long): DesktopBackupSchedule {
        if (value == plan.frequency) return this
        if (value != BackupFrequency.OFF) folder()
        val next = if (value == BackupFrequency.OFF) 0L else now + value.days * DAY
        return DesktopBackupSchedule(plan.copy(frequency = value, failed = false), next)
    }

    private fun folder(): File {
        val target = File(plan.tree)
        val path = target.toPath()
        require(target.isAbsolute && Files.isDirectory(path, NOFOLLOW_LINKS))
        require(path.toRealPath() == path && Files.isWritable(path))
        return target
    }

    /** Publish only complete archives, never replace a previous backup or create a missing destination. */
    fun export(now: Long, data: SettingsBackup, categories: Set<BackupCategory>, automatic: Boolean) {
        val directory = folder().toPath()
        val stamp = STAMP.format(Instant.ofEpochMilli(now))
        val prefix = if (automatic) "ReveriePaint_Auto_" else "ReveriePaint_Backup_"
        val target = directory.resolve("$prefix$stamp.revpbak")
        val temp = Files.createTempFile(directory, ".reverie-", ".tmp")
        try {
            Files.newOutputStream(temp, NOFOLLOW_LINKS).buffered().use { data.write(it, categories) }
            Files.move(temp, target)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun runIfDue(now: Long, data: SettingsBackup): DesktopBackupSchedule {
        if (!isDue(now)) return this
        return try {
            export(now, data, SettingsBackup.supported, automatic = true)
            DesktopBackupSchedule(plan.copy(lastSuccess = now, failed = false), now + plan.frequency.days * DAY)
        } catch (_: Exception) {
            DesktopBackupSchedule(plan.copy(failed = true), now + DAY / 24)
        }
    }

    private companion object {
        const val DAY = 86_400_000L
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT)
            .withZone(ZoneId.systemDefault())
    }
}

/** Scheduling is a device-local grant. These properties are never exported to archives or WebDAV. */
internal class DesktopBackupPlanStore(private val directory: File) {
    private val file = directory.resolve("local-backup.properties")

    fun load(): DesktopBackupSchedule {
        if (!file.exists()) return DesktopBackupSchedule()
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() in 1..65536)
        val values = Properties()
        Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { values.load(it) }
        val path = values.getProperty("directory").orEmpty()
        if (!File(path).isAbsolute) return DesktopBackupSchedule()
        val days = values.getProperty("interval_days")?.toIntOrNull() ?: 0
        val due = values.getProperty("next_backup")?.toLongOrNull() ?: 0L
        val plan = LocalBackupPlan(
            path, path, BackupFrequency.fromDays(if (due > 0) days else 0),
            values.getProperty("last_success")?.toLongOrNull() ?: 0L, values.getProperty("last_failed").toBoolean(),
        )
        return DesktopBackupSchedule(plan, due)
    }

    fun save(schedule: DesktopBackupSchedule): DesktopBackupSchedule {
        val plan = schedule.plan
        val values = Properties().apply {
            setProperty("directory", plan.tree)
            setProperty("interval_days", plan.frequency.days.toString())
            setProperty("next_backup", schedule.due.toString())
            setProperty("last_success", plan.lastSuccess.toString())
            setProperty("last_failed", plan.failed.toString())
        }
        Files.createDirectories(directory.toPath())
        atomicWrite(file) { values.writeSettings(it) }
        return schedule
    }
}

internal class DesktopLocalBackups(private val controller: DesktopController, private val scope: CoroutineScope) {
    private val store = controller.prefs.backupPlanStore
    private var schedule by mutableStateOf(DesktopBackupSchedule())
    private var updating by mutableStateOf(true)

    private fun update(change: (DesktopBackupSchedule) -> DesktopBackupSchedule) {
        if (updating) return
        updating = true
        val previous = schedule
        scope.launch {
            try {
                schedule = withContext(Dispatchers.IO) { store.save(change(previous)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                controller.session.error = SessionError(Res.string.backup_plan_error)
            } finally {
                updating = false
            }
        }
    }

    val actions = SettingsScheduleActions(
        plan = { schedule.plan }, updating = { updating },
        choose = { title ->
            controller.chooseFile({
                val folder = schedule.plan.tree.takeIf(String::isNotBlank)?.let(::File)
                val picker = JFileChooser(folder ?: controller.prefs.directory).apply {
                    dialogTitle = title
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    isMultiSelectionEnabled = false
                }
                val approved = picker.showOpenDialog(controller.owner) == JFileChooser.APPROVE_OPTION
                if (approved) picker.selectedFile else null
            }, updateDirectory = false) { folder -> update { it.choose(folder) } }
        },
        export = { categories, done ->
            val current = schedule
            val data = controller.captureBackup()
            controller.transferAsset({
                current.export(System.currentTimeMillis(), data, categories, automatic = false)
            }) { done() }
        },
        clear = { update { it.choose(null) } },
        setFrequency = { frequency -> update { it.frequency(frequency, System.currentTimeMillis()) } },
    )

    /** Started once by the application, including when the settings page is closed. */
    suspend fun run() {
        try {
            schedule = withContext(Dispatchers.IO) { store.load() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            controller.session.error = SessionError(Res.string.backup_plan_error)
        } finally {
            updating = false
        }
        while (currentCoroutineContext().isActive) {
            val now = System.currentTimeMillis()
            if (!updating && schedule.isDue(now) && !controller.state.busy && !controller.session.drawing) {
                val current = schedule
                updating = true
                try {
                    val data = controller.captureBackup()
                    schedule = withContext(Dispatchers.IO) { current.runIfDue(now, data).also(store::save) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Stop retrying every minute if even the schedule itself could not be persisted.
                    schedule = DesktopBackupSchedule(current.plan.copy(frequency = BackupFrequency.OFF, failed = true))
                } finally {
                    updating = false
                }
            }
            delay(60_000L)
        }
    }
}
