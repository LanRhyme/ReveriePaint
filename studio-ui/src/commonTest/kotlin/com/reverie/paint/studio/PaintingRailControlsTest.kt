// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.workspace.StudioTopAction
import kotlin.test.*

class PaintingRailControlsTest {
    @Test fun logarithmicSizeMappingIsReversibleAndSafeAtEngineLimits() {
        val scale = BrushSizeScale(.5, 512.0)
        assertEquals(16.0, scale.size(.5f), .0001)
        for (size in listOf(.5, 1.25, 8.0, 44.2, 512.0)) {
            assertEquals(size, scale.size(scale.fraction(size)), .0001)
        }
        assertEquals(.5, scale.size(Float.NaN))
        assertEquals(0f, scale.fraction(Double.NaN))
        assertEquals(1f, scale.fraction(999.0))
        assertEquals(4.0, BrushSizeScale(4.0, 1.0).size(1f))
    }

    @Test fun toolbarHasAllAndroidCommandsInOrderIncludingVerticalFlipAndViewLock() {
        assertEquals(StudioTopAction.entries.map { it.id }, studioButtons.keys.toList())
        assertEquals(Command.FlipVertical, studioButtons.getValue(StudioTopAction.FLIP_V.id).action)
        assertEquals(Command.LockView, studioButtons.getValue(StudioTopAction.LOCK_VIEW.id).action)
    }
}
