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
