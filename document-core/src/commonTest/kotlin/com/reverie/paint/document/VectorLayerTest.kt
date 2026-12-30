// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VectorLayerTest {
    private val limits = RasterLimits(64, 4096, 8, 32768, 128)
    private val vector = LayerNode(LayerKind.Vector)
    private val ink = RasterLayer("Ink", true, 255, node = vector)
    private val document = RasterDocument(32, 16, listOf(ink), 0)

    @Test fun projectionCanBeCopiedOrRasterizedButNotPaintedOver() {
        assertEquals(7, vector.kind.code)
        assertTrue(vector.vector && vector.rasterizable && vector.hasClipboardTarget)
        assertFalse(vector.paint || vector.independent || vector.supportsPixelEdits)
        assertTrue(vector.revpCompatible && vector.supportsTransparencyMask)
        assertTrue(RasterFormat.entries.all { it.hasLayerPixels(vector) })
        assertFalse(LayerBlend.Normal.canWritePsd(vector))
        assertFalse(LayerBlend.Normal.canWriteKra(vector))
        val masked = vector.copy(maskEnabled = true, maskSelected = true)
        assertTrue(masked.revpCompatible && masked.hasClipboardTarget)
        limits.validate(document.copy(layers = listOf(ink.copy(node = masked))))
    }

    @Test fun incompatibleFeaturesCannotBeAttachedToTheInkOrItsProjection() {
        val text = TypographyConfig(id = "title", text = "Text")
        for (bad in listOf(
            ink.copy(isBackground = true), ink.copy(alphaLocked = true),
            ink.copy(node = vector.copy(stroke = LayerStroke())),
            ink.copy(node = vector.copy(argument = 1)),
            ink.copy(node = vector.copy(textItems = listOf(text))),
            ink.copy(node = vector.copy(generatorColor = -1)),
            ink.copy(node = vector.copy(passThrough = true)),
            ink.copy(node = vector.copy(maskSelected = true)),
        )) assertFailsWith<ProjectFormatException> { limits.validate(document.copy(layers = listOf(bad))) }
    }

    @Test fun eachVectorRequiresBothItsOwnPngAndOneIndependentInkSource() {
        val png = RasterFormat.REVP.layerPath(1)
        fun check(source: LayerSource, format: RasterFormat = RasterFormat.REVP, doc: RasterDocument = document) =
            limits.validate(RasterProject(doc, listOf(source), editable = false), format)

        val binary = LayerSource(png, inkPath = revpInkPath(1))
        val legacy = LayerSource(png, inlineInk = byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0))
        check(binary)
        check(legacy)
        for (bad in listOf(
            LayerSource(png), binary.copy(path = ""), binary.copy(inkPath = png),
            binary.copy(inkPath = ""), legacy.copy(inlineInk = byteArrayOf()), legacy.copy(inkPath = binary.inkPath),
        )) assertFailsWith<ProjectFormatException> { check(bad) }
        assertFailsWith<ProjectFormatException> { check(legacy, RasterFormat.ORA) }
        val plain = document.copy(layers = listOf(ink.copy(node = LayerNode())))
        assertFailsWith<ProjectFormatException> { check(binary, doc = plain) }
        assertFailsWith<ProjectFormatException> { check(legacy, doc = plain) }
    }
}
