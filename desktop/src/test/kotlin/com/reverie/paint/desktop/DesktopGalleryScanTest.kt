// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import com.reverie.paint.studio.home.*
import kotlin.test.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

@OptIn(ExperimentalComposeUiApi::class)
class DesktopGalleryScanTest {
    @Test fun laterBatchesKeepTheStartVisibleUntilTheUserScrolls() {
        val works = List(40) { HomeArtwork("p$it", "Sketch $it", 1000L + it) }
        val folders = GalleryFolders()
        folders.create("Study", works.take(11).map { it.key }.toSet())
        var batch by mutableStateOf(works.take(12))
        lateinit var grid: LazyGridState
        val scene = ImageComposeScene(800, 540) {
            grid = rememberGalleryGridState(folders.current)
            // This test advances the scene clock manually. A wall-clock stagger must not invalidate
            // the grid from DefaultExecutor while the test is measuring the next batch.
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                HomeGallery(batch, { null }, { _, _ -> }, {}, {}, grid = grid, folders = folders)
            }
        }
        var frame = 0L
        fun render() {
            repeat(8) {
                Snapshot.sendApplyNotifications()
                scene.render(++frame * 50_000_000L).close()
            }
        }
        try {
            render()
            grid.beforeGalleryBatch()
            batch = works.take(14)
            render()
            assertFalse(grid.canScrollBackward)
            grid.beforeGalleryBatch()
            batch = works.take(32)
            render()
            assertFalse(grid.canScrollBackward)
            grid.requestScrollToItem(9)
            render()
            val anchor = grid.layoutInfo.visibleItemsInfo.first().key
            grid.beforeGalleryBatch()
            batch = works
            render()
            assertTrue(grid.canScrollBackward)
            assertTrue(grid.layoutInfo.visibleItemsInfo.any { it.key == anchor })
        } finally {
            scene.close()
        }
    }
}
