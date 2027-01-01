// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.*
import top.reverienook.revo.ui.RevoMotion

class GalleryTest {
    @Test fun galleryTravelTracksTheTabDirectionAndRespectsDisabledMotion() {
        assertEquals(52, homeTabTravel(0, 1, LayoutDirection.Ltr, 52))
        assertEquals(-52, homeTabTravel(2, 1, LayoutDirection.Ltr, 52))
        for (from in 0..2) for (to in 0..2) {
            val travel = homeTabTravel(from, to, LayoutDirection.Ltr, 52)
            assertEquals(-travel, homeTabTravel(to, from, LayoutDirection.Ltr, 52))
            assertEquals(-travel, homeTabTravel(from, to, LayoutDirection.Rtl, 52))
            if (from == to) assertEquals(0, travel)
            assertEquals(0, homeTabTravel(from, to, LayoutDirection.Ltr, 0))
        }
        assertEquals(EnterTransition.None, RevoMotion.Off.homeTabEnter(60))
        assertEquals(ExitTransition.None, RevoMotion.Off.homeTabExit(-60))
    }

    private val latest = HomeArtwork("a", "山", 3000, folder = "/Pictures")
    private val detailed = HomeArtwork("b", "bird", 2000, folder = "/Nature", strokes = 42)
    private val first = HomeArtwork("c", "Art", 1000, folder = "/Nature", strokes = 7)
    private val artworks = listOf(first, latest, detailed, latest.copy(name = "duplicate"))

    @Test
    fun folderPivotUsesLocalCardCenterAndDirectionUsesACompletePathSegment() {
        assertEquals(TransformOrigin.Center, galleryFolderOrigin(null, 0f, 0f))
        val card = Rect(120f, 120f, 180f, 180f)
        assertEquals(TransformOrigin(.25f, .5f), galleryFolderOrigin(card, 400f, 200f, Offset(50f, 50f)))
        assertEquals(TransformOrigin(.08f, .92f), galleryFolderOrigin(card, 400f, 100f, Offset(200f, 0f)))
        assertTrue(openingFolder(null, "Series"))
        assertTrue(openingFolder("", "Series"))
        assertFalse(openingFolder("Series", "Series"))
        assertTrue(openingFolder("Series", "Series/Sketches"))
        assertTrue(openingFolder("Series2", "Series"))
        assertFalse(openingFolder("Series/Sketches", "Series"))
        assertFalse(openingFolder("Series", null))
        assertFalse(openingFolder("Series", ""))
    }

    @Test
    fun continueCreatingUsesTenNewestDistinctFilesAndFallsBackWhenTheCoverDropsOut() {
        val other = List(9) { HomeArtwork("p$it", "Page", 2500L + it) }
        val dashboard = dashboardArtworks(artworks + other)
        assertEquals(12, dashboard.all.size)
        assertEquals(listOf(latest) + other.reversed(), dashboard.recent)
        assertEquals(latest, dashboard.hero(null))
        assertEquals(latest, dashboard.hero(first.key))
        assertEquals(other.first(), dashboard.hero(other.first().key))
        assertNull(dashboardArtworks(emptyList()).hero(latest.key))
    }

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
    fun rangeSelectionFollowsTheDisplayedOrderAndKeepsItsAnchorAcrossRepeatedShiftClicks() {
        val folders = GalleryFolders()
        val byTime = folders.entries(artworks, "", "MODIFIED") // a, b, c
        val byStrokes = folders.entries(artworks, "", "STROKES") // b, c, a
        val selected = GallerySelection().toggle("a").toggle("c")
        assertEquals(setOf("b", "c"), selected.range(byTime, "b", additive = false).keys)
        assertEquals(setOf("a", "b", "c"), selected.range(byTime, "b", additive = true).keys)
        val span = selected.range(byTime, "a", additive = false)
        assertEquals(setOf("a", "b", "c"), span.keys)
        assertEquals(setOf("c"), span.range(byTime, "c", additive = false).keys)
        assertEquals(setOf("c", "a"), span.range(byStrokes, "a", additive = false).keys)
        assertEquals(span, span.range(byStrokes, "missing", additive = false))
    }

