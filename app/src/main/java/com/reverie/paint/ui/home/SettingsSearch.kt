/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.telemetry.TelemetryReporter
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoTheme

internal data class SettingsSearchRow(
    val entry: SettingsSearchEntry,
    val title: String,
    val summary: String,
    val section: String,
    val pageTitle: String,
)

private const val MAX_PINYIN_FORMS = 16

/**
 * 把一行文案展开成可检索的拼音形态: 带空格全拼、去空格全拼、首字母。
 * 多音字会展开成多组 (上限 [MAX_PINYIN_FORMS]), 没有汉字时返回空表。
 */
private fun pinyinForms(text: String): List<String> {
    val units = mutableListOf<List<String>>()
    val latin = StringBuilder()
    var hasHan = false

    fun flushLatin() {
        if (latin.isNotEmpty()) {
            units += listOf(latin.toString())
            latin.setLength(0)
        }
    }

    for (char in text.lowercase()) {
        val readings = PinyinTable.readingsOf(char)
        if (readings != null) {
            flushLatin()
            units += readings
            hasHan = true
        } else if (!char.isWhitespace()) {
            latin.append(char)
        } else {
            flushLatin()
        }
    }
    flushLatin()
    if (!hasHan) return emptyList()

    var combos = listOf(emptyList<String>())
    for (unit in units) {
        combos = combos.flatMap { prefix -> unit.map { reading -> prefix + reading } }.take(MAX_PINYIN_FORMS)
    }
    return combos.flatMap { combo ->
        val spaced = combo.joinToString(" ")
        listOf(
            spaced,
            spaced.replace(" ", ""),
            combo.joinToString("") { it.first().toString() },
        )
    }
}

private fun rowEnterTransition(index: Int, motion: RevoMotion): EnterTransition =
    if (motion == RevoMotion.Off) {
        EnterTransition.None
    } else {
        fadeIn(tween(durationMillis = 160, delayMillis = (index * 22).coerceAtMost(220))) +
            slideInVertically(motion.enterSpring()) { it / 6 }
    }

/** 点搜索框以外的区域时让出焦点, 否则胶囊会一直停在聚焦态并挡住画布快捷键 */
internal fun Modifier.clearFocusOnTap(focusManager: FocusManager): Modifier =
    this.pointerInput(focusManager) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            focusManager.clearFocus()
        }
    }

@Composable
internal fun SettingsSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    RevoSearchBar(
        query = query,
        onQueryChange = onQueryChange,
        placeholder = stringResource(R.string.settings_search_hint),
        clearDescription = stringResource(R.string.clear),
        modifier = modifier.settingsInputGuard(vm),
    )
}

@Composable
internal fun SettingsSearchResults(
    query: String,
    onPick: (SettingsSearchRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion
    val focusManager = LocalFocusManager.current
    val entries = remember { settingsSearchIndex(TelemetryReporter.isConfigured) }
    val pageTitles = settingsSubPageTitles()
    val rows = entries.map { entry ->
        SettingsSearchRow(
            entry = entry,
            title = stringResource(entry.titleRes),
            summary = entry.summaryRes?.let { stringResource(it) } ?: "",
            section = stringResource(entry.sectionRes),
            pageTitle = pageTitles.getValue(entry.subPage),
        )
    }
    val tokens = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    val haystacks = remember(rows) {
        rows.map { row ->
            val raw = "${row.title} ${row.summary} ${row.section} ${row.pageTitle}".lowercase()
            listOf(raw) + pinyinForms(raw)
        }
    }
    val matches = if (tokens.isEmpty()) {
        emptyList()
    } else {
        rows.indices
            .filter { index -> haystacks[index].any { haystack -> tokens.all { haystack.contains(it) } } }
            .map { rows[it] }
    }

    // 每次查询变化重播一次逐项入场
    var generation by remember { mutableIntStateOf(0) }
    LaunchedEffect(query) { generation++ }

    if (matches.isEmpty()) {
        Text(
            text = stringResource(R.string.settings_search_empty),
            color = colors.subText,
            fontSize = 13.sp,
            modifier = modifier.padding(vertical = 12.dp),
        )
        return
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        matches.forEachIndexed { index, row ->
            key(row.entry.titleRes, row.entry.subPage) {
                var shown by remember { mutableStateOf(false) }
                LaunchedEffect(generation) {
                    shown = false
                    withFrameNanos { }
                    shown = true
                }
                AnimatedVisibility(
                    visible = shown,
                    enter = rowEnterTransition(index, motion),
                    exit = if (motion == RevoMotion.Off) ExitTransition.None else fadeOut(motion.exitTween(90)),
                ) {
                    RevoSettingCard(first = index == 0, last = index == matches.lastIndex) {
                        RevoSettingNavigation(
                            title = row.title,
                            summary = row.summary.ifBlank { row.section },
                            badge = row.pageTitle,
                            onClick = {
                                focusManager.clearFocus()
                                onPick(row)
                            },
                        )
                    }
                }
            }
        }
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
