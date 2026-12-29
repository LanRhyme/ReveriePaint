// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class GalleryFolderFeedbackSceneTest {
    private class Gallery : AutoCloseable {
        val folders = GalleryFolders()
        val messages = mutableListOf<String>()
        var artworks by mutableStateOf(listOf(HomeArtwork("a", "Lake", 2), HomeArtwork("b", "Tree", 1)))
        var selecting = false
        val panel = Panel(920, 700) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                HomeGallery(
                    artworks, { null }, { _, _ -> fail("Unexpected open") }, {}, {},
                    folders = folders, onForget = { fail("Unexpected removal") },
                    onMessage = { messages.add(it) }, onSelectionModeChange = { selecting = it },
                    skipEntrance = true,
                )
            }
        }

        fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

        fun action(value: String): () -> Boolean {
            val node = assertNotNull(panel.findControl {
                it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == value } == true ||
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
            }, value)
            val clickable = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
            return assertNotNull(clickable.config[SemanticsActions.OnClick].action)
        }

        fun click(id: StringResource) = click(label(id))
        fun click(value: String) {
            assertTrue(action(value)())
            panel.settleDialog()
        }

        fun move(vararg names: String) {
            click(Res.string.gallery_select)
            for (name in names) click(name)
            click(Res.string.common_move)
        }

        override fun close() = panel.close()
    }

    @Test fun creationAndMovingInBothDirectionsReportExactlyOnce() = Gallery().use { ui ->
        ui.click(Res.string.common_more)
        ui.click(Res.string.gallery_new_stack)
        ui.panel.type("  Sketches  ")
        ui.click(Res.string.common_create)
        assertEquals(setOf("Sketches"), ui.folders.folders)
        val created = ui.label(Res.string.gallery_toast_stack_created, "Sketches")
        assertEquals(listOf(created), ui.messages)

        ui.move("Lake")
        ui.click("Sketches")
        assertEquals("Sketches", ui.folders.membership["a"])
        assertFalse(ui.selecting)
        ui.folders.enter("Sketches")
        ui.panel.settleDialog()
        ui.move("Lake")
        ui.click(Res.string.home_dialog_move_to_root)
        assertTrue(ui.folders.membership.isEmpty())
        assertFalse(ui.selecting)
        assertEquals(
            listOf(
                created,
                ui.label(Res.string.home_toast_moved_to_folder, "Sketches"),
                ui.label(Res.string.home_toast_moved_to_root),
            ),
            ui.messages,
        )
    }

    @Test fun staleDestinationFailsAndDismissesSelection() = Gallery().use { ui ->
        ui.folders.create("Sketches")
        ui.panel.settleDialog()
        ui.move("Lake")
        val move = ui.action("Sketches")
        ui.folders.restore(emptyList(), emptyMap())
        assertTrue(move())
        ui.panel.settleDialog()
        assertTrue(ui.folders.membership.isEmpty())
        assertEquals(listOf(ui.label(Res.string.gallery_move_failed)), ui.messages)
        assertFalse(ui.selecting)
    }

    @Test fun dismissedCreateActionCannotAffectAReopenedFolder() = Gallery().use { ui ->
        ui.folders.create("Sketches")
        ui.panel.settleDialog()
        ui.click(Res.string.common_more)
        ui.click(Res.string.gallery_new_stack)
        val create = ui.action(ui.label(Res.string.common_create))
        ui.folders.enter("Sketches")
        ui.panel.settleDialog()
        ui.folders.up()
        ui.panel.settleDialog()
        create()
        ui.panel.settleDialog()
        assertEquals(setOf("Sketches"), ui.folders.folders)
        assertTrue(ui.messages.isEmpty())
    }

    @Test fun missingItemCancelsCreatingADestinationForTheWholeBatch() = Gallery().use { ui ->
        ui.move("Lake", "Tree")
        ui.click(Res.string.gallery_new_stack)
        val create = ui.action(ui.label(Res.string.common_create))
        ui.artworks = ui.artworks.take(1)
        ui.panel.settleDialog()
        assertFalse(ui.selecting)
        assertEquals(listOf(ui.label(Res.string.gallery_move_failed)), ui.messages)
        create()
        ui.panel.settleDialog()
        assertTrue(ui.folders.folders.isEmpty())
        assertTrue(ui.folders.membership.isEmpty())
        assertEquals(1, ui.messages.size)
    }

    @Test fun duplicateNameKeepsMovePendingAndOnlySuccessfulRetryAnnouncesCreation() = Gallery().use { ui ->
        ui.folders.create("Sketches")
        ui.panel.settleDialog()
        ui.move("Lake")
        ui.click(Res.string.gallery_new_stack)
        ui.panel.type("Sketches")
        ui.click(Res.string.common_create)
        ui.panel.text(ui.label(Res.string.home_rename_error_folder_exists))
        assertTrue(ui.messages.isEmpty())
        assertTrue(ui.selecting)
        ui.panel.type("Studies")
        ui.click(Res.string.common_create)
        assertEquals(mapOf("a" to "Studies"), ui.folders.membership)
        assertFalse(ui.selecting)
        assertEquals(listOf(ui.label(Res.string.gallery_toast_stack_created, "Studies")), ui.messages)
    }
}
