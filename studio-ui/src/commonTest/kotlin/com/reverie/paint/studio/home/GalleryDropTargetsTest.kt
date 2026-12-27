// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class GalleryDropTargetsTest {
    private val targets = GalleryDropTargets()
    private val index = GalleryFolders()
    private val item = HomeArtwork("work", "Drawing", 0)
    private val keys = setOf(item.key, "other")
    private val point = Offset(20f, 25f)
    private val bounds = Rect(10f, 10f, 30f, 30f)
    private val drag = GalleryDrag("", targets).apply {
        cards[item.key] = bounds
        cards["other"] = bounds
    }

    @Test
    fun dropOnlyMergesAfterDwellingOnAnotherVisibleArtwork() {
        drag.move(item, point, false)
        assertEquals("other", targets.artwork)
        assertNull(drag.finish(index, keys, "Pair"))
        assertTrue(index.folders.isEmpty())
        drag.move(item, point, false)
        assertTrue(targets.arm("other"))
        drag.move(item, Offset.Zero, false)
        assertFalse(targets.arm("other"))
        drag.move(item, point, false)
        assertFalse(targets.ready)
        assertTrue(targets.arm("other"))
        assertNull(drag.finish(index, setOf(item.key), "Pair"))
        assertTrue(index.folders.isEmpty())
        drag.move(item, point, false)
        assertTrue(targets.arm("other"))
        assertEquals(Res.string.gallery_toast_stack_merged, drag.finish(index, keys, "Pair")?.label)
        assertEquals(keys.associateWith { "Pair" }, index.membership)
        assertNull(drag.source)
        assertFalse(targets.ready)
    }

    @Test
    fun folderAndExitHavePriorityAndCancelLeavesMembershipIntact() {
        assertNull(index.create("One"))
        drag.folders["One"] = bounds
        drag.move(item, point, false)
        assertNull(targets.artwork)
        assertEquals("One", targets.folder)
        drag.cancel()
        assertNull(drag.finish(index, keys, "Pair"))
        assertTrue(index.membership.isEmpty())
        drag.move(item, point, false)
        assertEquals(Res.string.gallery_toast_moved_to_stack, drag.finish(index, keys, "Pair")?.label)
        assertEquals("One", index.membership[item.key])
        index.enter("One")
        assertNull(index.create("Two", setOf(item.key)))
        index.enter("One/Two")
        val nested = GalleryDrag(index.current, targets)
        nested.cards["other"] = bounds
        nested.move(item, point, true)
        assertTrue(targets.leaving)
        assertNull(targets.artwork)
        assertEquals(Res.string.gallery_toast_moved_out, nested.finish(index, keys, "Pair")?.label)
        assertEquals("One", index.membership[item.key])
        assertEquals("One/Two", index.current)
    }
}
