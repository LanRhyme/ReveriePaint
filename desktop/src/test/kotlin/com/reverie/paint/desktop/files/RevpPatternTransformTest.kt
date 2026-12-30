// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.importPatternGenerator
import kotlin.test.*

class RevpPatternTransformTest {
    @AfterTest fun close() = Core.closeDocument()

    @Test fun measuredPngPixelsMatchNativeEditsAcrossPartialAndOffCanvasPeriods() {
        importPatternGenerator(9, 7)
        assertTrue(Core.setFillLayerPattern(1, 4, 3, IntArray(12) { 0x20003000 * it }))
        fun check(transform: RevpPatternTransform, dx: Int = 0, dy: Int = 0, apply: () -> Boolean) {
            val image = transform.bitmap(Core.info(), 1, dx, dy)
            assertTrue(apply())
            val node = Core.info().layers[1].node
            assertEquals(image.width, node.patternWidth)
            assertEquals(image.height, node.patternHeight)
            assertContentEquals(
                image.getRGB(0, 0, image.width, image.height, null, 0, image.width),
                Core.fillLayerPattern(1),
            )
        }
        check(RevpPatternTransform.FlipX) { Core.flipCanvas(true) }
        check(RevpPatternTransform.FlipY) { Core.flipCanvas(false) }
        check(RevpPatternTransform.Clockwise) { Core.rotateCanvas(true) }
        check(RevpPatternTransform.Counterclockwise) { Core.rotateCanvas(false) }
        check(RevpPatternTransform.Shift, -5, -4) { Core.cropCanvas(5, 4, 2, 2) }
        check(RevpPatternTransform.Shift, 5, 7) { Core.resizeCanvas(11, 13, 5, 7) }
    }
}
