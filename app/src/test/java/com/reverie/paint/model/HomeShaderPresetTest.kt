/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeShaderPresetTest {
    @Test
    fun `fromKey resolves known presets and falls back to watercolor aurora`() {
        assertEquals(HomeShaderPreset.WATERCOLOR_AURORA, HomeShaderPreset.fromKey("WATERCOLOR_AURORA"))
        assertEquals(HomeShaderPreset.SOFT_STARDUST, HomeShaderPreset.fromKey("SOFT_STARDUST"))
        assertEquals(HomeShaderPreset.PAPER_RIPPLE, HomeShaderPreset.fromKey("PAPER_RIPPLE"))
        assertEquals(HomeShaderPreset.WATERCOLOR_AURORA, HomeShaderPreset.fromKey(null))
        assertEquals(HomeShaderPreset.WATERCOLOR_AURORA, HomeShaderPreset.fromKey("UNKNOWN"))
    }
}
