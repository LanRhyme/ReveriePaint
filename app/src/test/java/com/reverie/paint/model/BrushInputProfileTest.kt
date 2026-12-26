// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.*
import org.junit.Test

class BrushInputProfileTest {
    private val empty = List<Double?>(9) { null }
    private val local = BrushInputProfile(useLocalSlots = true)

    @Test
    fun `all six modes retain independent filter parameters after reload`() {
        for (mode in BrushSmoothing.OFF..BrushSmoothing.PIXEL) {
            val smoothing = BrushSmoothing(
                mode, .17, StrokeFilterOptions(.2, .65, 9, 21.0, false, false, 1.8),
                5.0, 120.0, linked = false, pressure = false, scalable = false, tail = .3,
            )
            val profile = local.copy(smoothing = smoothing).edit(PresetSlider.FLOW, empty, 8, .4)
            assertEquals(profile, BrushInputProfile.decode(profile.encode()))
        }
    }

    @Test
    fun `only inherited basic smoothing combines global strength and streamline`() {
        val global = BrushSmoothing(strength = .6)
        assertEquals(.8, global.resolve(null, .8).strength, 0.0)
        assertSame(global, global.resolve(null, .2))
        val off = BrushSmoothing(BrushSmoothing.OFF)
        assertFalse(global.resolve(off, 1.0).enabled)
        assertSame(off, off.resolve(null, 1.0))
        val lighter = BrushSmoothing(strength = .1)
        assertSame(lighter, global.resolve(lighter, .9))
    }

    @Test
    fun `each slider inherits until edited and switching scope preserves saved slots`() {
        val size = PresetSlider.SIZE
        val global = empty.toMutableList().apply { this[3] = 14.0 }
        val first = local.edit(size, global, -1, 4.157)
        assertNull(global[0])
        global[3] = 18.0
        assertEquals(14.0, first.slots(size, global)[3])
        assertEquals(4.16, first.slots(size, global)[0])
        assertSame(global, first.slots(PresetSlider.FLOW, global))
        val second = first.edit(size, global, 0, 30.0)
        assertEquals(4.16, first.slots(size, global)[0])
        val disabled = second.copy(useLocalSlots = false)
        assertSame(global, disabled.slots(size, global))
        val restored = BrushInputProfile.decode(disabled.encode()).copy(useLocalSlots = true)
        assertEquals(second, restored)
    }

    @Test
    fun `deleting final inherited slot stays empty after reload and smoothing reset`() {
        val global = empty.toMutableList().apply { this[8] = .6 }
        val profile = local.copy(smoothing = BrushSmoothing()).edit(PresetSlider.OPACITY, global, 8, null)
        val reset = BrushInputProfile.decode(profile.copy(smoothing = null).encode())
        assertNull(reset.smoothing)
        assertEquals(empty, reset.slots(PresetSlider.OPACITY, global))
        assertEquals(.6, global[8])
    }

    @Test
    fun `save current replaces first when full and invalid edits are ignored`() {
        val slider = PresetSlider.FLOW
        val full = List(9) { .7 }
        assertEquals(.25, editPresetSlots(slider, full, -1, .25)!![0])
        assertNull(editPresetSlots(slider, full, 9, .3))
        assertNull(editPresetSlots(slider, full, -1, null))
        assertNull(editPresetSlots(slider, full, 0, Double.NaN))
        assertNull(editPresetSlots(slider, full, 0, 1.2))
    }

    @Test
    fun `invalid data falls back without discarding valid fields`() {
        assertEquals(BrushInputProfile(), BrushInputProfile.decode("{"))
        val raw = """{"smoothing":{"mode":9},"use_local_slots":true,"flow":[0]}"""
        assertEquals(local, BrushInputProfile.decode(raw))
        val filters = """{"mode":2,"min_distance":500,"max_distance":3,"tail":"NaN","stroke_mass":-1}"""
        val value = BrushInputProfile.decode("""{"smoothing":$filters}""").smoothing!!
        assertEquals(300.0, value.maxDistance, 0.0)
        assertEquals(.5, value.tail, 0.0)
        assertEquals(0.0, value.options.mass, 0.0)
    }

    @Test
    fun `new stroke resets filter history across mode changes and long strokes`() {
        val session = StrokeSmoothingSession()
        for (mode in listOf(2, 3, 4, 5, 1, 0)) {
            session.activeSmoothing = BrushSmoothing(mode, strength = .8)
            session.beginStrokeSmoothing(.5f, .5f, .2, 0.0, 0.0, 0.0, 1L)
            assertEquals(.5f, session.smoothedStrokeX, 0f)
            repeat(160) {
                val x = it + 1.5f
                session.smoothStrokeSample(x, .5f, .7, 0.0, 0.0, 0.0, it * 4L + 5, 4L, 1f, 1.0)
                assertTrue(session.smoothedStrokeX.isFinite())
                if (mode == 0) assertEquals(x, session.smoothedStrokeX, 0f)
            }
            assertTrue(session.smoothedStrokeX > .5f)
        }
    }
}
