// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class TemplateCatalogTest {
    private val page = CanvasTemplate("a", "Page 1", TemplateCategories.COMICS, "1.revp")
    private val board = CanvasTemplate("b", "Page 2", "Storyboard", "2.ora")
    private val catalog = TemplateCatalog().adding(page).adding(board)

    @Test fun searchAndCategoryAreAppliedTogetherInLibraryOrder() {
        assertEquals(listOf(board, page), catalog.filtered(TemplateCategories.ALL, " pAGe  "))
        assertEquals(listOf(board), catalog.filtered("Storyboard", "page"))
        assertEquals(listOf(page), catalog.filtered(TemplateCategories.COMICS, ""))
        assertTrue(catalog.filtered("Storyboard", "1").isEmpty())
    }

    @Test fun tagChangesPreserveTemplateFilesAndReservedCategories() {
        val renamed = catalog.edited(TemplateEdit.RenameCategory("Storyboard", "  Scenes  "))
        assertEquals(board.copy(category = "Scenes"), renamed.templates.first())
        assertFalse("Storyboard" in renamed.categories)
        val removed = renamed.edited(TemplateEdit.DeleteCategory("Scenes"))
        assertEquals(board.copy(category = TemplateCategories.UNCATEGORIZED), removed.templates.first())
        assertEquals(removed, removed.edited(TemplateEdit.DeleteCategory(TemplateCategories.UNCATEGORIZED)))
        assertEquals(removed, removed.edited(TemplateEdit.AddCategory(TemplateCategories.ALL)))
        assertEquals(removed, removed.edited(TemplateEdit.AddCategory("  ")))
        assertEquals(catalog, catalog.edited(TemplateEdit.RenameCategory("Storyboard", TemplateCategories.COMICS)))
    }

    @Test fun batchEditsOnlyActOnExplicitItemIds() {
        val both = catalog.edited(TemplateEdit.Move(setOf("a", "b"), "Print"))
        assertTrue(both.templates.all { it.category == "Print" })
        assertEquals(1, both.categories.count { it == "Print" })
        val kept = both.edited(TemplateEdit.Delete(setOf("a", "unknown")))
            .edited(TemplateEdit.Rename("b", "Second 🌙"))
        assertEquals(listOf(board.copy(name = "Second 🌙", category = "Print")), kept.templates)
        assertEquals(kept, kept.edited(TemplateEdit.Move(setOf("missing"), "Unused")))
        assertFailsWith<IllegalArgumentException> { kept.adding(board) }
    }
}
