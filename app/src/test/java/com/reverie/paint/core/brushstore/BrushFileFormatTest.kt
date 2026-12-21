/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrushFileFormatTest {
    private fun warnings(vararg names: String) = BrushFileFormat.warnings(names.map(BrushFileFormat::of))

    @Test
    fun `native presets and bundles never need confirmation`() {
        assertTrue(warnings("a.kpp", "b.MyB", "c.BUNDLE").isEmpty())
    }

    @Test
    fun `mixed selections warn once per non-native format in selection order`() {
        assertEquals(
            listOf(
                BrushFileFormat.PHOTOSHOP, BrushFileFormat.GIMP, BrushFileFormat.GIMP_PIPE,
                BrushFileFormat.PNG, BrushFileFormat.ZIP,
            ),
            warnings("a.kpp", "b.ABR", "c.gbr", "d.abr", "e.GIH", "tip.png", "f.bundle", "brushes.myb.zip"),
        )
    }

    @Test
    fun `unsupported files are not offered as compatible imports`() {
        for (name in listOf("pen.sut", "pen.brush", "pen.brushset", "pen.abr.txt", "abr", "")) {
            assertEquals(BrushFileFormat.UNKNOWN, BrushFileFormat.of(name))
            assertTrue(warnings(name).isEmpty())
        }
    }
}
