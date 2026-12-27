// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.studio.home.HomeArtwork
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopCreationStatsTest {
    private val directory = createTempDirectory("creation-stats-test").toFile()

    @AfterTest fun clean() {
        directory.deleteRecursively()
    }

    @Test
    fun editsReportOnlyNewStrokesAndActiveTimeEvenWhenSavedAndReopened() = runBlocking {
        val store = DesktopCreationStats(directory, emptyList())
        val stats = DesktopProjectStats(store)
        store.recordCanvas()
        stats.load(RasterMetadata(300, 1L, 120, 600L), revision = 1)
        stats.changed(2, true, 1000)
        stats.changed(2, true, 1100)
        stats.tick(2000)
        stats.changed(1, false, 2100)
        stats.tick(3000)
        store.flush()
        stats.load(stats.snapshot(), revision = 1)
        stats.tick(4000)
        store.recordBrush("Ink")
        store.recordBrush("Ink")
        store.recordExport()
        store.finish()
        val restored = DesktopCreationStats(directory, emptyList())
        val snapshot = restored.snapshot(listOf(HomeArtwork("a", "A", 1, 1920, 1080)))
        assertTrue(snapshot.saved)
        assertEquals(1L, snapshot.summary.totalStrokes)
        assertEquals(2L, snapshot.summary.totalDurationSeconds)
        assertEquals(1, snapshot.summary.totalCanvases)
        assertEquals(1, snapshot.summary.totalExports)
        assertEquals(listOf("Ink" to 2), snapshot.summary.topBrushes)
        assertEquals(listOf("16:9" to 1), snapshot.summary.topAspectRatios)
        assertTrue(restored.reset())
        assertEquals(121, stats.snapshot().strokeCount)
        assertEquals(602L, stats.snapshot().elapsedSeconds)
        assertEquals(1, restored.snapshot().summary.totalExports)
        assertEquals(0L, restored.snapshot().summary.totalStrokes)
    }

    @Test
    fun initialGalleryBackfillRunsOnlyOnceAndResetNeverReimportsOldWork() = runBlocking {
        val project = directory.resolve("old.png")
        ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB), "png", project)
        val gallery = listOf(project, project, directory.resolve("missing.ora"))
        assertEquals(1, DesktopCreationStats(directory, gallery).snapshot().summary.totalCanvases)
        val restored = DesktopCreationStats(directory, gallery)
        assertEquals(1, restored.snapshot().summary.totalCanvases)
        assertTrue(restored.reset())
        assertTrue(DesktopCreationStats(directory, gallery).snapshot().summary.dailyActivities.isEmpty())
    }

    @Test
    fun invalidHistoryIsPreservedUntilAnExplicitResetAndWriteFailureKeepsCurrentCounters() = runBlocking {
        val file = directory.resolve("creation_stats.json")
        file.writeText("damaged")
        val store = DesktopCreationStats(directory, emptyList())
        store.recordCanvas()
        assertFalse(store.snapshot().saved)
        assertEquals("damaged", file.readText())
        assertTrue(store.reset())
        store.recordCanvas()
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        assertFalse(store.reset())
        val snapshot = store.snapshot()
        assertFalse(snapshot.saved)
        assertEquals(1, snapshot.summary.totalCanvases)
    }
}
