// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class TypographyModelTest {
    @Test
    fun newTextHasAnIndependentIdAndCopyRetainsTheEditingTarget() {
        val draft = TypographyConfig()
        assertEquals(draft.id, Uuid.parse(draft.id).toString())
        assertNotEquals(draft.id, TypographyConfig().id)
        assertEquals(draft.id, draft.copy(text = "墨", isVertical = true).id)
        assertEquals("bundled:lxgw_wenkai", draft.fontFamilyName)
        assertEquals(48f, draft.fontSize)
        assertEquals(400f, draft.boxWidth)
        assertEquals(0f, draft.boxHeight)
        assertTrue(draft.verticalRtl)
        assertTrue(draft.snapEnabled)
    }

    @Test
    fun hitsStayOnTheActiveTextLayerAndSkipHiddenOrLockedLayers() {
        fun candidates(current: Int) = TextLayerHitPolicy.candidateLayerIndicesForHitTest(
            layerCount = 5,
            currentLayerIndex = current,
            isCurrentLayerText = current != 0,
            isTextLayerAt = { it != 0 },
            isLockedAt = { it == 4 },
            isEffectivelyHiddenAt = { it == 2 },
        )
        assertEquals(listOf(3, 1), candidates(0))
        assertEquals(listOf(1), candidates(1))
        assertTrue(candidates(2).isEmpty())
        assertTrue(candidates(4).isEmpty())
    }

    @Test
    fun dragAndTapMarginsUseDocumentUnitsWithSeparateLimitsAtLowZoom() {
        assertEquals(6f, TextLayerHitPolicy.textHitMarginDocPx(2f, 2f))
        assertEquals(12f, TextLayerHitPolicy.activeTextBoxMoveMarginDocPx(2f, 2f))
        assertEquals(28f, TextLayerHitPolicy.textHitMarginDocPx(2f, 0f))
        assertEquals(48f, TextLayerHitPolicy.activeTextBoxMoveMarginDocPx(2f, 0f))
    }

    @Test
    fun switchingLayerResolvesDraftsExceptWhenTheEditStillTargetsTheCurrentLayer() {
        assertTrue(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, null, 7L, true))
        assertTrue(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, 2L, 7L, true))
        assertFalse(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, 7L, 7L, true))
        assertFalse(TextLayerHitPolicy.shouldCommitOrCancelOnLayerSwitch(true, null, 7L, false))
    }

    @Test
    fun nearestGuideWinsPerAxisWithCenterPreferredOnTies() {
        // Left at 11 is equally close to the margin at 10 and the centered position at 12.
        val result = TypographySnapHelper.calculateSnap(11f, 21f, 76f, 10f, 100, 40, 8f, 10f)
        assertEquals(12f, result.snappedLeft)
        assertEquals(20f, result.snappedTop)
        assertEquals(
            listOf(
                TypographySnapGuide(true, 50f, SnapGuideType.CENTER),
                TypographySnapGuide(false, 30f, SnapGuideType.MARGIN),
            ),
            result.guides,
        )
    }

    @Test
    fun invalidDimensionsAndDisabledThresholdLeavePositionUnchanged() {
        val unchanged = TypographySnapResult(1f, 2f, emptyList())
        assertEquals(unchanged, TypographySnapHelper.calculateSnap(1f, 2f, 0f, 30f, 60, 60))
        assertEquals(unchanged, TypographySnapHelper.calculateSnap(1f, 2f, 30f, 30f, 60, 0))
        assertEquals(unchanged, TypographySnapHelper.calculateSnap(1f, 2f, 30f, 30f, 60, 60, threshold = 0f))
    }
}
