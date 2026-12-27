// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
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
        var notice = ""
        var back: (() -> Unit)? = null
        var overlay = false
        var create = ""
        var importLabel = ""
        var select = ""
        var none = ""
        var both = ""
        var search = ""
        var copyFiles = ""
        var filesOnly = ""
        var duplicate = ""
        var copies = emptyList<HomeArtwork>()
        val scene = ImageComposeScene(920, 700) {
            create = stringResource(Res.string.home_new_canvas)
            importLabel = stringResource(Res.string.common_import)
            select = stringResource(Res.string.gallery_select)
            none = stringResource(Res.string.gallery_selected_count, 0)
            both = stringResource(Res.string.gallery_selected_count, 2)
            search = stringResource(Res.string.common_search)
            copyFiles = stringResource(Res.string.gallery_copy_files)
            filesOnly = stringResource(Res.string.gallery_select_files_only)
            duplicate = stringResource(Res.string.home_draft_duplicate)
            HomeGallery(
                artworks, { null }, { result = it.key }, { result = "create" }, { result = "import" },
                folders = folders,
                files = GalleryFileActions(
                    rename = { _, _, _ -> fail("Unexpected rename") },
                    duplicate = { fail("Copy files must not create duplicates") },
                    copyPath = { fail("Copy files must not copy paths") },
                    copyFiles = { copies = it },
                ),
                onMessage = { notice = it },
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
        fun findText(text: String): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, text)
        }
        fun clickable(text: String, card: Boolean = false): SemanticsNode {
            val targets = generateSequence(findText(text)) { it.parent }.filter { SemanticsActions.OnClick in it.config }
            return if (card) targets.last() else targets.first()
        }
        fun click(text: String, card: Boolean = false) {
            val parent = clickable(text, card)
            assertTrue(parent.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        fun pointer(type: PointerEventType, position: Offset) {
            scene.sendPointerEvent(
                type, position, type = PointerType.Mouse, timeMillis = clock / 1_000_000L,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
            Snapshot.sendApplyNotifications()
            clock += 16_000_000
            scene.render(clock).close()
        }
        try {
            render()
            click(select)
            assertTrue(overlay)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            click(create)
            assertEquals("create", result)
            click(importLabel)
            assertEquals("import", result)
            artworks = listOf(HomeArtwork("work", "Artwork", 0, width = 320, height = 180, strokes = 12))
            render()
            click(select)
            assertTrue(overlay)
            click("Artwork", card = true)
            findText(duplicate)
            click(copyFiles)
            assertEquals(artworks, copies)
            assertTrue(overlay)
            copies = emptyList()
            assertEquals("import", result)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            click("Artwork", card = true)
            assertEquals("work", result)
            click(search)
            assertTrue(overlay)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            assertNull(folders.create("Collection"))
            render()
            result = ""
            fun drag() {
                val source = clickable("Artwork", card = true).boundsInRoot.center
                val target = clickable("Collection", card = true).boundsInRoot.center
                pointer(PointerEventType.Press, source)
                pointer(PointerEventType.Move, target)
                pointer(PointerEventType.Release, target)
                render()
            }
            click(select)
            drag()
            findText(both)
            click(copyFiles)
            assertEquals(filesOnly, notice)
            assertTrue(copies.isEmpty())
            findText(both)
            notice = ""
            drag()
            findText(none)
            click("Collection", card = true)
            click(copyFiles)
            assertEquals(filesOnly, notice)
            assertTrue(copies.isEmpty())
            assertTrue(folders.membership.isEmpty())
            assertNotNull(back).invoke()
            render()
            drag()
            assertEquals("", result)
            assertEquals("Collection", folders.membership["work"])
            assertFalse(overlay)
            render()
            click("Collection", card = true)
            assertEquals("Collection", folders.current)
            click("Artwork", card = true)
            assertEquals("work", result)
            assertNotNull(back).invoke()
            render()
            assertEquals("", folders.current)
            click("Collection", card = true)
            click("Collection", card = true)
            assertEquals("", folders.current)
        } finally {
            scene.close()
        }
        assertNull(back)
    }
}
