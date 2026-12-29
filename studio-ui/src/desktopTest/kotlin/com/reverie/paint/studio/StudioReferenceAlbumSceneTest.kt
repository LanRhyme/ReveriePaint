// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.MAX_REFERENCE_IMAGES
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioReferenceAlbumSceneTest {
    private fun image(name: String) = ReferenceImage(name, ImageBitmap(4, 4))
    private val a = image("Sea.png")
    private val b = image("Sky.png")
    private val c = image("Sun.png")
    private var confirmed: List<ReferenceImage>? = null
    private var pickerSelection: List<ReferenceImage>? = null
    private var dismissed = false

    private fun album(images: List<ReferenceImage>, initial: List<ReferenceImage> = images) =
        Panel(650, 790) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingReferenceAlbum(
                    images, { dismissed = true }, { confirmed = it }, { pickerSelection = it }, initial,
                )
            }
        }.apply { settleDialog() }

    private fun Panel.tile(image: ReferenceImage) = control {
        it.getOrNull(SemanticsProperties.ContentDescription)?.contains(image.name) == true
    }

    private fun Panel.toggle(image: ReferenceImage) {
        val point = tile(image).boundsInRoot.center
        click(point.x, point.y)
        settleDialog()
    }

    private fun Panel.count(expected: Int) {
        text(runBlocking { getString(Res.string.reference_album_selected_count, expected) })
    }

    @Test fun emptyReferenceOffersTheAlbumDirectly() {
        var opens = 0
        Panel(260, 190) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingReferenceAddImage { opens++ }
            }
        }.use { ui ->
            ui.click(Res.string.reference_add_image)
            assertEquals(1, opens)
        }
    }

    @Test fun selectionPinsInClickOrderAndRemovingFromTheStripLeavesTheGridIntact() {
        album(listOf(a, b, c), listOf(b, b)).use { ui ->
            ui.count(1)
            assertTrue(ui.tile(b).boundsInRoot.left < ui.tile(a).boundsInRoot.left)
            ui.toggle(c)
            ui.count(2)
            ui.click(Res.string.common_delete)
            ui.settleDialog()
            ui.count(1)
            assertTrue(ui.tile(c).boundsInRoot.left < ui.tile(b).boundsInRoot.left)
            ui.toggle(a)
            ui.click(Res.string.common_confirm)
            assertEquals(listOf(c, a), confirmed)
            assertFalse(dismissed)
        }
    }

    @Test fun returningFromFilesKeepsUnselectedCandidatesAndOnlyConfirmCommits() {
        val original = listOf(a, b)
        album(original).use { ui ->
            ui.toggle(a)
            ui.click(Res.string.reference_album_system_picker)
            assertEquals(listOf(b), pickerSelection)
            assertNull(confirmed)
        }
        album(original + c, assertNotNull(pickerSelection) + c).use { ui ->
            ui.count(2)
            ui.toggle(a)
            ui.count(3)
            ui.click(Res.string.common_close)
            assertTrue(dismissed)
            assertNull(confirmed)
            assertEquals(listOf(a, b), original)
        }
    }

    @Test fun clearingTheStripAllowsAnExplicitEmptyConfirmation() {
        album(listOf(a, b)).use { ui ->
            ui.click(Res.string.reference_album_clear_all)
            ui.settleDialog()
            ui.count(0)
            assertNull(confirmed)
            ui.click(Res.string.common_confirm)
            assertEquals(emptyList(), confirmed)
        }
    }

    @Test fun fullAlbumShowsTheLimitUntilTheUserFreesASlot() {
        val images = List(MAX_REFERENCE_IMAGES + 1) { image("frame-$it.png") }
        album(images).use { ui ->
            ui.count(MAX_REFERENCE_IMAGES)
            ui.click(Res.string.reference_album_system_picker)
            ui.text(runBlocking { getString(Res.string.reference_album_max_hint) })
            assertNull(pickerSelection)
            ui.toggle(images.first())
            ui.click(Res.string.reference_album_system_picker)
            assertEquals(images.drop(1).dropLast(1), pickerSelection)
        }
    }
}
