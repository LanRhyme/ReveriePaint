// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.reverie.paint.model.BrushNameTranslationTable
import com.reverie.paint.studio.StudioState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun DesktopBrushTranslations(state: StudioState) {
    val language = state.appLanguage
    val filenames = state.presets.names
    LaunchedEffect(state, language, filenames) {
        val locale = if (language.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(language)
        state.presets.translations = withContext(Dispatchers.IO) {
            desktopBrushTranslations(locale, filenames)
        }
    }
}

/** Retain the original filename as the engine key. Untranslated presets use the normal display name. */
internal fun desktopBrushTranslations(locale: Locale, filenames: List<String>): Map<String, String> {
    if (filenames.isEmpty()) return emptyMap()
    val table = BrushNameTranslationTable.load(BrushNameTranslationTable.localeTag(locale)) { path ->
        BrushNameTranslationTable::class.java.getResourceAsStream("/$path")
    }
    return buildMap {
        for (filename in filenames) {
            BrushNameTranslationTable.lookup(table, filename)?.let { put(filename, it) }
        }
    }
}
