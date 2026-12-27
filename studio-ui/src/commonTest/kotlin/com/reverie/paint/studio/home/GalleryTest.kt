// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.unit.dp
import kotlin.test.*

class GalleryTest {
    private val latest = HomeArtwork("a", "山", 3000, folder = "/Pictures")
    private val detailed = HomeArtwork("b", "bird", 2000, folder = "/Nature", strokes = 42)
    private val first = HomeArtwork("c", "Art", 1000, folder = "/Nature", strokes = 7)
    private val artworks = listOf(first, latest, detailed, latest.copy(name = "duplicate"))

    @Test
    fun searchesTitleAndParentCaseInsensitivelyAndPreservesUniqueKeys() {
        assertEquals(listOf(latest), galleryEntries(artworks, " 山 ", "NAME"))
        assertEquals(listOf(first, detailed), galleryEntries(artworks, "NATURE", "NAME"))
        assertEquals(listOf(latest, detailed, first), galleryEntries(artworks, "", "MODIFIED"))
        assertEquals(listOf(detailed, first, latest), galleryEntries(artworks, " ", "STROKES"))
        assertTrue(galleryEntries(artworks, "missing", "NAME").isEmpty())
        assertTrue(galleryEntries(emptyList(), "", "MODIFIED").isEmpty())
    }

    @Test
    fun restoresValidatedSizesAndSortsAndAdaptsToNarrowWindows() {
        val prefs = GalleryPreferences("invalid", "invalid", false)
        assertEquals("MODIFIED", prefs.sort)
        assertEquals("STANDARD", prefs.cardSize)
        assertFalse(prefs.showMeta)
        assertTrue(GalleryLayout("COMPACT", 360.dp).denseCard)
        assertFalse(GalleryLayout("COMPACT", 200.dp).denseCard)
        assertFalse(GalleryLayout("COMPACT", 600.dp).denseCard)
        assertTrue(GalleryLayout("LARGE", 600.dp).isTabletWidth)
    }

    @Test
    fun galleryAnimationsRunOncePerUniqueArtworkInTheSameAlbum() {
        val entrance = GalleryEntranceTracker()
        assertFalse(entrance.hasEntered(latest.key))
        assertTrue(entrance.markEntered(latest.key))
        assertFalse(entrance.markEntered(latest.key))
        assertTrue(entrance.hasEntered(latest.key))
    }
}
