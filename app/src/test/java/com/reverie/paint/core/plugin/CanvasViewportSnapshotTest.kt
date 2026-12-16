/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.plugin

import com.reverie.paint.model.CanvasViewportSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class CanvasViewportSnapshotTest {
    @Test
    fun `view get preserves geometry keys units precision and boolean flips`() {
        val snapshot = CanvasViewportSnapshot(
            zoom = 1.3f,
            fitScale = 0.7f,
            rotationDeg = -42f,
            panX = -10.25f,
            panY = 31.5f,
            viewportWidth = 2400,
            viewportHeight = 1080,
            docWidth = 4096,
            docHeight = 2048,
            viewportCenterDocX = 321.75f,
            viewportCenterDocY = 654.5f,
            flipX = true,
            flipY = false,
        )
        val json = snapshot.toPluginJson()
        val expected = mapOf(
            "zoom" to 1.3f.toDouble(),
            "fitScale" to 0.7f.toDouble(),
            "docToScreenScale" to (1.3f * 0.7f).toDouble(),
            "rotationDeg" to -42.0,
            "panX" to -10.25,
            "panY" to 31.5,
            "viewportWidth" to 2400.0,
            "viewportHeight" to 1080.0,
            "docWidth" to 4096.0,
            "docHeight" to 2048.0,
            "viewportCenterDocX" to 321.75,
            "viewportCenterDocY" to 654.5,
            "flipX" to true,
            "flipY" to false,
        )
        assertEquals(expected.size, json.length())
        for ((key, value) in expected) assertEquals(key, value, json.get(key))
    }
}
