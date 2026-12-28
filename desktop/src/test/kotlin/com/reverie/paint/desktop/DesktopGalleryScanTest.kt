// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.*
import kotlin.test.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

@OptIn(ExperimentalComposeUiApi::class)
class DesktopGalleryScanTest {
    @Test fun returningWaveFollowsTheOpenedCardAcrossAColumnChangeAndFallsBackForMissingWorks() {
        val works = List(8) { HomeArtwork("p$it", "Sketch $it", 1000L - it) }
        val grid = LazyGridState()
        var clicked: CanvasCard? = null
        val state = StudioState()
        var width by mutableIntStateOf(950)
        var covered by mutableStateOf(false)
        val scene = ImageComposeScene(950, 620) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(width.dp)) {
                        DesktopCanvasReveal(state, covered, null, retainBackground = true, background = {
                            HomeGallery(
                                works, { null }, { item, bounds -> clicked = CanvasCard(item.key, assertNotNull(bounds)) },
                                {}, {}, grid = grid,
                            )
                        }) { Box(Modifier.fillMaxSize()) }
                    }
                }
            }
        }
        var frame = 0L
        fun render() {
            repeat(12) {
                Snapshot.sendApplyNotifications()
                scene.render(++frame * 100_000_000L).close()
            }
        }
        fun click(point: Offset): CanvasCard {
            clicked = null
            for (down in listOf(true, false)) {
                scene.sendPointerEvent(
                    if (down) PointerEventType.Press else PointerEventType.Release, point,
                    type = PointerType.Mouse, timeMillis = frame * 100,
                    buttons = PointerButtons(isPrimaryPressed = down), button = PointerButton.Primary,
                )
                Snapshot.sendApplyNotifications()
                scene.render(++frame * 100_000_000L).close()
            }
            render()
            return assertNotNull(clicked)
        }
        try {
            render()
            val source = click(Offset(827f, 157f))
            assertEquals("p3", source.key)
            assertTrue(source.openedAt.left > 660f)
            covered = true
            render()
            width = 800
            render()
            val destination = source.returnBounds(grid, IntSize(width, 620))
            assertFalse(source.openedAt.inViewport(IntSize(width, 620)))
            assertTrue(destination.inViewport(IntSize(width, 620)))
            assertTrue(destination.top > source.openedAt.bottom)
            assertEquals(18f, destination.left)
            covered = false
            render()
            assertEquals(source.copy(openedAt = destination), click(destination.center))
            val missing = source.copy(key = "not-in-gallery")
            assertEquals(source.openedAt, missing.returnBounds(grid, IntSize(width, 620)))
        } finally {
            scene.close()
        }
    }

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
