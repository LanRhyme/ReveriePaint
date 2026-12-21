/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.backup.BackupFrequency
import com.reverie.paint.core.backup.LocalBackupDirectory
import com.reverie.paint.core.backup.LocalBackupEngine
import com.reverie.paint.core.backup.LocalBackupPlan
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Date
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LocalBackupPlanTest {
    @Test
    fun `renewing permission keeps the schedule but changing or clearing the directory resets it`() {
        val active = LocalBackupPlan("tree1", "First", BackupFrequency.WEEKLY, lastSuccess = 42L, failed = true)
        assertEquals(active.copy(label = "Renamed", failed = false), active.withDirectory("tree1", "Renamed"))
        assertEquals(LocalBackupPlan("tree2", "Second"), active.withDirectory("tree2", "Second"))
        assertEquals(LocalBackupPlan(), active.withDirectory("", ""))
    }

    @Test
    fun `schedules are opt in and unknown values do not enable them`() {
        assertEquals(BackupFrequency.OFF, BackupFrequency.fromDays(0))
        assertEquals(BackupFrequency.OFF, BackupFrequency.fromDays(-1))
        assertEquals(BackupFrequency.DAILY, BackupFrequency.fromDays(1))
        assertEquals(BackupFrequency.WEEKLY, BackupFrequency.fromDays(7))
        assertFalse(BackupCategory.TIMELAPSE in BackupCategory.defaultExportSelection())
    }

    @Test
    fun `manual and periodic archives have distinct names even at the same time`() {
        val time = Date(0)
        val manual = LocalBackupDirectory.fileName(false, time)
        val automatic = LocalBackupDirectory.fileName(true, time)
        assertTrue(manual.endsWith(".revpbak") && automatic.endsWith(".revpbak"))
        assertTrue(manual != automatic)
        assertTrue(automatic != LocalBackupDirectory.fileName(true, Date(1)))
    }

    @Test
    fun `local and cloud restore cannot change the active destination or its history`() {
        val privateKeys = listOf("sync_server_url", "sync_username", "sync_remote_folder", "sync_legacy_manifest_owner")
        val prefs = privateKeys.associateWith { "private" } + ("theme" to "light")
        for (cloud in listOf(false, true)) {
            val snapshot = LocalBackupEngine.encodePreferencesSnapshot(prefs, cloud)
            assertFalse(snapshot.contains("private"))
            val old = JSONObject(snapshot)
            privateKeys.forEach { old.put(it, JSONObject().put("t", "str").put("v", "foreign")) }
            val restored = LocalBackupEngine.decodePreferences(old.toString(), cloud) { null }
            assertEquals(mapOf("theme" to "light"), restored)
        }
    }

    @Test
    fun `a save during export cannot produce a successful archive with stale checksums`() {
        val root = Files.createTempDirectory("concurrent-save").toFile()
        try {
            val projects = root.resolve("projects")
            check(projects.mkdir())
            val file = projects.resolve("a.revp")
            file.writeText("before")
            try {
                LocalBackupEngine.createBackup(
                    root, emptyMap<String, Any>(), setOf(BackupCategory.PROJECTS), ByteArrayOutputStream(),
                    onProgress = { done, _, _ -> if (done == 1) file.writeText("after!") },
                )
                fail("Export accepted stale contents")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty().contains(file.name))
            }
            assertEquals("after!", file.readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
