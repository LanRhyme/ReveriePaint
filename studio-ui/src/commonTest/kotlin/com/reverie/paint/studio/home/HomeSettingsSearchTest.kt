// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HomeSettingsSearchTest {
    @Test
    fun searchExpandsChineseTitlesToPinyinAndInitials() {
        val forms = pinyinForms("设置")
        assertTrue("she zhi" in forms)
        assertTrue("shezhi" in forms)
        assertTrue("sz" in forms)
        assertTrue(pinyinForms("Settings").isEmpty())
    }

    @Test
    fun searchesAreScopedToTheirHostAndStaleRequestsCannotClearNewHighlights() {
        val active = SettingsSelection()
        val other = SettingsSelection()
        active.request(SettingsSubPage.THEME, "Accent", "Colors")
        val old = checkNotNull(active.pending)
        active.request(SettingsSubPage.LAYOUT, "Dock", "Workspace")
        val current = checkNotNull(active.pending)
        active.highlight(current, current.title)
        active.finish(old)
        assertSame(current, active.pending)
        assertEquals("Dock", active.highlightTitle)
        assertNull(other.pending)
        assertNull(other.highlightTitle)
    }
}
