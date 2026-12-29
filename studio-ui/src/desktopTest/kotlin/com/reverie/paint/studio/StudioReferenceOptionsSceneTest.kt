// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioReferenceOptionsSceneTest {
    private val state = StudioState()
    private var opened = 0

    private fun panel() = Panel(520, 710) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            Box(Modifier.fillMaxSize()) {
                ReferenceOptions(state) {
                    assertFalse(state.showNavigator)
                    opened++
                }
            }
        }
    }

    private fun Panel.item(label: StringResource) = runBlocking {
        val value = getString(label)
        findControl { it.getOrNull(SemanticsProperties.Text)?.any { word -> word.text == value } == true }
    }

    private fun Panel.selected(label: StringResource) =
        generateSequence(assertNotNull(item(label))) { it.parent }.firstNotNullOf {
            it.config.getOrNull(SemanticsProperties.Selected)
        }

    private fun Panel.choose(label: StringResource) {
        click(label)
        settleDialog()
    }

    @Test fun imageTogglesStayOpenAndClearOnlyAffectsTheReference() {
        val reference = state.reference
        reference.install("Sketch.png", ImageBitmap(2, 2))
        reference.picture = reference.picture.copy(rotation = 90f)
        reference.navigator = reference.navigator.copy(rotation = 45f)
        state.viewport.rotateQuarter(true)
        val original = state.viewport.view
        panel().use { ui ->
            ui.choose(Res.string.common_settings)
            assertNull(ui.item(Res.string.reference_show_viewport))
            assertNull(ui.item(Res.string.reference_center_preview))
            assertNull(ui.item(Res.string.reference_import_legacy))
            assertFalse(ui.selected(Res.string.reference_grayscale))
            ui.choose(Res.string.reference_grayscale)
            assertTrue(reference.grayscale)
            assertTrue(ui.selected(Res.string.reference_grayscale))
            ui.choose(Res.string.reference_flip_h)
            assertTrue(reference.flipped)
            assertTrue(ui.selected(Res.string.reference_flip_h))
            assertTrue(ui.selected(Res.string.reference_allow_rotate))
            ui.choose(Res.string.reference_allow_rotate)
            assertFalse(state.referenceAllowRotation)
            assertFalse(ui.selected(Res.string.reference_allow_rotate))
            assertEquals(0f, reference.picture.rotation)
            assertEquals(0f, reference.navigator.rotation)
            ui.choose(Res.string.reference_clear_image)
            assertNull(reference.image)
            assertEquals(original, state.viewport.view)
            assertNull(ui.item(Res.string.reference_grayscale))
        }
    }

    @Test fun canvasShowsViewportAndCenterAndReturnsToImageBeforeChoosingAFile() {
        state.showNavigator = true
        val reference = state.reference
        reference.navigator = reference.navigator.copy(zoom = 2f, rotation = 45f, panX = 42f, panY = -12f)
        reference.picture = reference.picture.copy(rotation = 90f)
        val imageView = reference.picture
        panel().use { ui ->
            ui.choose(Res.string.common_settings)
            assertTrue(ui.selected(Res.string.reference_show_viewport))
            ui.choose(Res.string.reference_show_viewport)
            assertFalse(state.referenceShowViewport)
            assertFalse(ui.selected(Res.string.reference_show_viewport))
            ui.choose(Res.string.reference_center_preview)
            assertEquals(referenceIdentity.copy(zoom = 2f), reference.navigator)
            assertEquals(imageView, reference.picture)
            assertNull(ui.item(Res.string.reference_show_viewport))
            ui.choose(Res.string.common_settings)
            assertFalse(ui.selected(Res.string.reference_show_viewport))
            ui.choose(Res.string.reference_add_image)
            assertEquals(1, opened)
            assertFalse(state.showNavigator)
            assertNull(ui.item(Res.string.reference_grayscale))
        }
    }

    @Test fun imageLoadPreventsConcurrentReplacementOrClearing() {
        val reference = state.reference
        reference.install("Sketch.png", ImageBitmap(2, 2))
        reference.loading = true
        panel().use { ui ->
            ui.choose(Res.string.common_settings)
            ui.choose(Res.string.reference_add_image)
            ui.choose(Res.string.reference_clear_image)
            assertEquals(0, opened)
            assertNotNull(reference.image)
            reference.loading = false
            ui.settleDialog()
            ui.choose(Res.string.reference_add_image)
            assertEquals(1, opened)
        }
    }
}
