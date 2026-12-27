// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class GallerySceneTest {
    @Test
    fun galleryDispatchesCreateImportAndOpenAndExitsSelectionWithoutForgettingFiles() {
        val folders = GalleryFolders()
        var artworks by mutableStateOf(emptyList<HomeArtwork>())
        var result = ""
        var back: (() -> Unit)? = null
        var overlay = false
        var create = ""
        var importLabel = ""
        var select = ""
        var search = ""
        val scene = ImageComposeScene(920, 700) {
            create = stringResource(Res.string.home_new_canvas)
            importLabel = stringResource(Res.string.common_import)
            select = stringResource(Res.string.gallery_select)
            search = stringResource(Res.string.common_search)
            HomeGallery(
                artworks, { null }, { result = it.key }, { result = "create" }, { result = "import" },
                folders = folders,
                onForget = { fail("Selection mode must not remove an artwork without confirmation") },
                onOverlayChange = { overlay = it }, registerBack = { back = it },
            )
        }
        var clock = 0L
        fun render() {
            repeat(12) {
                Snapshot.sendApplyNotifications()
                clock += 50_000_000
                scene.render(clock).close()
            }
        }
        fun click(text: String) {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val node = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, text)
            val parent = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(parent.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        try {
            render()
            click(create)
            assertEquals("create", result)
            click(importLabel)
            assertEquals("import", result)
            artworks = listOf(HomeArtwork("work", "Artwork", 0, width = 320, height = 180, strokes = 12))
            render()
            click(select)
            assertTrue(overlay)
            click("Artwork")
            assertEquals("import", result)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            click("Artwork")
            assertEquals("work", result)
            click(search)
            assertTrue(overlay)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            assertNull(folders.create("Collection"))
            assertTrue(folders.move(setOf("work"), "Collection"))
            render()
            click("Collection")
            assertEquals("Collection", folders.current)
            click("Artwork")
            assertEquals("work", result)
            assertNotNull(back).invoke()
            render()
            assertEquals("", folders.current)
            click("Collection")
            click("Collection")
            assertEquals("", folders.current)
        } finally {
            scene.close()
        }
        assertNull(back)
    }
}
