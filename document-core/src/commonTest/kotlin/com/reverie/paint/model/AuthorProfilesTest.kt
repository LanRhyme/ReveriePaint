// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class AuthorProfilesTest {
    @Test
    fun creationCopiesTheActiveFieldsButSelectingAndRenamingDoNotMutateTheSource() {
        val author = AuthorProfile(name = "A", nickname = "Alias")
        val initial = AuthorProfiles.restore(legacy = author)
        val created = initial.create(" Work ")
        assertEquals(author, created.active.profile)
        assertEquals("Work", created.active.name)
        val revised = created.update(author.copy(name = "B"))
        val duplicate = revised.duplicate(initial.activeId, "Copy")
        assertEquals("B", duplicate.active.profile.artist)
        val copied = duplicate.presets.last()
        assertEquals("A", copied.profile.artist)
        assertNotEquals(initial.activeId, copied.id)
        assertEquals("Private", duplicate.rename(copied.id, " Private ").select(copied.id).active.name)
        assertEquals("A", duplicate.delete(revised.activeId).active.profile.name)
        assertEquals(initial, initial.delete(initial.activeId))
        assertEquals(initial, initial.select("unknown"))
        assertEquals(initial, initial.rename(initial.activeId, " "))
    }

    @Test
    fun invalidSavedSelectionFallsBackAndAnonymousOrDisabledIdentitiesNeverExport() {
        val first = AuthorProfilePreset("id", "First", AuthorProfile(nickname = " Nick "))
        val restored = AuthorProfiles.restore(listOf(first, first.copy(name = "Other")), "stale")
        assertEquals(first, restored.active)
        assertEquals(1, restored.presets.size)
        assertEquals("Nick", restored.active.profile.artist)
        assertNull(restored.active.profile.copy(enabled = false).forExport())
        assertNull(AuthorProfile(name = "  ").forExport())
    }
}
