// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_action_open_artwork
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class GalleryTouchHoldSceneTest {
    private class Gallery(private val device: PointerType) : AutoCloseable, HapticFeedback {
        private val work = HomeArtwork("work", "Sketch", 1)
        private val second = HomeArtwork("second", "Canvas", 2)
        private val collection = "Collection"
        private val folders = GalleryFolders().apply { assertNull(create(collection)) }
        private var menuLabel = ""
        private var time = 0L
        @Volatile private var holds = 0
        private val scene = ImageComposeScene(840, 620) {
            menuLabel = stringResource(Res.string.gallery_action_open_artwork)
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CompositionLocalProvider(LocalHapticFeedback provides this@Gallery) {
                    HomeGallery(
                        listOf(work, second), { null }, { _, _ -> fail("$device opened the artwork") }, {}, {},
                        folders = folders, skipEntrance = true, onForget = {},
                        onOpenAt = { _, _, _ -> fail("$device opened the artwork at a point") },
                        onSelectionModeChange = { assertFalse(it, "$device entered selection mode") },
                    )
                }
            }
        }

        override fun close() = scene.close()

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            if (hapticFeedbackType == HapticFeedbackType.LongPress) holds++
        }

        fun render(frames: Int = 1) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000L).close()
            }
        }

        private fun label(text: String): SemanticsNode? {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            return scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        }

        private fun card(name: String) = generateSequence(assertNotNull(label(name), name)) { it.parent }
            .last { SemanticsActions.OnClick in it.config }.boundsInRoot

        val thumbnail get() = card(work.name).let { Offset(it.center.x, it.top + 40f) }
        val target get() = card(collection).center

        fun pointer(event: PointerEventType, point: Offset) {
            scene.sendPointerEvent(
                event, point, type = device, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = event != PointerEventType.Release),
            )
            render()
        }

        fun hold(point: Offset) {
            val down = time
            val start = System.nanoTime()
            pointer(PointerEventType.Press, point)
            // Pointer timeouts use coroutine delay. Pump the scene until the actual long-press feedback.
            while (holds == 0 && System.nanoTime() - start < 3_000_000_000L) {
                Thread.sleep(15)
                time = maxOf(time, down + (System.nanoTime() - start) / 1_000_000L)
                render()
            }
            assertTrue(holds > 0, "$device long press timed out")
            checkResult()
        }

        fun mergeAfterHold() {
            hold(thumbnail)
            val next = card(second.name).center
            pointer(PointerEventType.Move, next)
            val start = System.nanoTime()
            while (holds < 2 && System.nanoTime() - start < 3_000_000_000L) {
                Thread.sleep(15)
                render()
            }
            assertEquals(2, holds, "$device stationary merge target")
            checkResult()
            pointer(PointerEventType.Release, next)
            render(8)
            val name = assertNotNull(folders.membership[work.key])
            assertNotEquals(collection, name)
            assertEquals(name, folders.membership[second.key])
            assertNull(label(menuLabel))
        }

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        fun cancelAcrossCards() {
            val first = thumbnail
            val other = card(second.name).center
            fun frame(event: PointerEventType, vararg contacts: ComposeScenePointer) {
                scene.sendPointerEvent(event, contacts.toList(), timeMillis = time)
                render()
            }
            fun finger(id: Long, pos: Offset, down: Boolean = true) =
                ComposeScenePointer(PointerId(id), pos, down, device)
            frame(PointerEventType.Press, finger(1, first))
            frame(PointerEventType.Press, finger(1, first), finger(2, other))
            frame(PointerEventType.Release, finger(1, first), finger(2, other, false))
            frame(PointerEventType.Release, finger(1, first, false))
            assertEquals(0, holds)
            checkResult()
        }

        fun checkResult(menu: Boolean = false, moved: Boolean = false) {
            render(12)
            assertEquals(menu, label(menuLabel) != null, "$device menu")
            assertEquals("", folders.current, "$device entered the collection")
            val expected = if (moved) mapOf(work.key to collection) else emptyMap()
            assertEquals(expected, folders.membership, "$device membership")
        }
    }

    private fun bothDevices(test: Gallery.() -> Unit) {
        for (device in listOf(PointerType.Touch, PointerType.Stylus)) {
            Gallery(device).use {
                it.render(10)
                it.test()
            }
        }
    }

    @Test fun heldArtworkCanMergeWithAnotherAfterDwelling() = bothDevices { mergeAfterHold() }

    @Test fun addingAContactOverAnotherCardCancelsBothTaps() = bothDevices { cancelAcrossCards() }

    @Test fun stationaryHoldOpensTheMenuOnlyOnRelease() = bothDevices {
        val source = thumbnail
        hold(source)
        pointer(PointerEventType.Release, source)
        checkResult(menu = true)
    }

    @Test fun draggingAfterTheHoldDropsIntoTheExistingCollectionOnRelease() = bothDevices {
        val destination = target
        hold(thumbnail)
        pointer(PointerEventType.Move, destination)
        checkResult()
        pointer(PointerEventType.Release, destination)
        checkResult(moved = true)
    }

    @Test fun movingBeforeTheHoldDoesNotOpenOrOrganizeTheArtwork() = bothDevices {
        val destination = target
        pointer(PointerEventType.Press, thumbnail)
        pointer(PointerEventType.Move, destination)
        pointer(PointerEventType.Release, destination)
        checkResult()
    }
}
