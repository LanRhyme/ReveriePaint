// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectPreviewTest {
    private val portrait = Project("portrait", 1080, 2400)
    private val infinite = portrait.copy(isInfiniteCanvas = true)

    @Test
    fun `infinite artwork uses ink aspect without changing document dimensions`() {
        assertEquals(2f, infinite.previewAspect(400, 200), 0f)
        assertEquals(1080, infinite.width)
        assertEquals(2400, infinite.height)
        assertEquals(1f, infinite.previewAspect(null, null), 0f)
        assertEquals(0.8f, infinite.previewAspect(1, 0, 0.8f), 0f)
    }

    @Test
    fun `fixed artwork keeps frame aspect and folder follows its chosen cover`() {
        assertFalse(portrait.fitsPreview)
        assertEquals(0.45f, portrait.previewAspect(400, 200), 0.0001f)
        val folder = Project("folder", isFolder = true, items = listOf(infinite, portrait))
        assertTrue(folder.fitsPreview)
        assertEquals(2f, folder.previewAspect(400, 200), 0f)
        assertFalse(folder.copy(items = folder.items.reversed()).fitsPreview)
        assertFalse(folder.copy(items = emptyList()).fitsPreview)
    }
}
