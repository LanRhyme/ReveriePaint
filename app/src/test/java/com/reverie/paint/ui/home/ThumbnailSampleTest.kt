// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbnailSampleTest {
    @Test
    fun `template edges round up to avoid exceeding the decode budget`() {
        for ((edge, sample) in listOf(0 to 1, 512 to 1, 513 to 2, 1024 to 2, 1025 to 4, Int.MAX_VALUE to 4194304)) {
            assertEquals(sample, thumbnailSampleSize(edge, template = true))
        }
    }

    @Test
    fun `gallery keeps the tablet resolution threshold`() {
        assertEquals(1, thumbnailSampleSize(1535, template = false))
        assertEquals(2, thumbnailSampleSize(1536, template = false))
        assertEquals(4, thumbnailSampleSize(4096, template = false))
    }
}
