// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.BackupFrequency
import com.reverie.paint.model.backup.SettingsBackup
import java.nio.file.Files
import kotlin.test.*

class DesktopLocalBackupsTest {
    private val root = Files.createTempDirectory("backup-plan").toFile()
    private val folder = root.resolve("备份").apply { mkdirs() }
    private val store = DesktopBackupPlanStore(root.resolve("prefs"))
    private val now = 1_700_000_000_000L
    private val data = SettingsBackup(settings = mapOf("themeMode" to "DARK"))

    @AfterTest fun cleanup() { root.deleteRecursively() }

    @Test fun changingTheDestinationRequiresNewConsentAndThePlanIsDeviceLocal() {
        val off = store.load()
        assertFalse(off.isDue(now))
        assertFails { off.frequency(BackupFrequency.DAILY, now) }
        val daily = off.choose(folder).frequency(BackupFrequency.DAILY, now)
        assertEquals(now + 86_400_000L, daily.due)
        assertEquals(daily, store.save(daily))
        val restored = DesktopBackupPlanStore(root.resolve("prefs")).load()
        assertEquals(daily, restored)
        assertEquals(daily, restored.choose(folder))
        assertEquals(BackupFrequency.OFF, restored.choose(root).plan.frequency)
        assertEquals(off, restored.choose(null))
        assertFalse(restored.frequency(BackupFrequency.OFF, now).isDue(Long.MAX_VALUE))
    }

    @Test fun manualBackupKeepsTheScheduleOffAndRespectsSelectedCategories() {
        val manual = store.load().choose(folder)
        manual.export(now, data, setOf(BackupCategory.PALETTES), automatic = false)
        val file = folder.listFiles()!!.single()
        assertTrue(file.name.startsWith("ReveriePaint_Backup_"))
        assertTrue(SettingsBackup.read(file).settings.isEmpty())
        assertEquals(BackupFrequency.OFF, manual.plan.frequency)
        assertFails { manual.export(now, data, SettingsBackup.supported, automatic = false) }
        assertTrue(SettingsBackup.read(file).settings.isEmpty())
    }

    @Test fun missedScheduleCatchesUpOnceAndConflictsNeverOverwriteAnArchive() {
        val weekly = store.load().choose(folder).frequency(BackupFrequency.WEEKLY, now)
        val due = now + 7 * 86_400_000L
        assertEquals(due, weekly.due)
        assertEquals(weekly, weekly.runIfDue(due - 1, data))
        assertTrue(folder.listFiles().orEmpty().isEmpty())
        val completed = weekly.runIfDue(due + 1, data)
        assertFalse(completed.plan.failed)
        assertEquals(due + 1, completed.plan.lastSuccess)
        val archive = folder.listFiles()!!.single()
        assertEquals("revpbak", archive.extension)
        assertEquals("DARK", SettingsBackup.read(archive).settings["themeMode"])
        assertEquals(completed, completed.runIfDue(due + 2, data))
        val before = archive.readBytes()
        assertTrue(weekly.runIfDue(due + 1, SettingsBackup()).plan.failed)
        assertContentEquals(before, archive.readBytes())
        assertEquals(1, folder.listFiles()!!.size)
        assertTrue(folder.deleteRecursively())
        assertTrue(completed.runIfDue(completed.due, data).plan.failed)
        assertFalse(folder.exists())
    }
}
