// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals

class BrushGroupsTest {
    @Test
    fun ambiguousNamesUseTheSamePriorityForBothLibraries() {
        assertEquals(BrushGroupIds.ERASER, inferBrushGroup("Airbrush_eraser"))
        assertEquals(BrushGroupIds.INK, inferBrushGroup("d)_Ink_pen_(mypaint)"))
        assertEquals(BrushGroupIds.WATERCOLOR, inferBrushGroup("Basic_wet"))
        assertEquals(BrushGroupIds.BLEND, inferBrushGroup("Smudge_textured"))
        assertEquals(BrushGroupIds.BASIC, inferBrushGroup(""))
        assertEquals(BrushGroupIds.PINNED + BrushGroupIds.CATEGORIES, BrushGroupIds.BUILT_IN.toList())
    }
}
