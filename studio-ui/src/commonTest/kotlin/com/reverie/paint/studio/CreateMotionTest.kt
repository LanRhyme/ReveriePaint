// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.create.CanvasPresetItem
import com.reverie.paint.studio.create.CreatePane
import com.reverie.paint.studio.create.paperForPreview

import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.Test

class CreateMotionTest {
    private val card = CanvasPresetItem("a", "A", width = 640, height = 480, isCustom = true)
    private val duplicate = card.copy(id = "b")
    private val presets = listOf(card, duplicate)

    @Test fun aCustomSizeHasADepartureEvenBeforeSavingCreatesItsFirstMatchingCard() {
        assertTrue(CreatePane.Inspector.linksPaper(wide = false, hasSelectedPaper = false))
        assertTrue(CreatePane.Presets.linksPaper(wide = false, hasSelectedPaper = true))
        assertFalse(CreatePane.Presets.linksPaper(wide = false, hasSelectedPaper = false))
    }

    @Test fun templatesAndSideBySidePanesNeverTakeOverThePreview() {
        assertFalse(CreatePane.Templates.linksPaper(wide = false, hasSelectedPaper = true))
        for (pane in CreatePane.entries) {
            assertFalse(pane.linksPaper(wide = true, hasSelectedPaper = true))
        }
    }

    @Test fun theLastTappedCardOwnsTheFlightEvenWhenTwoPresetsHaveIdenticalDimensions() {
        assertSame(duplicate, presets.paperForPreview("b", 640, 480, 300, false))
        assertSame(card, presets.paperForPreview("a", 640, 480, 300, false))
    }

    @Test fun missingSelectionFallsBackOnlyToAMatchingCardInThisSection() {
        assertSame(card, presets.paperForPreview("removed", 640, 480, 300, false))
        assertSame(card, presets.paperForPreview(null, 640, 480, 300, false))
        assertNull(emptyList<CanvasPresetItem>().paperForPreview("a", 640, 480, 300, false))
    }

    @Test fun editedDimensionsResolutionAndTypeCannotFlyBackToAStalePreset() {
        assertNull(presets.paperForPreview("a", 480, 640, 300, false))
        assertNull(presets.paperForPreview("a", 640, 480, 150, false))
        assertNull(presets.paperForPreview("a", 640, 480, 300, true))
        assertNull(presets.paperForPreview("a", 0, 0, 0, false))
    }

    @Test fun aBuiltInInfiniteCanvasStillRepresentsAResizedFrameButASavedFrameStaysExact() {
        val infinite = card.copy(isCustom = false, isInfinite = true)
        val saved = duplicate.copy(isInfinite = true)
        assertSame(infinite, listOf(infinite).paperForPreview(null, 1280, 960, 72, true))
        assertNull(listOf(saved).paperForPreview("b", 1280, 960, 72, true))
        assertSame(saved, listOf(saved).paperForPreview("b", 640, 480, 300, true))
    }
}
