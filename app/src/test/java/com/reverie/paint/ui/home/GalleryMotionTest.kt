// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.ui.unit.LayoutDirection
import com.reverie.paint.model.Project
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMotionTest {
    @Test
    fun `opening gallery from studio or settings follows the change of tab`() {
        assertEquals(52, homeTabTravel(0, 1, LayoutDirection.Ltr, 52))
        assertEquals(-52, homeTabTravel(2, 1, LayoutDirection.Ltr, 52))
        for (from in 0..2) for (to in 0..2) {
            val travel = homeTabTravel(from, to, LayoutDirection.Ltr, 52)
            assertEquals(-travel, homeTabTravel(to, from, LayoutDirection.Ltr, 52))
            assertEquals(-travel, homeTabTravel(from, to, LayoutDirection.Rtl, 52))
            if (from == to) assertEquals(0, travel)
            assertEquals(0, homeTabTravel(from, to, LayoutDirection.Ltr, 0))
        }
    }

    @Test
    fun `folder direction respects parent boundaries and ignores a refresh of the same folder`() {
        assertTrue(opensGalleryFolder(null, "/gallery/sketch"))
        assertTrue(opensGalleryFolder("/gallery/sketch", "/gallery/sketch/today"))
        assertFalse(opensGalleryFolder("/gallery/sketch/today", "/gallery/sketch"))
        assertFalse(opensGalleryFolder("/gallery/sketch", null))
        assertFalse(opensGalleryFolder("/gallery/sketch", "/gallery/sketch"))
        assertFalse(opensGalleryFolder(null, null))
        assertTrue(opensGalleryFolder("/gallery/sketch2", "/gallery/sketch"))
    }

    @Test
    fun `album title and count travel together while count changes stay in the same slot`() {
        val gallery = GalleryTitle(folderPath = null, selecting = false, count = 4)
        val album = GalleryTitle(folderPath = "/root/sketch", selecting = false, count = 1)
        val child = album.copy(folderPath = "/root/sketch/ink", count = 0)
        val selected = album.copy(selecting = true)
        assertEquals(0, gallery.depth)
        assertTrue(album.depth > gallery.depth)
        assertTrue(child.depth > album.depth)
        assertTrue(child.key != album.key)
        assertTrue(album.key != selected.key)
        assertEquals(album.key, album.copy(count = 2).key)
        assertEquals(selected.key, selected.copy(count = 3).key)
        assertEquals(1, album.count)
    }

    @Test
    fun `only the top image of a stack can travel to its matching work`() {
        val first = Project("A", filePath = "set/a", previewPath = "a.png")
        val second = Project("B", filePath = "set/b", previewPath = "b.png")
        val folder = Project("Set", filePath = "set", isFolder = true, items = listOf(second, first))
        val key = folder.galleryCoverKey(null)
        assertEquals(second.filePath, key)
        assertEquals(key, second.galleryCoverKey(key))
        assertNull(first.galleryCoverKey(key))
        assertNull(first.galleryCoverKey(null))
        assertNull(folder.copy(items = emptyList()).galleryCoverKey(null))
        assertNull(second.copy(previewPath = "").galleryCoverKey(key))
        assertNull(second.copy(filePath = "").galleryCoverKey(""))
    }

    @Test
    fun `disabled motion removes header and tab transitions`() {
        val speed = Motion.currentSpeed
        try {
            Motion.currentSpeed = UiAnimationSpeed.OFF
            assertEquals(EnterTransition.None, homeTabEnter(60))
            assertEquals(ExitTransition.None, homeTabExit(-60))
        } finally {
            Motion.currentSpeed = speed
        }
    }

    @Test
    fun `scrolling back does not replay a card but a different gallery has its own entrance`() {
        val gallery = GalleryEntranceTracker()
        assertFalse(gallery.hasEntered("file-a"))
        assertTrue(gallery.markEntered("file-a"))
        assertTrue(gallery.markEntered("file-b"))
        assertTrue(gallery.hasEntered("file-a"))
        assertFalse(gallery.markEntered("file-a"))
        assertTrue(GalleryEntranceTracker().markEntered("file-a"))
    }
}
