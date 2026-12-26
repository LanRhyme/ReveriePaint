// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.MixingCommand.*
import kotlin.test.*

class StudioMixingBatchTest {
    @Test fun packsTheSameCommandsAndRgb24ValuesAsAndroid() {
        val batch = MixingBatch()
        batch.append(Paint, 12f, 13f, 3f, 0x80345678.toInt(), true)
        batch.append(Finish, 78f, 13f, 3f, 0, false)
        batch.append(Pick, 24f, 13f, 56f, -1, false)
        assertEquals(3, batch.count)
        assertContentEquals(
            floatArrayOf(
                1f, 12f, 13f, 3f, 0x345678.toFloat(), 1f,
                4f, 78f, 13f, 3f, 0f, 0f,
                9f, 24f, 13f, 56f, 0xFFFFFF.toFloat(), 0f,
            ),
            batch.data.copyOf(18),
        )
    }

    @Test fun overloadCoalescesMotionButPreservesLatestPointReleaseAndUndo() {
        val batch = MixingBatch()
        batch.append(Blend, 0f, 0f, 15f, 0, true)
        repeat(5000) { batch.append(Move, it.toFloat(), 0f, 15f, 0, true) }
        batch.append(Finish, 256f, 0f, 15f, 0, true)
        batch.append(Undo, 0f, 0f, 15f, 0, true)
        assertTrue(batch.count <= 256)
        val tail = (batch.count - 3) * 6
        assertEquals(2f, batch.data[0])
        assertEquals(3f, batch.data[tail])
        assertEquals(4999f, batch.data[tail + 1])
        assertEquals(4f, batch.data[tail + 6])
        assertEquals(7f, batch.data[tail + 12])
    }

    @Test fun anOverflowOfDiscreteCommandsCancelsAnyUnfinishedStroke() {
        val batch = MixingBatch()
        repeat(256) { batch.append(Paint, 1f, 2f, 24f, -1, true) }
        batch.append(Clear, 0f, 0f, 24f, 0, true)
        assertEquals(2, batch.count)
        assertEquals(5f, batch.data[0])
        assertEquals(6f, batch.data[6])
    }
}
