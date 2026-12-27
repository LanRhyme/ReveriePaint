// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.SettingsLanguage
import java.nio.file.Files
import java.util.Locale
import kotlin.test.*

class DesktopLanguageTest {
    @Test
    fun languageChangesUseCanonicalResourceRegionsAndCanAlwaysReturnToTheLaunchLocale() {
        val state = StudioState()
        val applied = mutableListOf<Locale>()
        installDesktopLanguage(state, Locale.forLanguageTag("zh-HK")) { applied += it }
        val change = assertNotNull(state.changeLanguage)
        assertEquals(Locale.TRADITIONAL_CHINESE, applied.last())
        change("en")
        assertEquals(Locale.ENGLISH, applied.last())
        change("zh-cn")
        assertEquals("zh-CN", state.appLanguage)
        assertEquals(Locale.SIMPLIFIED_CHINESE, applied.last())
        change("")
        assertEquals(Locale.TRADITIONAL_CHINESE, applied.last())
        for (choice in SettingsLanguage.entries) {
            change(choice.code)
            assertEquals(choice.code, state.appLanguage)
        }
        change("unknown")
        assertEquals("", state.appLanguage)
        assertEquals(Locale.TRADITIONAL_CHINESE, applied.last())
    }

    @Test
    fun generalPreferencesAreRestoredBeforeTheFirstPageIsComposed() {
        val directory = Files.createTempDirectory("reverie-language-").toFile()
        try {
            val settings = DesktopPreferences(directory)
            val state = StudioState()
            assertTrue(state.promptSaveOnExit)
            assertEquals("", state.appLanguage)
            installDesktopLanguage(state, Locale.ENGLISH) {}
            assertNotNull(state.changeLanguage).invoke("ja")
            state.promptSaveOnExit = false
            state.homeEntry = 1
            settings.save(state)
            val loaded = StudioState().also(DesktopPreferences(directory)::restore)
            var applied: Locale? = null
            installDesktopLanguage(loaded, Locale.ENGLISH) { applied = it }
            assertEquals(Locale.JAPANESE, applied)
            assertEquals("ja", loaded.appLanguage)
            assertFalse(loaded.promptSaveOnExit)
            assertEquals(1, loaded.homeEntry)
        } finally {
            directory.deleteRecursively()
        }
    }
}
