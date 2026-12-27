// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.EncloseFillRegionMode
import com.reverie.paint.model.LayerSampling
import kotlin.test.*

class EncloseFillOptionsTest {
    @Test fun androidDefaultsAndGapAreIndependentOfBucketFill() {
        val defaults = EncloseFillOptions(
            16, LayerSampling.ALL, 0, 0, 4, EncloseFillRegionMode.ALL, 0xFF000000.toInt(), false, false,
        )
        assertEquals(defaults, EncloseFillOptions())
        val valid = defaults.copy(closeGap = 32, sampleLayers = LayerSampling.REFERENCE)
        assertSame(valid, valid.normalized())
        assertEquals(defaults.copy(closeGap = 32), valid.normalized(allowReference = false))
        assertEquals(
            EncloseFillOptions(1, LayerSampling.ALL, 32, 32, 32),
            EncloseFillOptions(-1, 89, Int.MAX_VALUE, 67, 200).normalized(),
        )
        assertEquals(
            EncloseFillOptions(100, LayerSampling.CURRENT, -16, 0, 0),
            EncloseFillOptions(145, LayerSampling.CURRENT, -50, -78, Int.MIN_VALUE).normalized(),
        )
    }

    @Test fun savedModeIdsAreDistinctFromKritaMethodsAndPreserveTheTarget() {
        val methods = listOf(0, 2, 1, 4)
        assertEquals(methods, EncloseFillRegionMode.entries.map { it.methodValue })
        for ((id, mode) in EncloseFillRegionMode.entries.withIndex()) {
            assertEquals(mode, EncloseFillRegionMode.fromId(id))
            val settings = EncloseFillOptions(
                regionMode = mode, specificColor = 0x80A0B0C0.toInt(), erase = true, includeContour = true,
            )
            assertEquals(settings.copy(tolerance = 1), settings.copy(tolerance = 0).normalized())
        }
        assertEquals(EncloseFillRegionMode.ALL, EncloseFillRegionMode.fromId(-1))
    }
}
