// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsLookupTest {
    @Test
    fun submittingAnExactTitleChoosesItBeforeMentionsInOtherSummaries() {
        val broad = SettingsSearchRow(SettingsSubPage.GENERAL, "Appearance", "Language", "App", "General")
        val exact = SettingsSearchRow(SettingsSubPage.GENERAL, "Language", "", "App", "General")
        val other = SettingsSearchRow(SettingsSubPage.THEME, "Color", "", "Contrast", "Theme")
        val lookup = SettingsLookup(listOf(broad, exact, other))
        assertEquals(listOf(exact, broad), lookup.matches("  LANGUAGE "))
        assertEquals(listOf(other), lookup.matches("color  theme"))
        assertTrue(lookup.matches("  ").isEmpty())
        assertTrue(lookup.matches("missing").isEmpty())
    }
}
