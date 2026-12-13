/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.core.backup.BackupCategory
import com.reverie.paint.core.backup.BrushBackupMerge
import com.reverie.paint.core.backup.ConflictResolution
import com.reverie.paint.core.backup.LocalBackupEngine
import com.reverie.paint.core.backup.RestoreOptions
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalBackupUpgradeTest {

    private fun testReplaceFile(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    @Test
    fun `defaultExportSelection excludes TIMELAPSE and includes all other categories`() {
        val defaults = BackupCategory.defaultExportSelection()
        assertFalse(BackupCategory.TIMELAPSE in defaults)
        for (cat in BackupCategory.values()) {
            if (cat != BackupCategory.TIMELAPSE) {
                assertTrue("Expected $cat in defaultExportSelection", cat in defaults)
            }
        }
    }

    @Test
    fun `backup and restore round-trips all newly added categories and reports progress total`() {
        val srcRoot = Files.createTempDirectory("upgrade-src").toFile()
        val dstRoot = Files.createTempDirectory("upgrade-dst").toFile()
        try {
            File(srcRoot, "projects/art.revp").apply { parentFile?.mkdirs(); writeText("art-bytes") }
            File(srcRoot, "autosave/a.autosave.revp").apply { parentFile?.mkdirs(); writeText("as-bytes") }
            File(srcRoot, "autosave_history/snap1.revp").apply { parentFile?.mkdirs(); writeText("snap1") }
            File(srcRoot, "autosave_history/snap1_thumb.png").apply { parentFile?.mkdirs(); writeText("thumb1") }
            File(srcRoot, "autosave_history/snapshots_meta.json").writeText(
                JSONArray().put(JSONObject().put("id", "s1").put("fileName", "snap1.revp").put("timestamp", 100L)).toString(),
            )

            File(srcRoot, "paintoppresets/my.kpp").apply { parentFile?.mkdirs(); writeText("preset-data") }
            BrushBackupMerge.overridesFile(srcRoot).apply {
                parentFile?.mkdirs()
                writeText(
                    JSONObject().put("schema", 3).put(
                        "presets",
                        JSONObject().put("imp:1", JSONObject().put("controls", JSONObject().put("size", 32.0))),
                    ).toString(),
                )
            }
            BrushBackupMerge.thumbsDir(srcRoot).apply { mkdirs() }.resolve("imp_1.png").writeText("brush-thumb")

            File(srcRoot, "custom_fonts/hand.ttf").apply { parentFile?.mkdirs(); writeText("font-bytes") }
            File(srcRoot, "3d_models/mannequin.glb").apply { parentFile?.mkdirs(); writeText("glb-bytes") }
            File(srcRoot, "project_references/ref1.png").apply { parentFile?.mkdirs(); writeText("ref-img") }
            File(srcRoot, "custom_bg/home_wallpaper.png").apply { parentFile?.mkdirs(); writeText("wallpaper") }
            File(srcRoot, "custom_tool_icons/brush.png").apply { parentFile?.mkdirs(); writeText("icon-png") }
            File(srcRoot, "creation_stats.json").writeText(
                JSONObject()
                    .put("backfilled", true)
                    .put("daily", JSONObject().put("2026-12-08", JSONObject().put("strokes", 42)))
                    .put("brushUsage", JSONObject().put("Ink", 12))
                    .toString(),
            )
            File(srcRoot, "timelapse/proj1/frame_001.png").apply { parentFile?.mkdirs(); writeText("frame1") }

            val extraIn = LocalBackupEngine.ExtraBackupInputs(
                fontsMetaJson = JSONArray().put(
                    JSONObject().put("id", "f1").put("path", "/src/custom_fonts/hand.ttf"),
                ).toString(),
                createIgnoreLargeCanvasWarning = true,
                customCanvasPresetsJson = JSONArray().put(JSONObject().put("id", "cp1").put("name", "Comic")).toString(),
                referenceMetadataJson = JSONObject().put("version", 1).put(
                    "entries",
                    JSONArray().put(JSONObject().put("rel", "art.revp").put("id", "refp1")),
                ).toString(),
            )

            val exportProgress = ArrayList<Pair<Int, Int>>()
            val out = ByteArrayOutputStream()
            LocalBackupEngine.createBackup(
                filesDir = srcRoot,
                prefsMap = mapOf("themeName" to "Morandi"),
                selectedCategories = BackupCategory.values().toSet(),
                outputStream = out,
                onProgress = { done, total, _ -> exportProgress.add(done to total) },
                extraInputs = extraIn,
            )
            assertTrue(exportProgress.isNotEmpty())
            assertTrue(exportProgress.last().second > 0)

            val inspection = LocalBackupEngine.inspectBackup(dstRoot, ByteArrayInputStream(out.toByteArray()))
            assertEquals(1, inspection.manifest.brushThumbsCount)
            assertEquals(1, inspection.manifest.autosaveHistoryCount)
            assertEquals(1, inspection.manifest.fontsCount)
            assertEquals(1, inspection.manifest.models3dCount)
            assertEquals(1, inspection.manifest.timelapseFramesCount)
            assertTrue(inspection.manifest.fileChecksums.isNotEmpty())

            var restoredExtra: LocalBackupEngine.ExtraRestorePayload? = null
            val restoreProgress = ArrayList<Pair<Int, Int>>()
            val outcome = LocalBackupEngine.restoreBackup(
                filesDir = dstRoot,
                prefApplier = { _, _, _ -> },
                inputStream = ByteArrayInputStream(out.toByteArray()),
                options = RestoreOptions(selectedCategories = BackupCategory.values().toSet()),
                onProgress = { done, total, _ -> restoreProgress.add(done to total) },
                extraApplier = { restoredExtra = it },
                replaceFile = ::testReplaceFile,
            )

            assertTrue(restoreProgress.any { (_, total) -> total > 0 })
            assertEquals(1, outcome.restoredProjects)
            assertEquals(1, outcome.restoredAutosaves)
            assertEquals(1, outcome.restoredAutosaveHistory)
            assertTrue(File(dstRoot, "autosave_history/snap1_thumb.png").exists())
            assertTrue(File(dstRoot, "autosave_history/snapshots_meta.json").readText().contains("s1"))
            assertEquals(1, outcome.restoredBrushes)
            assertEquals(1, outcome.restoredBrushThumbs)
            assertEquals(1, outcome.restoredBrushOverrides)
            assertEquals(1, outcome.restoredFonts)
            assertEquals(1, outcome.restored3dModels)
            assertEquals(1, outcome.restoredReferences)
            assertEquals(1, outcome.restoredTimelapseFrames)
            assertTrue(outcome.restoredCustomBg)
            assertEquals(1, outcome.restoredCustomIcons)
            assertTrue(outcome.restoredCreationStats)

            assertEquals("font-bytes", File(dstRoot, "custom_fonts/hand.ttf").readText())
            assertEquals("glb-bytes", File(dstRoot, "3d_models/mannequin.glb").readText())
            assertEquals("wallpaper", File(dstRoot, "custom_bg/home_wallpaper.png").readText())
            assertEquals("icon-png", File(dstRoot, "custom_tool_icons/brush.png").readText())
            assertEquals("frame1", File(dstRoot, "timelapse/proj1/frame_001.png").readText())
            assertTrue(BrushBackupMerge.overridesFile(dstRoot).readText().contains("imp:1"))
            assertNotNull(restoredExtra)
            assertEquals(true, restoredExtra!!.createIgnoreLargeCanvasWarning)
            assertTrue(restoredExtra!!.fontsMetaJson!!.contains("hand.ttf"))
            assertTrue(restoredExtra!!.customCanvasPresetsJson!!.contains("Comic"))
            assertTrue(restoredExtra!!.referenceMetadataJson!!.contains("refp1"))
        } finally {
            srcRoot.deleteRecursively()
            dstRoot.deleteRecursively()
        }
    }

    @Test
    fun `legacy data-fonts archive entries still restore into custom_fonts`() {
        val dstRoot = Files.createTempDirectory("legacy-fonts").toFile()
        try {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(JSONObject().put("version", 1).put("categories", JSONArray().put("references_fonts")).toString().toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("data/fonts/old_font.ttf"))
                zip.write("legacy-font-data".toByteArray())
                zip.closeEntry()
            }

            val outcome = LocalBackupEngine.restoreBackup(
                filesDir = dstRoot,
                prefApplier = null,
                inputStream = ByteArrayInputStream(out.toByteArray()),
                options = RestoreOptions(selectedCategories = setOf(BackupCategory.REFERENCES_FONTS)),
                replaceFile = ::testReplaceFile,
            )

            assertEquals(1, outcome.restoredFonts)
            assertEquals("legacy-font-data", File(dstRoot, "custom_fonts/old_font.ttf").readText())
        } finally {
            dstRoot.deleteRecursively()
        }
    }

    @Test
    fun `brushConflictResolution KEEP_BOTH_COPY creates copy and SKIP_EXISTING leaves local untouched`() {
        val srcRoot = Files.createTempDirectory("brush-conflict-src").toFile()
        val dstRoot = Files.createTempDirectory("brush-conflict-dst").toFile()
        try {
            File(srcRoot, "paintoppresets/ink.kpp").apply { parentFile?.mkdirs(); writeText("incoming-ink") }
            val out = ByteArrayOutputStream()
            LocalBackupEngine.createBackup(srcRoot, emptyMap<String, Any>(), setOf(BackupCategory.BRUSHES), out)

            val localBrush = File(dstRoot, "paintoppresets/ink.kpp").apply { parentFile?.mkdirs(); writeText("local-ink") }

            val skipOutcome = LocalBackupEngine.restoreBackup(
                filesDir = dstRoot,
                prefApplier = null,
                inputStream = ByteArrayInputStream(out.toByteArray()),
                options = RestoreOptions(
                    selectedCategories = setOf(BackupCategory.BRUSHES),
                    brushConflictResolution = ConflictResolution.SKIP_EXISTING,
                ),
                replaceFile = ::testReplaceFile,
            )
            assertEquals(1, skipOutcome.skippedBrushes)
            assertEquals("local-ink", localBrush.readText())

            val copyOutcome = LocalBackupEngine.restoreBackup(
                filesDir = dstRoot,
                prefApplier = null,
                inputStream = ByteArrayInputStream(out.toByteArray()),
                options = RestoreOptions(
                    selectedCategories = setOf(BackupCategory.BRUSHES),
                    brushConflictResolution = ConflictResolution.KEEP_BOTH_COPY,
                ),
                replaceFile = ::testReplaceFile,
            )
            assertEquals(1, copyOutcome.restoredBrushes)
            assertEquals(1, copyOutcome.copiedBrushes)
            assertEquals("local-ink", localBrush.readText())
            val copied = File(dstRoot, "paintoppresets/ink (Restored).kpp")
            assertTrue(copied.exists())
            assertEquals("incoming-ink", copied.readText())
        } finally {
            srcRoot.deleteRecursively()
            dstRoot.deleteRecursively()
        }
    }

    @Test
    fun `sha256 mismatch aborts entry write and preserves existing local file`() {
        val srcRoot = Files.createTempDirectory("sha-src").toFile()
        val dstRoot = Files.createTempDirectory("sha-dst").toFile()
        try {
            File(srcRoot, "projects/a.revp").apply { parentFile?.mkdirs(); writeText("original-content") }
            val validZip = ByteArrayOutputStream()
            LocalBackupEngine.createBackup(srcRoot, emptyMap<String, Any>(), setOf(BackupCategory.PROJECTS), validZip)

            // Re-pack zip replacing projects/a.revp bytes while keeping the original manifest.json SHA-256
            val tamperedZip = ByteArrayOutputStream()
            ZipInputStream(ByteArrayInputStream(validZip.toByteArray())).use { zis ->
                ZipOutputStream(tamperedZip).use { zos ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        zos.putNextEntry(ZipEntry(entry.name))
                        if (entry.name == "data/projects/a.revp") {
                            zos.write("corrupted-content".toByteArray())
                        } else {
                            zos.write(zis.readBytes())
                        }
                        zos.closeEntry()
                        zis.closeEntry()
                    }
                }
            }

            val existing = File(dstRoot, "projects/a.revp").apply { parentFile?.mkdirs(); writeText("safe-local") }
            val outcome = LocalBackupEngine.restoreBackup(
                filesDir = dstRoot,
                prefApplier = null,
                inputStream = ByteArrayInputStream(tamperedZip.toByteArray()),
                options = RestoreOptions(
                    selectedCategories = setOf(BackupCategory.PROJECTS),
                    projectConflictResolution = ConflictResolution.OVERWRITE,
                    verifyChecksums = true,
                ),
                replaceFile = ::testReplaceFile,
            )

            assertEquals(1, outcome.checksumMismatches)
            assertEquals(0, outcome.restoredProjects)
            assertTrue(outcome.errors.isNotEmpty())
            assertEquals("safe-local", existing.readText())
        } finally {
            srcRoot.deleteRecursively()
            dstRoot.deleteRecursively()
        }
    }
}
