/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.model.Project
import com.reverie.paint.model.ProjectRenameError
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectAlbumsTest {
    @get:Rule val temp = TemporaryFolder()
    private val root by lazy { temp.newFolder("projects") }
    private val albums by lazy { ProjectAlbums(root) }

    private fun page(dir: File) = albums.page(dir) { file ->
        Project(
            file.nameWithoutExtension, filePath = file.path, previewPath = file.path, lastModified = file.lastModified(),
        )
    }

    @Test
    fun `pages show direct children while cards and covers include descendants with identical names`() {
        assertNull(albums.create(root, "A"))
        val a = root.resolve("A")
        assertNull(albums.create(a, "B"))
        assertNull(albums.create(a, "C"))
        val b = a.resolve("B")
        val c = a.resolve("C")
        assertNull(albums.create(b, "D"))
        val first = b.resolve("D/01.revp").apply { writeText("one") }
        val second = c.resolve("01.revp").apply { writeText("two") }
        assertEquals(setOf("B", "C"), page(a).map { it.name }.toSet())
        assertEquals(2, page(root).single().items.size)
        assertTrue(page(root).single().previewPath.isNotBlank())
        assertNotEquals(projectThumbnail(root, first), projectThumbnail(root, second))
        a.resolve(".cover").writeText("B/D/01.revp")
        assertEquals(first.path, page(root).single().previewPath)
        assertFalse(page(b.resolve("D")).single().isFolderCover)
        assertEquals(b, albums.parent(b.resolve("D").path))
        assertEquals(a, albums.parent(b.path))
        assertEquals(root, albums.parent(a.path))
        assertEquals(root, albums.parent(root.path))
        assertEquals(listOf("A" to 2, "A/B/D" to 1, "A/C" to 1), albums.choices(b.path, emptyList()))
        assertEquals(listOf("A/C" to 1), albums.choices(a.path, listOf(albums.folder(b))))
    }

    @Test
    fun `legacy and descendant covers follow file and directory renames and clear on moving out`() {
        val dir = root.resolve("A/B").apply { mkdirs() }
        val project = dir.resolve("ink.revp").apply { writeText("ink") }
        val childCover = dir.resolve(".cover").apply { writeText("ink.revp") }
        val parentCover = root.resolve("A/.cover").apply { writeText("B/ink.revp") }
        val renamed = dir.resolve("new.revp")
        assertTrue(project.renameTo(renamed))
        albums.updateCovers(project, renamed)
        assertEquals("new.revp", childCover.readText())
        assertEquals("B/new.revp", parentCover.readText())
        val moved = root.resolve("A/C")
        assertTrue(dir.renameTo(moved))
        albums.updateCovers(dir, moved)
        assertEquals("C/new.revp", parentCover.readText())
        albums.updateCovers(moved, root.resolve("C"))
        assertFalse(parentCover.exists())
    }

    @Test
    fun `moving albums prevents cycles and collisions and keeps nested artwork intact`() {
        val a = root.resolve("A")
        val child = a.resolve("B/C").apply { mkdirs() }
        val first = child.resolve("01.revp").apply { writeText("original") }
        val other = root.resolve("other").apply { mkdir() }
        assertNull(albums.move(a, child))
        assertNull(albums.move(root, other))
        assertEquals(other.resolve("A"), albums.move(a, other))
        val moved = other.resolve("A/B/C/01.revp")
        assertEquals("original", moved.readText())
        assertFalse(first.exists())
        a.mkdir()
        assertNull(albums.move(other.resolve("A"), root))
        a.resolve("01.revp").writeText("existing")
        assertEquals(a.resolve("01 (1).revp"), albums.move(moved, a))
        assertEquals("existing", a.resolve("01.revp").readText())
    }

    @Test
    fun `creation rejects traversal reserved roots and collisions without creating stray folders`() {
        for (name in listOf("..", "../escape", "a/b", "autosave", "frames", "brushes", ".cover", "x\ny")) {
            assertEquals(name, ProjectRenameError.INVALID_CHARS, albums.create(root, name))
        }
        assertNull(albums.directory(root.parent))
        assertTrue(root.list().orEmpty().isEmpty())
        assertNull(albums.create(root, "A"))
        assertEquals(ProjectRenameError.ALREADY_EXISTS, albums.create(root, " A "))
        assertNull(albums.create(root.resolve("A"), "brushes"))
    }
}
