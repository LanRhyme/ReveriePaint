// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class BrushLibraryTest {
    private val basic = "b)_Basic-1.kpp"
    private val ink = "Ink_line.kpp"
    private val other = "fine.myb"
    private val entries = listOf(basic, other, ink)

    @Test fun pinnedGroupsStayFixedWhenEmptyFoldersAndNewCategoriesAppear() {
        val pinned = BrushGroupIds.PINNED
        val groups = brushLibraryGroups(
            listOf("ink", "basic", "pencil", "ink"), listOf("empty"), listOf("missing", "basic", "all", "empty"),
        )
        assertEquals(pinned + listOf("basic", "empty", "ink", "pencil"), groups)
        val catalog = BrushCatalog()
        assertEquals(catalog, catalog.reorderGroup(groups, "recent", 4))
        assertEquals(catalog, catalog.reorderGroup(groups, "ink", 0))
        assertEquals(listOf("empty", "basic", "ink", "pencil"), catalog.reorderGroup(groups, "empty", 3).folderOrder)
    }

    @Test fun favoriteReorderUsesTheEntireLibraryAndRecentsKeepTheirOwnOrder() {
        val catalog = BrushCatalog()
        fun view(category: String, items: List<String>) = brushLibraryEntries(
            items, category, setOf(basic, ink), listOf(basic, "missing", ink), id = { it }, group = catalog::group,
        )
        val favorites = view(BrushGroupIds.FAVORITE, entries)
        assertEquals(listOf(basic, ink), favorites)
        val moved = catalog.reorder(entries, favorites, ink, 0).entries(entries)
        assertEquals(listOf(ink, basic), view(BrushGroupIds.FAVORITE, moved))
        assertEquals(listOf(basic, ink), view(BrushGroupIds.RECENT, moved))
        assertEquals(listOf(basic, other), moved - ink)
        assertEquals(catalog, catalog.reorder(entries, favorites, "missing", 0))
        assertEquals(catalog, catalog.reorder(entries, favorites, basic, 2))
    }

    @Test fun removingAFolderRestoresInferredGroupsAndKeepsAllFactoryPresets() {
        val copy = "mine.kpp"
        val base = BrushCatalog(
            folders = mapOf("folder" to "Media"),
            copies = mapOf(copy to BrushCopy("Nib", ink), "hidden" to BrushCopy("Missing", "gone.kpp")),
            order = listOf(copy, basic, "gone.kpp", basic),
        )
        val moved = base.assign(listOf(basic, copy), "folder")
        assertEquals("folder", moved.group(copy))
        assertEquals(base, moved.removeFolder("folder").copy(folders = base.folders))
        assertEquals(BrushGroupIds.INK, moved.removeFolder("folder").group(copy))
        assertEquals(listOf(copy) + entries, moved.entries(entries))
        assertEquals(entries, moved.removeCopies(listOf(copy, basic)).entries(entries))
        assertEquals(base, base.assign(entries, BrushGroupIds.ALL))
    }
}
