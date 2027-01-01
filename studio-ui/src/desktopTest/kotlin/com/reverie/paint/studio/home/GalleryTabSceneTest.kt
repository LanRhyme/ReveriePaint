// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class GalleryTabSceneTest {
    private data class Positions(val header: Float, val artwork: Float)

    private class Gallery(width: Int, speed: RevoMotion) : AutoCloseable {
        var tab by mutableIntStateOf(0)
        var motion by mutableStateOf(speed)
        var back: (() -> Unit)? = null
        var selecting = false
        val preferences = GalleryPreferences()
        private val works = listOf(HomeArtwork("b", "Beta", 2), HomeArtwork("a", "Alpha", 1))
        private val search = label(Res.string.common_search)
        private var time = 0L
        private val scene = ImageComposeScene(width, 620) {
            RevoTheme(RevoStyle(motion = motion)) {
                HomeTabs(tab, gallery = { grid, header ->
                    HomeGallery(
                        works, { null }, { _, _ -> }, {}, {}, preferences = preferences, skipEntrance = true,
                        gridMotion = grid, headerMotion = header, registerBack = { back = it },
                        onForget = { fail("Unexpected deletion") }, onSelectionModeChange = { selecting = it },
                    )
                }) { Box(Modifier.fillMaxSize()) }
            }
        }

        override fun close() = scene.close()

        private fun render(ms: Long) {
            Snapshot.sendApplyNotifications()
            time += ms * 1_000_000
            scene.render(time).close()
        }

        fun settle() = repeat(12) { render(60) }

        private fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }

        private fun label(id: StringResource) = runBlocking { getString(id) }

        fun node(text: String) = find { config ->
            config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
        }

        fun click(id: StringResource) {
            val text = label(id)
            val action = generateSequence(assertNotNull(node(text), text)) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action, text)())
            settle()
        }

        fun filter() {
            click(Res.string.common_search)
            val input = assertNotNull(find { SemanticsActions.SetText in it })
            assertTrue(input.config[SemanticsActions.SetText].action!!(AnnotatedString("Alpha")))
            settle()
        }

        fun positions(): Positions? {
            val header = node(search) ?: return null
            val card = node("Beta") ?: return null
            return Positions(header.positionInRoot.x, card.positionInRoot.x)
        }

        fun switchTo(destination: Int): List<Positions> {
            tab = destination
            // Sample both header and cards on the same frames, including the fast exit.
            val samples = List(6) { render(10); positions() }.filterNotNull()
            settle()
            return samples
        }
    }

    @Test
    fun galleryHeaderAndArtworkTravelTogetherInBothTabDirections() {
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Fast, RevoMotion.Off)) {
            Gallery(if (motion == RevoMotion.Fast) 420 else 920, motion).use { gallery ->
                gallery.settle()
                val fromHome = gallery.switchTo(1)
                val end = assertNotNull(gallery.positions())
                fun verify(samples: List<Positions>, direction: Int) {
                    if (motion == RevoMotion.Off) {
                        assertTrue(samples.all { it == end })
                    } else {
                        val detail = "$motion, direction $direction, settled $end, samples $samples"
                        assertTrue(samples.any { (it.artwork - end.artwork) * direction > 0f }, detail)
                        for (frame in samples) {
                            assertEquals(frame.artwork - end.artwork, frame.header - end.header, 1f, detail)
                        }
                    }
                }
                verify(fromHome, 1)
                verify(gallery.switchTo(2), -1)
                assertNull(gallery.positions())
                verify(gallery.switchTo(1), -1)
                assertEquals(end, gallery.positions())
                verify(gallery.switchTo(0), 1)
                assertNull(gallery.positions())
            }
        }
    }

    @Test
    fun headerRetainsSearchSelectionAndMenuWhileMotionChanges() {
        Gallery(920, RevoMotion.Smooth).use { gallery ->
            gallery.settle()
            gallery.switchTo(1)
            gallery.filter()
            gallery.motion = RevoMotion.Off
            gallery.settle()
            assertNull(gallery.node("Beta"))
            assertNotNull(gallery.node("Alpha"))
            assertNotNull(gallery.back).invoke()
            gallery.settle()
            assertNotNull(gallery.node("Beta"))

            gallery.click(Res.string.gallery_select)
            gallery.motion = RevoMotion.Fast
            gallery.settle()
            assertTrue(gallery.selecting)
            assertNotNull(gallery.back).invoke()
            gallery.settle()
            assertFalse(gallery.selecting)
            gallery.click(Res.string.common_more)
            gallery.motion = RevoMotion.Off
            gallery.settle()
            gallery.click(Res.string.gallery_sort_name)
            assertEquals("NAME", gallery.preferences.sort)
            assertNull(gallery.back)
            gallery.click(Res.string.common_more)
            assertNotNull(gallery.back).invoke()
            gallery.settle()
            assertNull(gallery.back)
            gallery.switchTo(0)
            gallery.switchTo(1)
            assertTrue(assertNotNull(gallery.node("Alpha")).positionInRoot.x <
                assertNotNull(gallery.node("Beta")).positionInRoot.x)
        }
    }
}
