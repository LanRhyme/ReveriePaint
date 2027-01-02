// SPDX-License-Identifier: GPL-3.0-or-later

package com.reverie.paint.ui.home

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.reverie.paint.model.HomeEntryMode
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTabSelectionTest {
    @Test
    fun `the dock can reconcile a release before the page reads its new tab`() {
        val tab = mutableIntStateOf(0)
        val selection = HomeTabSelection { tab.intValue }
        val slots = listOf(selection.home, selection.gallery, selection.settings)

        // RevoUI retains these states across presses and may read them before the next composition.
        for (index in listOf(0, 2, 0, 1, 2, 1, 1, 0)) {
            tab.intValue = index
            assertEquals(listOf(index), slots.indices.filter { slots[it].value })
            assertEquals(index, selection.current)
        }
    }

    @Test
    fun `hiding home leaves the gallery and settings linked to the same page IDs`() {
        val mode = mutableStateOf(HomeEntryMode.STUDIO)
        val tab = mutableIntStateOf(0)
        val selection = HomeTabSelection { mode.value.sanitizeSelectedTab(tab.intValue) }
        val dock = listOf(selection.gallery, selection.settings)
        assertEquals(0, selection.current)

        mode.value = HomeEntryMode.HIDDEN
        for (index in listOf(0, 2, 1, 2, 0)) {
            tab.intValue = index
            val page = if (index == 2) 2 else 1
            assertEquals(listOf(page - 1), dock.indices.filter { dock[it].value })
            assertEquals(page, selection.current)
        }
    }
}
