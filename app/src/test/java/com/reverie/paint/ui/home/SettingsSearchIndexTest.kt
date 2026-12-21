/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import com.reverie.paint.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SettingsSearchIndexTest {
    @Test
    fun `every settings page can be found and result keys are unique`() {
        val rows = settingsSearchIndex(telemetryConfigured = true)
        val pages = SettingsSubPage.entries.toSet() - SettingsSubPage.MAIN
        assertEquals(pages, rows.map { it.subPage }.toSet())
        val keys = rows.map { it.subPage to it.titleRes }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `an unconfigured reporter hides only the telemetry row`() {
        val configured = settingsSearchIndex(telemetryConfigured = true)
        val telemetry = configured.single { it.titleRes == R.string.settings_telemetry_title }
        assertEquals(SettingsSubPage.PRIVACY, telemetry.subPage)
        assertEquals(configured - telemetry, settingsSearchIndex(telemetryConfigured = false))
    }

    @Test
    fun `leaving one result cannot clear a later search for the same row`() {
        SettingsFocus.request(SettingsSubPage.SYNC, "server", "remote")
        val first = checkNotNull(SettingsFocus.pending)
        try {
            SettingsFocus.highlight(first, "remote")
            SettingsFocus.request(SettingsSubPage.SYNC, "server", "remote")
            assertNull(SettingsFocus.highlightTitle)
            val next = checkNotNull(SettingsFocus.pending)
            SettingsFocus.highlight(next, "server")
            SettingsFocus.finish(first)
            assertSame(next, SettingsFocus.pending)
            assertEquals("server", SettingsFocus.highlightTitle)
            SettingsFocus.finish(next)
            assertNull(SettingsFocus.pending)
            assertNull(SettingsFocus.highlightTitle)
        } finally {
            SettingsFocus.pending?.let(SettingsFocus::finish)
        }
    }
}
