// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_action_open_artwork
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class GalleryOpenFocusSceneTest {
    @Test
    fun onlyTheMatchingPointerClickCarriesItsReleaseInRootPixels() {
        var openMenuItem = ""
        val opens = mutableListOf<Offset?>()
        val work = HomeArtwork("work", "Sketch", 1)
        val scene = ImageComposeScene(840, 620) {
            openMenuItem = stringResource(Res.string.gallery_action_open_artwork)
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                HomeGallery(
                    listOf(work), { null }, { _, _ -> opens.add(null) }, {}, {},
                    modifier = Modifier.padding(start = 37.dp, top = 29.dp),
                    onOpenAt = { item, bounds, point ->
                        assertEquals(work, item)
                        assertTrue(assertNotNull(bounds).contains(point))
                        opens.add(point)
                    },
                )
            }
        }
        var time = 0L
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
        try {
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

            pointer(PointerEventType.Press, start, PointerType.Mouse, secondary = true)
            pointer(PointerEventType.Release, start, PointerType.Mouse, secondary = true)
            render(10)
            assertTrue(action(openMenuItem).config[SemanticsActions.OnClick].action!!())
            assertEquals(5, opens.size)
            assertNull(opens.last())
        } finally {
            scene.close()
        }
    }
}