    @Test
    fun deselectedAndFilteredOutAnchorsNeverSelectUnrelatedItems() {
        val folders = GalleryFolders()
        val entries = folders.entries(artworks, "", "MODIFIED")
        val selected = GallerySelection().toggle("a").toggle("b")
        val filtered = selected.visibleIn(setOf("a", "c"))
        assertEquals(setOf("a"), filtered.keys)
        assertEquals(setOf("c"), filtered.range(entries, "c", additive = false).keys)
        assertEquals(setOf("a", "c"), selected.toggle("b").range(entries, "c", additive = true).keys)
        assertEquals(setOf("b", "c"), filtered.range(entries, "c", false).range(entries, "b", false).keys)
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

    @Test
    fun nestedStacksMoveAndReturnWithoutCyclesOrDestructiveFileActions() {
        val folders = GalleryFolders()
        assertNull(folders.create("A"))
        assertNull(folders.create("B"))
        assertEquals(GalleryFolderError.Exists, folders.create(" A "))
        assertEquals(GalleryFolderError.Invalid, folders.create("../unsafe"))
        assertTrue(folders.move(setOf("a", "b"), "A"))
        folders.enter("A")
        assertNull(folders.create("子画集"))
        assertTrue(folders.move(setOf("a"), "A/子画集"))
        folders.up()
        val key = folders.entries(artworks, "A", "NAME").single { it.folder == "A" }.artwork.key
        assertEquals(listOf("B"), folders.choices(setOf(key)))
        assertFalse(folders.move(setOf(key), "A/子画集"))
        assertTrue(folders.move(setOf(key), "B"))
        assertEquals("B/A/子画集", folders.membership["a"])
        folders.enter("B")
        val branch = folders.entries(artworks, "", "NAME").single()
        assertEquals("B/A", branch.folder)
        assertEquals(setOf("a", "b"), folders.forget(setOf(branch.artwork.key)))
        assertEquals(setOf("B"), folders.folders)
        assertTrue(folders.membership.isEmpty())
        folders.up()
        assertEquals("", folders.current)
    }

    @Test
    fun malformedFoldersCannotHideProjectsOrLeakMembershipAfterRemoval() {
        val folders = GalleryFolders()
        folders.restore(
            listOf("missing/child", "A/child", "A", "A/../bad", "/hidden"),
            mapOf("a" to "A/child", "b" to "missing/child"),
        )
        assertEquals(setOf("A", "A/child"), folders.folders)
        assertEquals(mapOf("a" to "A/child"), folders.membership)
        folders.enter("A/child")
        assertEquals(listOf("a"), folders.entries(artworks, "", "NAME").map { it.artwork.key })
        assertTrue(folders.move(setOf("a"), ""))
        assertTrue(folders.membership.isEmpty())
        folders.up()
        assertEquals("A", folders.current)
        folders.retain(emptySet())
        assertTrue(folders.membership.isEmpty())
    }

    @Test
    fun coversAndDescendantsFollowRenamedAndMovedStacksWithoutAffectingTheirSortOrder() {
        val folders = GalleryFolders()
        folders.restore(listOf("A", "A/child", "B"), mapOf("a" to "A", "b" to "A/child"))
        assertFalse(folders.setCover("B", "b"))
        assertTrue(folders.setCover("A", "b"))
        assertTrue(folders.setCover("A/child", "b"))
        assertFalse(folders.rename("A", "B"))
        assertFalse(folders.rename("A", "../escape"))
        assertTrue(folders.rename("A", " Sketch "))
        val branch = folders.entries(artworks, "", "MODIFIED").first()
        assertEquals("Sketch", branch.folder)
        assertEquals(3000L, branch.artwork.modified)
        assertEquals(listOf("b", "a"), branch.children.map { it.key })
        assertTrue(folders.move(setOf(branch.artwork.key), "B"))
        assertEquals("B/Sketch/child", folders.membership["b"])
        assertEquals(setOf("B/Sketch", "B/Sketch/child"), folders.covers.keys)
        folders.replaceArtwork("b", "renamed")
        assertTrue(folders.covers.values.all { it == "renamed" })
        folders.enter("B/Sketch/child")
        assertTrue(folders.move(setOf("renamed"), "B/Sketch"))
        assertEquals(mapOf("B/Sketch" to "renamed"), folders.covers)
        folders.retain(setOf("a"))
        assertTrue(folders.covers.isEmpty())
    }

    @Test
    fun invalidCoverReferencesAndRemovedBranchesAreDiscarded() {
        val folders = GalleryFolders()
        folders.restore(
            listOf("A", "B"), mapOf("a" to "A", "b" to "B"),
            mapOf("A" to "b", "B" to "b", "A/missing" to "a"),
        )
        assertEquals(mapOf("B" to "b"), folders.covers)
        val branch = folders.entries(artworks, "B", "NAME").single { it.folder == "B" }
        folders.forget(setOf(branch.artwork.key))
        assertTrue(folders.covers.isEmpty())
        assertEquals(mapOf("a" to "A"), folders.membership)
    }

    @Test
    fun creatingAStackFromSelectionIsAtomicAndNewEntriesFollowTheCurrentLocation() {
        val folders = GalleryFolders()
        assertNull(folders.create("A", setOf("a", "b")))
        folders.enter("A")
        folders.add("c")
        assertEquals(mapOf("a" to "A", "b" to "A", "c" to "A"), folders.membership)
        folders.up()
        assertEquals(GalleryFolderError.Failed, folders.create("B", setOf("a")))
        assertEquals(setOf("A"), folders.folders)
        folders.add("d")
        assertFalse("d" in folders.membership)
    }
}
