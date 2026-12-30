// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RasterProjectTest {
    private val limits = RasterLimits(8192, 16_777_216, 128, 67_108_864, 1024, setOf("normal", "multiply"))

    @Test
    fun `all adjustment parameter bounds round trip and invalid data cannot enter a project`() {
        for (filter in LayerAdjustment.entries) {
            for (values in listOf(filter.defaults, filter.ranges.map { it.first }, filter.ranges.map { it.last })) {
                val code = filter.encode(values)
                assertEquals(filter, LayerAdjustment.decode(code))
                assertEquals(values, filter.values(code))
            }
        }
        assertFailsWith<IllegalArgumentException> { LayerAdjustment.Threshold.encode(listOf(0)) }
        assertFailsWith<IllegalArgumentException> { LayerAdjustment.Balance.encode(listOf(0, 0)) }
        val invalid = listOf(
            0, -1, 0x03ffffff, 0x09ffffff, 0x13000000, 0x37ffffff, 0x20ffffff, 0x06010001, 0x11210000, 0x0100ffff,
            0x07000200, 0x0a650000, 0x14020000, 0x23000000, 0x5fffffff, 0x7fffffff,
            0x0e00ff04, 0x181e3201, 0x83e700ff.toInt(), 0x8750ff00.toInt(), 0xf53100ff.toInt(),
            0x844c1010.toInt(), 0xb039ff3d.toInt(), 0xa71000ff.toInt(), 0xa710ff1e.toInt(),
        )
        for (code in invalid) {
            val node = LayerNode(LayerKind.Adjustment, argument = code)
            val layer = RasterLayer("Filter", true, 255, node = node)
            assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
                limits.validate(RasterDocument(1, 1, listOf(layer), 0))
            }.issue)
        }
    }

    @Test
    fun `gamma codes keep every legacy step and round trip four decimal places`() {
        val levels = LayerAdjustment.Levels
        val exposure = LayerAdjustment.Exposure
        assertEquals(0x0e00ff32, levels.encode())
        assertEquals(0x181e3200, exposure.encode())
        assertEquals(0x844c00ff.toInt(), levels.encode(listOf(0, 255, 1_100)))
        assertEquals(0xb039ff1e.toInt(), exposure.encode(listOf(0, 12_345)))
        for (step in 5..150) {
            val old = 0x0e20a000 or step
            assertEquals(listOf(32, 160, step * 200), levels.values(old))
            assertEquals(old, levels.encode(levels.values(old)))
            if (step >= 10) {
                val oldExposure = 0x18280000 or (step shl 8)
                assertEquals(listOf(10, step * 200), exposure.values(oldExposure))
                assertEquals(oldExposure, exposure.encode(exposure.values(oldExposure)))
            }
        }
        for (filter in listOf(levels, exposure)) {
            for (gamma in filter.ranges.last()) {
                val values = if (filter == levels) listOf(254, 255, gamma) else listOf(-30, gamma)
                val code = filter.encode(values)
                assertEquals(gamma % 200 != 0, code < 0)
                assertEquals(filter, LayerAdjustment.decode(code))
                assertEquals(values, filter.values(code))
            }
        }
    }

    @Test
    fun `black and white points remain ordered while adjusting levels`() {
        val levels = LayerAdjustment.Levels
        val before = listOf(60, 120, 10_001)
        assertEquals(listOf(254, 255, 10_001), levels.change(before, 0, 260))
        assertEquals(listOf(0, 1, 10_001), levels.change(before, 1, 0))
        assertEquals(listOf(60, 120, 30_000), levels.change(before, 2, 30_001))
        assertEquals(10_000, levels.stepsPerUnit(2))
        assertEquals(10_000, LayerAdjustment.Exposure.stepsPerUnit(1))
        assertEquals(10, LayerAdjustment.Exposure.stepsPerUnit(0))
        assertEquals(listOf(60, 120, 10_001), before)
        assertFailsWith<IllegalArgumentException> { levels.encode(listOf(16, 16, 10_000)) }
        assertEquals(null, LayerAdjustment.decode(0x0e101032))
    }

    @Test
    fun `canvas constraints include total storage and reject overflow`() {
        assertTrue(limits.fits(4096, 4096, 4))
        assertFalse(limits.fits(4096, 4096, 5))
        assertFalse(limits.fits(8192, 8192, 1))
        assertFalse(limits.fits(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))
        assertFalse(limits.fits(0, 1, 1))
        assertFalse(limits.fits(1, 1, 0))
        assertFalse(limits.fits(1, 1, 129))
    }

    @Test
    fun `masks require valid hosts and count towards both active and disabled plane limits`() {
        for (enabled in listOf(true, false)) {
            val masked = LayerNode(maskEnabled = enabled)
            val layer = RasterLayer("Masked", true, 255, node = masked)
            val two = RasterDocument(4096, 4096, listOf(layer, layer), 1)
            limits.validate(two)
            assertEquals(4, two.planeCount)
            assertEquals(ProjectIssue.LIMIT, assertFailsWith<ProjectFormatException> {
                limits.validate(two.copy(layers = two.layers + layer))
            }.issue)
            val group = layer.copy(node = masked.copy(kind = LayerKind.Group))
            val grouped = two.copy(layers = listOf(layer, group))
            limits.validate(grouped)
            assertTrue(group.node.supportsTransparencyMask)
            assertFalse(group.node.supportsPixelEdits)
            assertFalse(group.node.hasClipboardTarget)
            assertTrue(group.node.copy(maskSelected = true).hasClipboardTarget)
            assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
                limits.validate(grouped.copy(layers = listOf(layer, group.copy(alphaLocked = true))))
            }.issue)
            assertEquals(ProjectIssue.FEATURES, assertFailsWith<ProjectFormatException> {
                limits.validate(two.copy(layers = listOf(layer, layer.copy(node = masked.copy(kind = LayerKind.Clone)))))
            }.issue)
        }
    }

    @Test
    fun `mask attributes require an attached mask and names are bounded Unicode labels`() {
        fun validate(node: LayerNode) {
            val layer = RasterLayer("Ink", true, 255, node = node)
            limits.validate(RasterDocument(2, 1, listOf(layer), 0))
        }
        val masked = LayerNode(maskEnabled = false, maskLocked = true)
        validate(masked)
        validate(masked.copy(maskDefaultBlack = true))
        validate(masked.copy(maskOpacity = 0))
        validate(masked.copy(maskOpacity = 127))
        validate(masked.copy(maskName = "🌿".repeat(512)))
        val invalid = listOf(" ", "a\u0000b", "a\u007f", "\ud800", "\udc00", "\uffff", "🌿".repeat(512) + "X")
        val orphaned = listOf(
            LayerNode(maskName = "Detached"), LayerNode(maskLocked = true), LayerNode(maskDefaultBlack = true),
            LayerNode(maskOpacity = 0),
        )
        val badOpacity = listOf(masked.copy(maskOpacity = -1), masked.copy(maskOpacity = 256))
        for (node in orphaned + badOpacity + invalid.map { masked.copy(maskName = it) }) {
            assertEquals(ProjectIssue.DAMAGED, assertFailsWith<ProjectFormatException> { validate(node) }.issue)
        }
    }

    @Test
    fun `tree validation rejects orphaned children invalid clone sources and unbounded depth`() {
        fun issue(vararg nodes: LayerNode): ProjectIssue {
            val layers = nodes.map { RasterLayer("Layer", true, 255, node = it) }
            return assertFailsWith<ProjectFormatException> {
                limits.validate(RasterDocument(1, 1, layers, 0))
            }.issue
        }
        val group = LayerNode(LayerKind.Group)
        val child = LayerNode(depth = 1)
        val clone = LayerNode(LayerKind.Clone, argument = 1)
        assertEquals(ProjectIssue.DAMAGED, issue(child))
        assertEquals(ProjectIssue.DAMAGED, issue(child, LayerNode(), group))
        assertEquals(ProjectIssue.DAMAGED, issue(clone))
        assertEquals(ProjectIssue.DAMAGED, issue(clone, clone))
        assertEquals(ProjectIssue.DAMAGED, issue(clone, group))
        assertEquals(ProjectIssue.DAMAGED, issue(child, group.copy(argument = 1)))
        assertEquals(ProjectIssue.LIMIT, issue(child.copy(depth = LayerNode.MAX_DEPTH + 1), group))
    }

    @Test
    fun `document validation distinguishes unsupported features from corrupt metadata`() {
        val layer = RasterLayer("墨", true, 255)
        val document = RasterDocument(3, 4, listOf(layer), 0)
        limits.validate(document)
        fun error(candidate: RasterDocument): ProjectIssue =
            assertFailsWith<ProjectFormatException> { limits.validate(candidate) }.issue
        assertEquals(ProjectIssue.LIMIT, error(document.copy(height = 8193)))
        assertEquals(ProjectIssue.DAMAGED, error(document.copy(active = 1)))
        assertEquals(ProjectIssue.DAMAGED, error(document.copy(layers = listOf(layer.copy(opacity = 256)))))
        val longName = layer.copy(name = "🐇".repeat(513))
        assertEquals(ProjectIssue.DAMAGED, error(document.copy(layers = listOf(longName))))
        val unsupported = layer.copy(blendMode = "hue")
        assertEquals(ProjectIssue.FEATURES, error(document.copy(layers = listOf(unsupported))))
    }
}
