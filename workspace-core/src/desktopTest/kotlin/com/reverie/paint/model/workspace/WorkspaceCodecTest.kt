// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class WorkspaceCodecTest {
    private val versionOne = """
        {
          "version": 1,
          "locked": false,
          "main": {
            "across": true, "ratio": 0.15, "auto": true,
            "first": {"rail": "TOOLS", "vertical": true},
            "second": {"tabs": ["CANVAS"], "active": "CANVAS"}
          },
          "windows": [{
            "x": 20.5, "y": 80, "w": 395, "h": 548,
            "root": {"tabs": ["LAYERS", "BRUSH"], "active": "BRUSH"}
          }]
        }
    """.trimIndent()

    @Test fun androidVersionOneLayoutWithoutHiddenOrLanesSurvivesDesktopEdits() {
        val layout = assertNotNull(WorkspaceCodec.decode(versionOne))
        assertEquals(Rail(TOOLS, vertical = true, lanes = 1), layout.find(TOOLS))
        assertEquals(20.5f, layout.windows.single().bounds.x)
        assertTrue(layout.visible(BRUSH))
        val edited = layout.hide(BRUSH).copy(locked = true)
        val reopened = assertNotNull(WorkspaceCodec.decode(WorkspaceCodec.encode(edited)))
        assertEquals(edited, reopened)
        assertEquals(layout, reopened.copy(locked = false).focus(BRUSH))
    }

    @Test fun rejectDuplicateCanvasInvalidBoundsAndUnboundedInput() {
        for (bad in listOf(
            versionOne.replace("LAYERS", "CANVAS"),
            versionOne.replace("20.5", "-5"),
            versionOne.replace("BRUSH", "UNKNOWN"),
            versionOne.replace("\"version\": 1", "\"version\": 2"),
            "[".repeat(3000) + "]".repeat(3000),
            versionOne.padEnd(WorkspaceCodec.LIMIT + 1),
        )) assertNull(WorkspaceCodec.decode(bad))
    }
}
