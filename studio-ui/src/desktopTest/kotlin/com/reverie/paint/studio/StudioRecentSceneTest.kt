// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class StudioRecentSceneTest {
    @Test fun removingAnEntryOnlyChangesTheListAndDoesNotReloadOtherThumbnails() {
        val one = RecentArtwork("one", "山水.revp", "/work/first")
        val two = RecentArtwork("two", "山水.revp", "/work/second")
        var files by mutableStateOf(listOf(one, two))
        val loads = mutableListOf<String>()
        var opened: RecentArtwork? = null
        var remove = ""
        var missing = ""
        val scene = ImageComposeScene(610, 400) {
            remove = stringResource(Res.string.recent_remove, one.name)
            missing = stringResource(Res.string.recent_unavailable)
            RecentGrid(
                files,
                load = {
                    loads += it.key
                    if (it == one) ArtworkPreview(ImageBitmap(2, 3), 600, 900, 4) else null
                },
                onOpen = { opened = it },
                onRemove = { files = files - it },
            )
        }
        var time = 0L
        fun render() {
            repeat(8) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                scene.render(time).close()
            }
        }
        fun node(label: String): SemanticsNode {
            fun match(item: SemanticsNode): SemanticsNode? {
                val text = item.config.getOrNull(SemanticsProperties.Text)
                val description = item.config.getOrNull(SemanticsProperties.ContentDescription)
                if (text?.any { it.text.contains(label) } == true || description?.contains(label) == true) return item
                return item.children.firstNotNullOfOrNull(::match)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { match(it.rootSemanticsNode) }, label)
        }
        fun click(label: String) {
            val parent = generateSequence(node(label)) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(parent.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        try {
            render()
            node("600 × 900")
            node(missing)
            click(remove)
            assertNull(opened)
            assertEquals(listOf(two), files)
            click(two.location)
            assertEquals(two, opened)
            assertEquals(listOf("one", "two"), loads.sorted())
        } finally {
            scene.close()
        }
    }
}
