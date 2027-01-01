// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.TemporaryToolPress
import org.junit.Assert.*
import org.junit.Test

class ShortcutToolHoldTest {
    private val hold = ShortcutToolHold(33, "eraser", null, "brush", null, TemporaryToolPress(30L, 1_000L))
    private val input = ShortcutInput().apply { toolHold = hold }

    @Test fun duplicateDownBelongsToTheOriginalCaptureAndQueuedUpRestoresTheBrush() {
        assertTrue(input.holdsToolKey(33))
        assertFalse(input.holdsToolKey(34))
        assertSame(hold, input.releaseTool(30L, 1_280L, false))
        assertFalse(input.holdsToolKey(33))
        assertNull(input.releaseTool(40L, 1_290L, false))
    }

    @Test fun usingAToolDefersRestorationUntilTheStrokeEnds() {
        input.down = true
        hold.press.used = true
        assertNull(input.releaseTool(40L, 1_010L, false))
        assertTrue(hold.press.released)
        assertTrue(input.holdsToolKey(33))
        input.down = false
        assertSame(hold, input.releaseTool(50L, null, false))
        assertFalse(input.holdsToolKey(33))
    }

    @Test fun shortTapStaysSelectedEvenIfDispatchIsDelayed() {
        assertNull(input.releaseTool(580L, 1_020L, false))
        assertFalse(input.holdsToolKey(33))
    }

    @Test fun cancellationReleasesTheKeyAndOnlyTheSamePluginCanBeRestored() {
        input.down = true
        val plugin = ShortcutToolHold(
            46, "plugin", "tool:ink:pen", "plugin", "tool:ink:brush", TemporaryToolPress(30L, null),
        )
        input.toolHold = plugin
        assertSame(plugin, input.releaseTool(31L, null, true))
        assertTrue(plugin.matches("plugin", "tool:ink:pen"))
        assertFalse(plugin.matches("plugin", "tool:ink:other"))
        assertFalse(plugin.matches("brush", "tool:ink:pen"))
        assertNull(input.toolHold)
    }
}
