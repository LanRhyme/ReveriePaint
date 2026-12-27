// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.core.backup.LocalBackupEngine
import com.reverie.paint.core.backup.RestoreOptions
import com.reverie.paint.model.backup.SettingsBackup
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedBackupArchiveTest {
    @Test fun `desktop settings read Android archives and restore through the Android engine`() {
        val dir = Files.createTempDirectory("portable-backup").toFile()
        try {
            val file = dir.resolve("settings.revpbak")
            val values = mapOf(
                "autoSaveEnabled" to false, "themeMode" to "SYSTEM", "canvas_grid_size_dp" to 32,
                "speedPressureInfluence" to .5f, "shortcut_bindings" to "save_document\tCtrl+F7",
                "userPalettes" to "[]", "recentColors" to "#AABBCC", "sync_password_enc" to "secret",
            )
            file.outputStream().use { LocalBackupEngine.createBackup(dir, values, SettingsBackup.supported, it) }
            val parsed = SettingsBackup.read(file)
            assertEquals("SYSTEM", parsed.settings["themeMode"])
            assertEquals(false, parsed.settings["autoSaveEnabled"])
            assertEquals(32, parsed.settings["canvas_grid_size_dp"])
            assertEquals(.5f, parsed.shortcuts["speedPressureInfluence"])
            assertFalse(parsed.settings.containsKey("sync_password_enc"))
            assertEquals("#AABBCC", parsed.recent)

            file.outputStream().use { parsed.write(it, SettingsBackup.supported) }
            var called = false
            file.inputStream().use { input ->
                LocalBackupEngine.restoreBackup(dir, { settings, palettes, shortcuts ->
                    val decoded = LocalBackupEngine.decodePreferences(requireNotNull(settings)) { null }
                    assertEquals(parsed.settings, decoded)
                    assertEquals("[]", JSONObject(requireNotNull(palettes)).getString("userPalettes"))
                    val keys = JSONObject(requireNotNull(shortcuts))
                    assertEquals(values["shortcut_bindings"], keys.getString("shortcut_bindings"))
                    called = true
                }, input, RestoreOptions(SettingsBackup.supported))
            }
            assertTrue(called)
        } finally {
            dir.deleteRecursively()
        }
    }
}
