// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.telemetry.TelemetryReporter
import com.reverie.paint.studio.home.SettingsSearchRow

@Composable
internal fun settingsSearchRows(): List<SettingsSearchRow> {
    val entries = remember { settingsSearchIndex(TelemetryReporter.isConfigured) }
    val pageTitles = settingsSubPageTitles()
    return entries.map { entry ->
        SettingsSearchRow(
            page = entry.subPage,
            title = stringResource(entry.titleRes),
            summary = entry.summaryRes?.let { stringResource(it) } ?: "",
            section = stringResource(entry.sectionRes),
            pageTitle = pageTitles.getValue(entry.subPage),
        )
    }
}

@Composable
private fun settingsSubPageTitles(): Map<SettingsSubPage, String> = mapOf(
    SettingsSubPage.MAIN to stringResource(R.string.settings_general),
    SettingsSubPage.GENERAL to stringResource(R.string.settings_general),
    SettingsSubPage.THEME to stringResource(R.string.settings_theme),
    SettingsSubPage.LAYOUT to stringResource(R.string.settings_layout),
    SettingsSubPage.STYLUS to stringResource(R.string.settings_stylus),
    SettingsSubPage.PLUGINS to stringResource(R.string.plugin_manager_entry),
    SettingsSubPage.PRIVACY to stringResource(R.string.settings_privacy_advanced),
    SettingsSubPage.AUTHOR to stringResource(R.string.settings_author_profile),
    SettingsSubPage.STATISTICS to stringResource(R.string.settings_creation_stats),
    SettingsSubPage.SYNC to stringResource(R.string.settings_sync),
    SettingsSubPage.ABOUT to stringResource(R.string.settings_about),
)
