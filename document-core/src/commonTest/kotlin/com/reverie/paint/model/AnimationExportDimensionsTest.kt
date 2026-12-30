// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.Test
import kotlin.test.assertEquals

class AnimationExportDimensionsTest {
    @Test fun alignsVideoToFullBlocksBeforeApplyingTheEncoderLimits() {
        fun size(w: Int, h: Int, scale: Float = 1f) = AnimationExportModel.exportDimensions(w, h, scale, "MP4")
        assertEquals(16 to 16, size(0, 1))
        assertEquals(1920 to 1072, size(1921, 1081))
        assertEquals(3840 to 2160, size(7680, 4320))
        assertEquals(1200 to 2160, size(4320, 7680))
        assertEquals(960 to 528, size(1920, 1080, .5f))
    }

    @Test fun appliesTheSameResolutionCapsDuringReplayAndAnimationExport() {
        fun size(w: Int, h: Int, fmt: String = "gif", scale: Float = 1f) =
            AnimationExportModel.exportDimensions(w, h, scale, fmt)
        assertEquals(1920 to 960, size(4096, 2048, "Gif"))
        assertEquals(1920 to 3840, size(4096, 8192, "ZIP"))
        assertEquals(1920 to 3840, size(4096, 8192, "webp"))
        assertEquals(101 to 50, size(201, 99, scale = .5f))
        assertEquals(82 to 47, size(820, 470, scale = 0f))
        assertEquals(123 to 456, size(123, 456, scale = Float.NaN))
        assertEquals(2 to 2, size(0, -1, "zip"))
    }
}
