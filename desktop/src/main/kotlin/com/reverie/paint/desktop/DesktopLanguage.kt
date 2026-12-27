// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.SettingsLanguage
import java.util.Locale

/** Capture the launch locale before overriding it so "Follow system" can always restore it. */
internal fun installDesktopLanguage(
    state: StudioState,
    system: Locale = Locale.getDefault(),
    apply: (Locale) -> Unit = { Locale.setDefault(it) },
) {
    fun select(code: String) {
        val choice = SettingsLanguage.fromCode(code)
        val selected = if (choice == SettingsLanguage.System) system else Locale.forLanguageTag(choice.code)
        apply(selected.resourceLocale())
        state.appLanguage = choice.code
    }
    select(state.appLanguage)
    state.changeLanguage = ::select
}

// Compose's Chinese translations are region-qualified. Match Android's handling of zh-Hant and zh-Hans.
private fun Locale.resourceLocale(): Locale = when {
    language != "zh" -> this
    script == "Hant" || country in setOf("TW", "HK", "MO") -> Locale.TRADITIONAL_CHINESE
    else -> Locale.SIMPLIFIED_CHINESE
}
