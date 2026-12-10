/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.core.backup.BackupDataMerge
import com.reverie.paint.core.backup.BrushBackupMerge
import com.reverie.paint.core.backup.LocalBackupEngine
import com.reverie.paint.model.BackupPreferenceKeys
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupDataMergeTest {

    @Test
    fun `formatByteSize formats B KB MB GB cleanly`() {
        assertEquals("0 B", BackupDataMerge.formatByteSize(0L))
        assertEquals("512 B", BackupDataMerge.formatByteSize(512L))
        assertEquals("2 KB", BackupDataMerge.formatByteSize(2048L))
        assertEquals("1.5 MB", BackupDataMerge.formatByteSize((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.00 GB", BackupDataMerge.formatByteSize(2L * 1024 * 1024 * 1024))
    }

    @Test
    fun `mergePalettesJson merges by id with local precedence unless overwrite`() {
        val local = JSONArray()
            .put(JSONObject().put("id", "p1").put("name", "LocalP1"))
            .toString()
        val incoming = JSONArray()
            .put(JSONObject().put("id", "p1").put("name", "RemoteP1"))
            .put(JSONObject().put("id", "p2").put("name", "RemoteP2"))
            .toString()

        val merged = JSONArray(BackupDataMerge.mergePalettesJson(local, incoming, overwriteExisting = false))
        assertEquals(2, merged.length())
        assertEquals("LocalP1", merged.getJSONObject(0).getString("name"))
        assertEquals("p2", merged.getJSONObject(1).getString("id"))

        val overwritten = JSONArray(BackupDataMerge.mergePalettesJson(local, incoming, overwriteExisting = true))
        assertEquals(2, overwritten.length())
        assertEquals("RemoteP1", overwritten.getJSONObject(0).getString("name"))
    }

    @Test
    fun `mergeCustomCanvasPresetsJson deduplicates by id`() {
        val local = JSONArray().put(JSONObject().put("id", "c1").put("name", "PrintA4")).toString()
        val incoming = JSONArray()
            .put(JSONObject().put("id", "c1").put("name", "OtherName"))
            .put(JSONObject().put("id", "c2").put("name", "Poster"))
            .toString()

        val merged = JSONArray(BackupDataMerge.mergeCustomCanvasPresetsJson(local, incoming))
        assertEquals(2, merged.length())
        assertEquals("PrintA4", merged.getJSONObject(0).getString("name"))
        assertEquals("Poster", merged.getJSONObject(1).getString("name"))
    }

    @Test
    fun `mergeCustomFontsJson remaps font paths to target customFontsDir and drops missing files`() {
        val fontsDir = Files.createTempDirectory("fonts-merge").toFile()
        try {
            File(fontsDir, "local.ttf").writeText("local")
            File(fontsDir, "shared.otf").writeText("shared")

            val local = JSONArray()
                .put(JSONObject().put("id", "f_local").put("path", "/old/device/a/custom_fonts/local.ttf"))
                .put(JSONObject().put("id", "f_gone").put("path", "/old/device/a/custom_fonts/deleted.ttf"))
                .toString()
            val incoming = JSONArray()
                .put(JSONObject().put("id", "f_local").put("path", "/other/device/b/custom_fonts/local.ttf"))
                .put(JSONObject().put("id", "f_shared").put("path", "/other/device/b/custom_fonts/shared.otf"))
                .put(JSONObject().put("id", "f_missing").put("path", "/other/device/b/custom_fonts/missing.ttf"))
                .toString()

            val merged = JSONArray(BackupDataMerge.mergeCustomFontsJson(local, incoming, fontsDir))
            assertEquals(2, merged.length())
            assertEquals("f_local", merged.getJSONObject(0).getString("id"))
            assertEquals(File(fontsDir, "local.ttf").absolutePath, merged.getJSONObject(0).getString("path"))
            assertEquals("f_shared", merged.getJSONObject(1).getString("id"))
            assertEquals(File(fontsDir, "shared.otf").absolutePath, merged.getJSONObject(1).getString("path"))
        } finally {
            fontsDir.deleteRecursively()
        }
    }

    @Test
    fun `encodeReferenceMetadata and mergeReferenceMetadata remap relative project paths`() {
        val srcProjects = Files.createTempDirectory("ref-src-proj").toFile()
        val dstProjects = Files.createTempDirectory("ref-dst-proj").toFile()
        try {
            val encoded = BackupDataMerge.encodeReferenceMetadata(
                indexMap = mapOf(
                    File(srcProjects, "sketch/hero.revp").absolutePath to "prof1",
                    "/outside/other.revp" to "prof_outside",
                ),
                refPrefsProvider = { id ->
                    if (id == "prof1") mapOf("opacity" to 0.75f, "locked" to true, "label" to "HeroRef")
                    else emptyMap<String, Any>()
                },
                projectsDir = srcProjects,
            )
            assertNotNull(encoded)
            assertFalse(encoded!!.contains("prof_outside"))

            val existing = mapOf(
                File(dstProjects, "sketch/existing.revp").absolutePath to "prof_existing",
            )
            val result = BackupDataMerge.mergeReferenceMetadata(
                existingIndexMap = existing,
                incomingJson = encoded,
                projectsDir = dstProjects,
                overwriteExisting = false,
            )
            val expectedKey = File(dstProjects, "sketch/hero.revp").absolutePath
            assertEquals("prof1", result.projectBindings[expectedKey])
            val restoredPrefs = result.profilePrefs["prof1"]!!
            assertEquals(0.75f, (restoredPrefs["opacity"] as Float), 0.001f)
            assertEquals(true, restoredPrefs["locked"])
            assertEquals("HeroRef", restoredPrefs["label"])

            // Existing binding is skipped when overwriteExisting = false
            val collision = BackupDataMerge.mergeReferenceMetadata(
                existingIndexMap = mapOf(expectedKey to "prof_local"),
                incomingJson = encoded,
                projectsDir = dstProjects,
                overwriteExisting = false,
            )
            assertTrue(collision.projectBindings.isEmpty())
        } finally {
            srcProjects.deleteRecursively()
            dstProjects.deleteRecursively()
        }
    }

    @Test
    fun `mergeCreationStatsJson takes per-day and per-brush maxima`() {
        val local = JSONObject()
            .put("backfilled", false)
            .put(
                "daily",
                JSONObject().put(
                    "2026-12-01",
                    JSONObject().put("strokes", 100).put("durationSeconds", 300L).put("canvasesCreated", 1),
                ),
            )
            .put("brushUsage", JSONObject().put("Ink Pen", 50).put("Pencil", 10))
            .toString()

        val incoming = JSONObject()
            .put("backfilled", true)
            .put(
                "daily",
                JSONObject()
                    .put(
                        "2026-12-01",
                        JSONObject().put("strokes", 80).put("durationSeconds", 500L).put("canvasesCreated", 2),
                    )
                    .put(
                        "2026-12-02",
                        JSONObject().put("strokes", 40).put("durationSeconds", 120L).put("canvasesCreated", 1),
                    ),
            )
            .put("brushUsage", JSONObject().put("Ink Pen", 30).put("Airbrush", 25))
            .toString()

        val merged = JSONObject(BackupDataMerge.mergeCreationStatsJson(local, incoming))
        assertTrue(merged.getBoolean("backfilled"))
        val dec1 = merged.getJSONObject("daily").getJSONObject("2026-12-01")
        assertEquals(100, dec1.getInt("strokes"))
        assertEquals(500L, dec1.getLong("durationSeconds"))
        assertEquals(2, dec1.getInt("canvasesCreated"))
        assertEquals(40, merged.getJSONObject("daily").getJSONObject("2026-12-02").getInt("strokes"))
        val usage = merged.getJSONObject("brushUsage")
        assertEquals(50, usage.getInt("Ink Pen"))
        assertEquals(10, usage.getInt("Pencil"))
        assertEquals(25, usage.getInt("Airbrush"))
    }

    @Test
    fun `mergeOverridesJson preserves local overrides unless overwriteExisting`() {
        val local = JSONObject()
            .put("schema", 3)
            .put("presets", JSONObject().put("b1", JSONObject().put("controls", JSONObject().put("size", 12.0))))
            .toString()
        val incoming = JSONObject()
            .put("schema", 3)
            .put(
                "presets",
                JSONObject()
                    .put("b1", JSONObject().put("controls", JSONObject().put("size", 99.0)))
                    .put("b2", JSONObject().put("controls", JSONObject().put("size", 24.0))),
            )
            .toString()

        val (mergedRaw, applied) = BrushBackupMerge.mergeOverridesJson(local, incoming, overwriteExisting = false)
        assertEquals(1, applied)
        val mergedPresets = JSONObject(mergedRaw).getJSONObject("presets")
        assertEquals(12.0, mergedPresets.getJSONObject("b1").getJSONObject("controls").getDouble("size"), 0.001)
        assertEquals(24.0, mergedPresets.getJSONObject("b2").getJSONObject("controls").getDouble("size"), 0.001)

        val (overwrittenRaw, appliedOw) = BrushBackupMerge.mergeOverridesJson(local, incoming, overwriteExisting = true)
        assertEquals(2, appliedOw)
        val owPresets = JSONObject(overwrittenRaw).getJSONObject("presets")
        assertEquals(99.0, owPresets.getJSONObject("b1").getJSONObject("controls").getDouble("size"), 0.001)
    }

    @Test
    fun `spenAir keys belong to stylus category and calibration offsets are excluded for cloud sync`() {
        val spenKeys = listOf(
            "spenAirSwipeLeftAction",
            "spenAirSwipeRightAction",
            "spenAirSwipeUpAction",
            "spenAirSwipeDownAction",
            "spenAirCircleCwAction",
            "spenAirCircleCcwAction",
        )
        for (k in spenKeys) {
            assertTrue("Expected isStylus($k)", BackupPreferenceKeys.isStylus(k))
            assertTrue("Expected isShortcutOrStylus($k)", BackupPreferenceKeys.isShortcutOrStylus(k))
        }
        assertTrue(BackupPreferenceKeys.isDeviceLocalCalibration("stylusTipOffsetX"))
        assertTrue(BackupPreferenceKeys.isDeviceLocalCalibration("stylusTipOffsetY"))
        assertFalse(BackupPreferenceKeys.isDeviceLocalCalibration("pressureCurvePreset"))

        val prefs = mapOf(
            "spenAirSwipeLeftAction" to "undo",
            "stylusTipOffsetX" to 8,
            "stylusTipOffsetY" to -4,
            "themeName" to "Morandi",
        )
        val encodedCloudShortcuts = JSONObject(
            LocalBackupEngine.encodeShortcutsSnapshot(prefs, excludeDeviceCalibration = true),
        )
        assertTrue(encodedCloudShortcuts.has("spenAirSwipeLeftAction"))
        assertFalse(encodedCloudShortcuts.has("stylusTipOffsetX"))
        assertFalse(encodedCloudShortcuts.has("stylusTipOffsetY"))

        val encodedLocalShortcuts = JSONObject(
            LocalBackupEngine.encodeShortcutsSnapshot(prefs, excludeDeviceCalibration = false),
        )
        assertTrue(encodedLocalShortcuts.has("stylusTipOffsetX"))
        assertTrue(encodedLocalShortcuts.has("stylusTipOffsetY"))

        val encodedCloudSettings = JSONObject(
            LocalBackupEngine.encodePreferencesSnapshot(prefs, excludeDeviceCalibration = true),
        )
        assertTrue(encodedCloudSettings.has("themeName"))
        assertFalse(encodedCloudSettings.has("stylusTipOffsetX"))
        assertNull(encodedCloudSettings.optJSONObject("spenAirSwipeLeftAction"))
    }
}
