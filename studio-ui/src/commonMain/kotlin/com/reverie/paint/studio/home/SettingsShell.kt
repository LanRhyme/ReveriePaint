/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSearchBar
import top.reverienook.revo.ui.RevoBadge
import top.reverienook.revo.ui.RevoChevronIcon
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingGroupScope
import top.reverienook.revo.ui.RevoSettingItem
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoSettingsScrollContainer
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
import top.reverienook.revo.ui.revoHover

enum class SettingsSubPage {
    MAIN,
    GENERAL,
    THEME,
    LAYOUT,
    STYLUS,
    PRIVACY,
    AUTHOR,
    STATISTICS,
    SYNC,
    PLUGINS,
    ABOUT,
}


/** Hosts supply only their supported destinations, search index and platform details. */
@Composable
fun SettingsShell(
    page: SettingsSubPage,
    onNavigate: (SettingsSubPage) -> Unit,
    selection: SettingsSelection,
    twoPane: Boolean,
    onExit: () -> Unit,
    searchRows: @Composable () -> List<SettingsSearchRow>,
    pages: Set<SettingsSubPage>,
    version: String? = null,
    showExit: Boolean = false,
    summaryFor: ((SettingsSubPage) -> StringResource)? = null,
    inputGuard: @Composable () -> Modifier = { Modifier },
    hostBackHandler: @Composable (() -> Unit) -> Unit = {},
    details: @Composable (SettingsSubPage, Boolean, () -> Unit) -> Unit,
) {
    val motion = RevoTheme.motion
    val colors = RevoTheme.colors
    var query by remember { mutableStateOf("") }
    // A narrow window removes the directory while a detail page is visible.
    val directoryScroll = rememberScrollState()
    val back = {
        when {
            query.isNotEmpty() -> query = ""
            !twoPane && page != SettingsSubPage.MAIN -> onNavigate(SettingsSubPage.MAIN)
            else -> onExit()
        }
    }
    hostBackHandler(back)

    @Composable
    fun Directory() {
        SettingsMainPage(
            scroll = directoryScroll,
            selection = selection, query = query, onQueryChange = { query = it }, pages = pages,
            selectedSubPage = page.takeIf { twoPane }, version = version, summaryFor = summaryFor,
            onExit = onExit.takeIf { showExit }, inputGuard = inputGuard, searchRows = searchRows,
        ) { target ->
            query = ""
            onNavigate(target)
        }
    }

    @Composable
    fun Detail(target: SettingsSubPage) {
        val request = selection.pending?.takeIf { it.page == target }
        CompositionLocalProvider(
            LocalSettingsSelection provides selection,
            LocalSettingsRequest provides request,
            LocalSettingsContentMaxWidth provides if (twoPane) 840.dp else 640.dp,
        ) {
            details(target, !twoPane, back)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        if (twoPane) {
            val leftWidth = (maxWidth * .32f).coerceIn(320.dp, 430.dp)
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(leftWidth).fillMaxHeight()) {
                    Directory()
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.hairline))
                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        if (motion == RevoMotion.Off) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(motion.exitTween(180)) togetherWith fadeOut(motion.exitTween(140))
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    label = "TabletDetailTransition",
                ) { target -> Detail(target) }
            }
        } else {
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    if (motion == RevoMotion.Off) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else if (targetState != SettingsSubPage.MAIN) {
                        (slideInHorizontally(motion.enterSpring()) { it / 4 } + fadeIn(motion.exitTween(180)))
                            .togetherWith(
                                slideOutHorizontally(motion.exitTween(180)) { -it / 4 } +
                                    fadeOut(motion.exitTween(140)),
                            )
                    } else {
                        (slideInHorizontally(motion.enterSpring()) { -it / 4 } + fadeIn(motion.exitTween(180)))
                            .togetherWith(
                                slideOutHorizontally(motion.exitTween(180)) { it / 4 } + fadeOut(motion.exitTween(140)),
                            )
                    }
                },
                label = "SettingsSubPageTransition",
            ) { target ->
                if (target == SettingsSubPage.MAIN) Directory() else Detail(target)
            }
        }
    }
}

