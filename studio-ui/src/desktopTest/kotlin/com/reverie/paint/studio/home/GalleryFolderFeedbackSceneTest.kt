// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class GalleryFolderFeedbackSceneTest {
    private class Gallery(files: GalleryFileActions? = null) : AutoCloseable {
        val folders = GalleryFolders()
        val messages = mutableListOf<String>()
        var artworks by mutableStateOf(listOf(HomeArtwork("a", "Lake", 2), HomeArtwork("b", "Tree", 1)))
        var selecting = false
        var back: (() -> Unit)? = null
        val panel = Panel(920, 700) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                HomeGallery(
                    artworks, { null }, { _, _ -> fail("Unexpected open") }, {}, {},
                    folders = folders, onForget = { fail("Unexpected removal") },
                    onMessage = { messages.add(it) }, onSelectionModeChange = { selecting = it },
                    skipEntrance = true, files = files, registerBack = { back = it },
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

    @Test fun filteredFolderKeepsTheQueryUntilBackForCardAndMenuNavigation() {
        for (menu in listOf(false, true)) Gallery().use { ui ->
            val album = "Lake views"
            ui.folders.restore(listOf(album), mapOf("a" to album, "b" to album))
            ui.panel.settleDialog()
            ui.click(Res.string.common_search)
            ui.panel.type("lak")
            ui.panel.settleDialog()
            val tile = generateSequence(ui.panel.text(album)) { it.parent }
                .last { SemanticsActions.OnClick in it.config }
            if (menu) {
                assertTrue(tile.config[SemanticsActions.OnLongClick].action?.invoke() == true)
                ui.panel.settleDialog()
                ui.click(Res.string.gallery_action_open_stack)
            } else {
                assertTrue(tile.config[SemanticsActions.OnClick].action?.invoke() == true)
                ui.panel.settleDialog()
            }
            assertEquals(album, ui.folders.current)
            ui.panel.control { it.getOrNull(SemanticsProperties.EditableText)?.text == "lak" }
            ui.panel.text("Lake")
            assertNull(ui.panel.findControl {
                it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Tree" } == true
            })
            assertNotNull(ui.back).invoke()
            ui.panel.settleDialog()
            assertEquals(album, ui.folders.current)
            ui.panel.text("Tree")
            assertNull(ui.panel.findControl { SemanticsActions.SetText in it })
            assertNotNull(ui.back).invoke()
            ui.panel.settleDialog()
            assertEquals("", ui.folders.current)
        }
    }

    @Test fun renameChecksFollowTheCurrentInputAndSubmissionStillHandlesALateCollision() {
        val waiting = CompletableDeferred<GalleryFolderError?>()
        val submitted = mutableListOf<String>()
        var complete: ((GalleryFolderError?) -> Unit)? = null
        val files = GalleryFileActions(
            rename = { _, name, done ->
                submitted.add(name)
                complete = done
            },
            validateRename = { _, name ->
                when (name) {
                    "a/b" -> GalleryFolderError.Invalid
                    "Tree" -> GalleryFolderError.Exists
                    "Slow" -> waiting.await()
                    else -> null
                }
            },
            duplicate = { fail("Unexpected duplication") }, copyPath = { fail("Unexpected copy") },
        )
        Gallery(files).use { ui ->
            fun checkInput(name: String, enabled: Boolean) {
                ui.panel.type(name)
                ui.panel.settleDialog()
                val confirm = ui.panel.text(ui.label(Res.string.common_confirm))
                val button = generateSequence(confirm) { it.parent }.first { SemanticsActions.OnClick in it.config }
                assertEquals(enabled, SemanticsProperties.Disabled !in button.config, name)
            }
            ui.click("Lake")
            checkInput(" ", false)
            checkInput("a/b", false)
            ui.panel.text(ui.label(Res.string.gallery_rename_invalid_file))
            checkInput("Tree", false)
            ui.panel.text(ui.label(Res.string.home_rename_error_project_exists))
            checkInput("Slow", false)
            checkInput("  River  ", true)
            waiting.complete(GalleryFolderError.Exists)
            ui.panel.settleDialog()
            assertTrue(submitted.isEmpty())
            ui.click(Res.string.common_confirm)
            assertEquals(listOf("River"), submitted)
            assertNotNull(complete).invoke(GalleryFolderError.Exists)
            ui.panel.settleDialog()
            ui.panel.text(ui.label(Res.string.home_rename_error_project_exists))
            checkInput("Falls", true)
            ui.click(Res.string.common_confirm)
            assertNotNull(complete).invoke(null)
            ui.panel.settleDialog()
            assertEquals(listOf("River", "Falls"), submitted)
            assertNull(ui.panel.findControl { SemanticsActions.SetText in it })
        }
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
