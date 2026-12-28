// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class PaintingScratchpadSceneTest {
    @Test fun compactScratchpadLeavesRoomForInputAndOnlyPresentsAvailableActions() {
        var height = 0
        var top = 0f
        var undone = 0
        var cleared = 0
        val ink = mutableStateOf(Color.Black)
        val engine = mutableStateOf(Res.string.brush_studio_scratchpad_sub)
        val scene = ImageComposeScene(340, 128) {
            PaintingScratchpad(
                wide = false, modifier = Modifier.fillMaxSize(), engineLabel = engine.value,
                canUndo = true, canClear = true,
                undo = { undone++ }, clear = { cleared++ },
                ink = ink.value, selectColor = { ink.value = it }, size = 12f, opacity = .5f,
            ) { modifier ->
                Box(modifier.onGloballyPositioned {
                    height = it.size.height
                    top = it.positionInRoot().y
                })
            }
        }
        var time = 0L
        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }
        fun label(id: StringResource) = runBlocking { getString(id) }
        fun find(value: String): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true) return node
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }
        fun click(value: String) {
            val node = assertNotNull(find(value), value)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        try {
            render()
            assertTrue(height > 0)
            // 12 dp panel padding + 32 dp heading + 4 dp vertical padding + 6 dp gap.
            assertEquals(54f, top)
            assertNotNull(find(label(Res.string.brush_studio_scratchpad_sub)))
            engine.value = Res.string.draft_mode
            render()
            assertNotNull(find(label(Res.string.draft_mode)))
            assertEquals(54f, top)
            assertNull(find(label(Res.string.brush_studio_scratchpad_sub)))
            assertNull(find(label(Res.string.brush_studio_scratchpad_set_icon)))
            assertNull(find(label(Res.string.brush_studio_import_thumbnail)))
            click(label(Res.string.brush_studio_scratchpad_undo))
            click(label(Res.string.brush_studio_scratchpad_clear))
            assertEquals(1, undone)
            assertEquals(1, cleared)
            click(label(Res.string.scratchpad_bg_solid))
            click(label(Res.string.scratchpad_bg_dark))
            click(label(Res.string.scratchpad_bg_checker))
            click("#D94E4E")
            assertEquals(Color(0xFFD94E4E), ink.value)
            click("#000000")
            assertEquals(Color.Black, ink.value)
        } finally {
            scene.close()
        }
    }
}
