/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import top.reverienook.revo.ui.RevoBadge
import top.reverienook.revo.ui.RevoChevronIcon
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingGroupScope
import top.reverienook.revo.ui.RevoSettingItem
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoSettingsScrollContainer
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
import top.reverienook.revo.ui.revoHover

private val ToolbarHeight = 56.dp

@Composable
internal fun SettingsMainPage(
    vm: PaintViewModel,
    scrollState: ScrollState,
    onNavigate: (SettingsSubPage) -> Unit,
    selectedSubPage: SettingsSubPage? = null,
    showScrollIndicator: Boolean = true,
) {
    val focusManager = LocalFocusManager.current
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val resultsScroll = rememberScrollState()
    fun closeSearch() {
        focusManager.clearFocus()
        query = ""
        searching = false
    }
    BackHandler(enabled = searching) { closeSearch() }
    LaunchedEffect(query) { resultsScroll.scrollTo(0) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val colors = RevoTheme.colors
        val title = stringResource(R.string.settings_title)
        // 单栏跟随列表折叠大标题，小高度或双栏直接显示紧凑标题。
        val expanded = !searching && selectedSubPage == null && maxHeight >= 520.dp
        val extra = if (expanded) (maxHeight * 0.21f).coerceAtMost(184.dp) else 0.dp
        val extraPx = with(LocalDensity.current) { extra.roundToPx() }
        val width = Modifier.widthIn(max = 680.dp).fillMaxWidth()
        RevoSettingsScrollContainer(
            modifier = Modifier.padding(top = ToolbarHeight),
            scrollState = if (searching) resultsScroll else scrollState,
            horizontalAlignment = Alignment.CenterHorizontally,
            showScrollIndicator = showScrollIndicator,
            edgeHeight = 12.dp,
        ) {
            Column(width.padding(horizontal = 16.dp).clearFocusOnTap(focusManager)) {
                if (expanded) {
                    Box(Modifier.fillMaxWidth().height(extra), contentAlignment = Alignment.Center) {
                        Text(
                            title,
                            modifier = Modifier.clearAndSetSemantics {}.graphicsLayer {
                                translationY = -ToolbarHeight.toPx() / 2
                                alpha = (1f - 1.6f * scrollState.value / extraPx).coerceIn(0f, 1f)
                            },
                            color = colors.text,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (query.isNotBlank()) {
                    SettingsSearchResults(query, onPick = { row ->
                        closeSearch()
                        SettingsFocus.request(row.entry.subPage, row.title, row.section)
                        onNavigate(row.entry.subPage)
                    })
                } else {
                    SettingsMainGroups(selectedSubPage) { page ->
                        if (searching) closeSearch()
                        onNavigate(page)
                    }
                }
                Spacer(Modifier.height(108.dp))
            }
        }

        Row(
            width.offset { IntOffset(0, (extraPx - scrollState.value).coerceAtLeast(0)) }
                .height(ToolbarHeight).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searching) {
                val requester = remember { FocusRequester() }
                RevoIconButton(stringResource(R.string.common_back), ::closeSearch, tint = colors.text) { tint, size ->
                    Icon(painterResource(R.drawable.ic_arrow_left), null, Modifier.size(size), tint)
                }
                SettingsSearchBar(query, { query = it }, vm, Modifier.weight(1f).focusRequester(requester))
                LaunchedEffect(requester) { requester.requestFocus() }
            } else {
                Text(
                    title,
                    modifier = Modifier.weight(1f).padding(start = 10.dp).semantics { heading() }
                        .graphicsLayer {
                            alpha = if (extraPx == 0) 1f
                            else (1f - (extraPx - scrollState.value) / ToolbarHeight.toPx()).coerceIn(0f, 1f)
                        },
                    fontSize = 23.sp,
                    color = colors.text,
                    fontWeight = FontWeight.SemiBold,
                )
                RevoIconButton(
                    stringResource(R.string.common_search),
                    onClick = { searching = true },
                    tint = colors.text,
                    iconSize = 24.dp,
                ) { tint, size ->
                    Icon(painterResource(R.drawable.ic_search), null, Modifier.size(size), tint)
                }
            }
        }
    }
}

@Composable
private fun SettingsMainGroups(
    selectedSubPage: SettingsSubPage?,
    onNavigate: (SettingsSubPage) -> Unit,
) {
    fun RevoSettingGroupScope.link(
        page: SettingsSubPage,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @StringRes summary: Int,
        badge: String? = null,
    ) {
        item(key = page) {
            val label = stringResource(title)
            val description = stringResource(summary)
            val onClick = { onNavigate(page) }
            if (selectedSubPage == null) {
                RevoSettingNavigation(
                    title = label,
                    summary = description,
                    icon = { Icon(painterResource(icon), null) },
                    badge = badge,
                    onClick = onClick,
                )
            } else {
                SettingsPaneDestination(label, description, icon, badge, selectedSubPage == page, onClick)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        RevoSettingGroup {
            link(
                SettingsSubPage.GENERAL, R.drawable.ic_settings,
                R.string.settings_general, R.string.settings_general_sub,
            )
            link(
                SettingsSubPage.THEME, R.drawable.ic_palette,
                R.string.settings_theme, R.string.settings_nav_theme_sub,
            )
            link(
                SettingsSubPage.LAYOUT, R.drawable.ic_panel_frame,
                R.string.settings_layout, R.string.settings_layout_sub,
            )
        }
        RevoSettingGroup {
            link(
                SettingsSubPage.STYLUS, R.drawable.ic_pencil,
                R.string.settings_stylus, R.string.settings_nav_stylus_sub,
            )
            link(
                SettingsSubPage.PLUGINS, R.drawable.ic_plugin,
                R.string.plugin_manager_entry, R.string.plugin_manager_entry_desc,
            )
            link(
                SettingsSubPage.PRIVACY, R.drawable.ic_lock,
                R.string.settings_privacy_advanced, R.string.settings_privacy_advanced_sub,
            )
        }
        RevoSettingGroup {
            link(
                SettingsSubPage.AUTHOR, R.drawable.ic_author,
                R.string.settings_author_profile, R.string.settings_nav_author_sub,
            )
            link(
                SettingsSubPage.STATISTICS, R.drawable.ic_chart_bar,
                R.string.settings_creation_stats, R.string.settings_nav_stats_sub,
            )
            link(
                SettingsSubPage.SYNC, R.drawable.ic_cloud,
                R.string.settings_sync, R.string.settings_nav_sync_sub,
            )
        }
        RevoSettingGroup {
            link(
                SettingsSubPage.ABOUT, R.drawable.ic_info_circle,
                R.string.settings_about, R.string.settings_nav_about_sub,
                badge = "v${BuildConfig.VERSION_NAME}",
            )
        }
    }
}

// 双栏是常驻的单选目录，选中底色和点击范围固定，只有内容响应按压
@Composable
private fun SettingsPaneDestination(
    title: String,
    summary: String,
    @DrawableRes icon: Int,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val source = remember { MutableInteractionSource() }
    val tint by animateColorAsState(
        colors.accent.copy(alpha = if (selected) 0.15f else 0f),
        RevoTheme.motion.colorSpec(),
        label = "settingsPaneSelection",
    )
    RevoSettingItem(
        title = title,
        summary = summary,
        icon = { Icon(painterResource(icon), null) },
        selected = selected,
        modifier = Modifier
            .background(tint)
            .revoHover(color = if (selected && !RevoTheme.current.dark) Color.White else Color.Unspecified)
            .selectable(selected, source, indication = null, role = Role.Tab, onClick = onClick)
            .pressScale(source, pressedScale = 0.985f),
    ) {
        if (badge != null) {
            RevoBadge(badge, containerColor = colors.accent.copy(alpha = 0.15f), contentColor = colors.accent)
            Spacer(Modifier.width(8.dp))
        }
        RevoChevronIcon(
            expanded = false,
            modifier = Modifier.rotate(if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f),
            tint = if (selected) colors.accent.copy(alpha = 0.8f) else colors.subText.copy(alpha = 0.45f),
            size = 16.dp,
        )
    }
}