@Composable
private fun SettingsMainPage(
    scroll: ScrollState,
    selection: SettingsSelection,
    query: String,
    onQueryChange: (String) -> Unit,
    pages: Set<SettingsSubPage>,
    selectedSubPage: SettingsSubPage?,
    version: String?,
    summaryFor: ((SettingsSubPage) -> StringResource)?,
    onExit: (() -> Unit)?,
    inputGuard: @Composable () -> Modifier,
    searchRows: @Composable () -> List<SettingsSearchRow>,
    onNavigate: (SettingsSubPage) -> Unit,
) {
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion
    RevoSettingsScrollContainer(
        scrollState = scroll,
        horizontalAlignment = Alignment.CenterHorizontally,
        showScrollIndicator = selectedSubPage == null,
    ) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onExit != null) {
                    SettingsBackButton(onExit)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = stringResource(Res.string.settings_title),
                    color = colors.text,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.settings_main_desc),
                color = colors.subText,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 12.dp),
            )

            val focusManager = LocalFocusManager.current
            val rows = if (query.isBlank()) emptyList() else searchRows()
            val lookup = remember(rows) { SettingsLookup(rows) }
            val matches = remember(query, lookup) { lookup.matches(query) }
            fun pick(row: SettingsSearchRow) {
                focusManager.clearFocus()
                selection.request(row.page, row.title, row.section)
                onNavigate(row.page)
            }
            RevoSearchBar(
                query = query, onQueryChange = onQueryChange,
                onSearch = { matches.firstOrNull()?.let(::pick) },
                placeholder = stringResource(Res.string.settings_search_hint),
                clearDescription = stringResource(Res.string.settings_search_clear),
                modifier = Modifier.padding(bottom = 12.dp).then(inputGuard()),
            )
            Column(modifier = Modifier.clearFocusOnTap(focusManager)) {
                AnimatedVisibility(
                    visible = query.isNotBlank(),
                    enter = motion.expandEnter(),
                    exit = motion.collapseExit(),
                ) {
                    Column {
                        SettingsSearchResults(query, matches, ::pick)
                        Spacer(Modifier.height(100.dp))
                    }
                }

                AnimatedVisibility(
                    visible = query.isBlank(),
                    enter = motion.expandEnter(),
                    exit = motion.collapseExit(),
                ) {
                    Column {
                        SettingsMainGroups(
                            pages = pages, version = version, summaryFor = summaryFor,
                            selectedSubPage = selectedSubPage,
                            onNavigate = onNavigate,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsMainGroups(
    pages: Set<SettingsSubPage>,
    version: String?,
    summaryFor: ((SettingsSubPage) -> StringResource)?,
    selectedSubPage: SettingsSubPage? = null,
    onNavigate: (SettingsSubPage) -> Unit,
) {
    fun RevoSettingGroupScope.link(
        page: SettingsSubPage,
        icon: DrawableResource,
        title: StringResource,
        summary: StringResource,
        badge: String? = null,
    ) {
        if (page !in pages) return
        item(key = page) {
            val label = stringResource(title)
            val description = stringResource(summaryFor?.invoke(page) ?: summary)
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

    RevoSettingGroup(title = stringResource(Res.string.settings_group_tools)) {
        link(
            SettingsSubPage.GENERAL, Res.drawable.ic_settings,
            Res.string.settings_general, Res.string.settings_general_sub,
        )
        link(
            SettingsSubPage.THEME, Res.drawable.ic_palette,
            Res.string.settings_theme, Res.string.settings_nav_theme_sub,
        )
        link(
            SettingsSubPage.LAYOUT, Res.drawable.ic_panel_frame,
            Res.string.settings_layout, Res.string.settings_layout_sub,
        )
        link(
            SettingsSubPage.STYLUS, Res.drawable.ic_pencil,
            Res.string.settings_stylus, Res.string.settings_nav_stylus_sub,
        )
        link(
            SettingsSubPage.PLUGINS, Res.drawable.ic_plugin,
            Res.string.plugin_manager_entry, Res.string.plugin_manager_entry_desc,
        )
        link(
            SettingsSubPage.PRIVACY, Res.drawable.ic_lock,
            Res.string.settings_privacy_advanced, Res.string.settings_privacy_advanced_sub,
        )
    }
    Spacer(Modifier.height(4.dp))
    if (SettingsSubPage.AUTHOR in pages || SettingsSubPage.STATISTICS in pages) {
        RevoSettingGroup(title = stringResource(Res.string.settings_group_creation_copyright)) {
            link(
                SettingsSubPage.AUTHOR, Res.drawable.ic_author,
                Res.string.settings_author_profile, Res.string.settings_nav_author_sub,
            )
            link(
                SettingsSubPage.STATISTICS, Res.drawable.ic_chart_bar,
                Res.string.settings_creation_stats, Res.string.settings_nav_stats_sub,
            )
        }
        Spacer(Modifier.height(4.dp))
    }
    if (SettingsSubPage.SYNC in pages) {
        RevoSettingGroup(title = stringResource(Res.string.settings_group_sync)) {
            link(
                SettingsSubPage.SYNC, Res.drawable.ic_cloud,
                Res.string.settings_sync, Res.string.settings_nav_sync_sub,
            )
        }
        Spacer(Modifier.height(4.dp))
    }
    RevoSettingGroup(title = stringResource(Res.string.settings_group_app_info)) {
        link(
            SettingsSubPage.ABOUT, Res.drawable.ic_info_circle,
            Res.string.settings_about, Res.string.settings_nav_about_sub,
            badge = version,
        )
    }
    Spacer(Modifier.height(100.dp))
}

// 双栏是常驻的单选目录，选中底色和点击范围固定，只有内容响应按压
@Composable
private fun SettingsPaneDestination(
    title: String,
    summary: String,
    icon: DrawableResource,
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
