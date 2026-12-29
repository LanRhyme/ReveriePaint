// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_action_open_artwork
import com.reverie.paint.studio.resources.gallery_action_open_stack
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class GalleryOpenFocusSceneTest {
    private class Gallery(
        motion: RevoMotion = RevoMotion.Smooth,
        wave: Boolean = true,
    ) : AutoCloseable {
        private var openMenuItem = ""
        private var openFolderItem = ""
        val opens = mutableListOf<Offset?>()
        val rectangles = mutableListOf<Rect?>()
        val work = HomeArtwork("work", "Sketch", 1)
        var active by mutableStateOf(true)
        var works by mutableStateOf(listOf(work))
        val folders = GalleryFolders()
        private val scene = ImageComposeScene(840, 620) {
            openMenuItem = stringResource(Res.string.gallery_action_open_artwork)
            openFolderItem = stringResource(Res.string.gallery_action_open_stack)
            RevoTheme(RevoStyle(motion = motion)) {
                HomeGallery(
                    works, { null }, { item, bounds ->
                        assertEquals(work, item)
                        rectangles.add(bounds)
                        opens.add(null)
                    }, {}, {},
                    modifier = Modifier.padding(start = 37.dp, top = 29.dp),
                    folders = folders, skipEntrance = true,
                    menuWaveEnabled = wave, isGalleryActive = { active },
                    onOpenAt = { item, bounds, point ->
                        assertEquals(work, item)
                        assertTrue(assertNotNull(bounds).contains(point))
                        rectangles.add(bounds)
                        opens.add(point)
                    },
                )
            }
        }
        private var time = 0L
        override fun close() = scene.close()
        fun render(frames: Int = 1) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }
        fun action(text: String): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val label = scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }
            return generateSequence(assertNotNull(label, text)) { it.parent }
                .last { SemanticsActions.OnClick in it.config }
        }
        fun pointer(event: PointerEventType, point: Offset, device: PointerType, secondary: Boolean = false) {
            val pressed = event != PointerEventType.Release
            scene.sendPointerEvent(
                event, point, type = device, timeMillis = time / 1_000_000,
                buttons = PointerButtons(
                    isPrimaryPressed = pressed && !secondary, isSecondaryPressed = pressed && secondary,
                ),
                button = when {
                    device != PointerType.Mouse || event == PointerEventType.Move -> null
                    secondary -> PointerButton.Secondary
                    else -> PointerButton.Primary
                },
            )
            render()
        }
        fun menuAction(rightClick: Boolean, folder: String? = null): () -> Boolean {
            val node = action(folder ?: work.name)
            if (rightClick) {
                val point = node.boundsInRoot.center
                pointer(PointerEventType.Press, point, PointerType.Mouse, secondary = true)
                pointer(PointerEventType.Release, point, PointerType.Mouse, secondary = true)
            } else {
                assertTrue(node.config[SemanticsActions.OnLongClick].action!!())
            }
            render(20)
            val label = if (folder == null) openMenuItem else openFolderItem
            return action(label).config[SemanticsActions.OnClick].action!!
        }
    }

    @Test
    fun onlyTheMatchingPointerClickCarriesItsReleaseInRootPixels() = Gallery(RevoMotion.Off).use {
        with(it) {
            render(10)
            val card = action(work.name).boundsInRoot
            for ((index, device) in listOf(PointerType.Mouse, PointerType.Touch, PointerType.Stylus).withIndex()) {
                val up = card.topLeft + Offset(40.5f + index * 24f, 50.25f)
                pointer(PointerEventType.Press, up - Offset(1f, 1f), device)
                pointer(PointerEventType.Release, up, device)
                assertEquals(index + 1, opens.size)
                assertTrue((assertNotNull(opens.last()) - up).getDistance() < .01f)
            }

            assertTrue(action(work.name).config[SemanticsActions.OnClick].action!!())
            assertEquals(4, opens.size)
            assertNull(opens.last())
            val start = card.center
            val outside = Offset(card.right + 40f, start.y)
            for (device in listOf(PointerType.Mouse, PointerType.Touch)) {
                pointer(PointerEventType.Press, start, device)
                pointer(PointerEventType.Move, outside, device)
                pointer(PointerEventType.Release, outside, device)
                render(8)
                assertEquals(4, opens.size)
            }

            assertTrue(menuAction(rightClick = true)())
            assertEquals(5, opens.size)
            assertNull(opens.last())
            assertEquals(card, rectangles.last())
        }
    }

    @Test
    fun menuWavesKeepTheCardAndWaitTwoFramesOnlyOnce() {
        for (rightClick in listOf(false, true)) Gallery().use { gallery ->
            gallery.render(10)
            val card = gallery.action(gallery.work.name).boundsInRoot
            val open = gallery.menuAction(rightClick)
            assertTrue(open())
            assertTrue(open())
            assertTrue(gallery.opens.isEmpty())
            gallery.render()
            assertTrue(gallery.opens.isEmpty())
            gallery.render()
            assertEquals(listOf<Offset?>(null), gallery.opens)
            assertEquals(card, gallery.rectangles.single())
            gallery.render(12)
            assertEquals(1, gallery.opens.size)
        }
    }

    @Test
    fun anOutgoingPageOrMissingWorkCancelsTheMenuRequest() {
        for (leavePage in listOf(true, false)) Gallery().use { gallery ->
            gallery.render(10)
            assertTrue(gallery.menuAction(rightClick = true)())
            if (leavePage) gallery.active = false else gallery.works = emptyList()
            gallery.render(4)
            assertTrue(gallery.opens.isEmpty())
        }
    }

    @Test
    fun directOpensAndFolderMenusStayImmediate() {
        Gallery(wave = false).use { gallery ->
            gallery.render(10)
            assertTrue(gallery.menuAction(rightClick = true)())
            assertEquals(1, gallery.opens.size)
        }
        Gallery().use { gallery ->
            assertNull(gallery.folders.create("Group"))
            gallery.render(10)
            val node = gallery.action(gallery.work.name)
            assertTrue(node.config[SemanticsActions.OnClick].action!!())
            assertEquals(1, gallery.opens.size)
            val point = node.boundsInRoot.topLeft + Offset(35f, 44f)
            gallery.pointer(PointerEventType.Press, point, PointerType.Mouse)
            gallery.pointer(PointerEventType.Release, point, PointerType.Mouse)
            assertEquals(2, gallery.opens.size)
            assertTrue((assertNotNull(gallery.opens.last()) - point).getDistance() < .01f)
            assertTrue(gallery.menuAction(rightClick = true, folder = "Group")())
            assertEquals("Group", gallery.folders.current)
            assertEquals(2, gallery.opens.size)
        }
    }
}
