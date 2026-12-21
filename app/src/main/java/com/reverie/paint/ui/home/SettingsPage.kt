/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.theme.PaintRevoTheme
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

@Composable
fun SettingsPageContent(
    vm: PaintViewModel,
    onExit: () -> Unit = {},
) {
    PaintRevoTheme(vm) {
        SettingsContent(vm, onExit)
    }
}

@Composable
private fun SettingsContent(vm: PaintViewModel, onExit: () -> Unit) {
    val motion = RevoTheme.motion
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val isTabletLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
            com.reverie.paint.core.DeviceUtils.isTablet(context)

    val initialPage = SettingsSubPage.entries.firstOrNull { it.name == vm.settingsInitialSubPage }
    var subPage by remember {
        mutableStateOf(initialPage ?: SettingsSubPage.MAIN)
    }

    androidx.compose.runtime.LaunchedEffect(isTabletLandscape, initialPage) {
        if (initialPage != null && initialPage != SettingsSubPage.MAIN) {
            subPage = initialPage
            vm.settingsInitialSubPage = "MAIN"
        } else if (isTabletLandscape && subPage == SettingsSubPage.MAIN) {
            subPage = SettingsSubPage.GENERAL
        }
    }

    androidx.activity.compose.BackHandler(enabled = !isTabletLandscape && subPage != SettingsSubPage.MAIN) {
        subPage = SettingsSubPage.MAIN
    }

    // 主页内嵌时无退出入口；绘画页覆盖层通过 onExit 返回画布
    androidx.activity.compose.BackHandler(enabled = isTabletLandscape || subPage == SettingsSubPage.MAIN) {
        onExit()
    }

    // 主页和画布的设置宿主负责绘制底色、壁纸或流光，子页保持透明。
    val colors = RevoTheme.colors

    var searchQuery by remember { mutableStateOf("") }

    if (isTabletLandscape) {
        // ==========================================
        // 平板横屏 Material 双栏布局（左侧复用设置主页分组卡片，宽度收窄且不显示滚动条）
        // ==========================================
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            val leftWidth = (maxWidth * 0.32f).coerceIn(320.dp, 430.dp)
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(leftWidth)
                        .fillMaxHeight(),
                ) {
                    SettingsMainPage(
                        vm = vm,
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        selectedSubPage = subPage,
                        onNavigate = { target ->
                            searchQuery = ""
                            subPage = target
                        },
                        compactPadding = false,
                        showScrollIndicator = false,
                    )
                }

                // Subtle Material divider between list & detail panes
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(colors.hairline),
                )

                // Right: Detail Content Pane (参考系统设置双栏比例，卡片贴合右侧留白)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    CompositionLocalProvider(
                        LocalSettingsContentMaxWidth provides 840.dp,
                    ) {
                        AnimatedContent(
                            targetState = subPage,
                            transitionSpec = {
                                if (motion == RevoMotion.Off) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    fadeIn(motion.exitTween(180)).togetherWith(fadeOut(motion.exitTween(140)))
                                }
                            },
                            label = "TabletDetailTransition",
                            modifier = Modifier.fillMaxSize(),
                        ) { target ->
                            SettingsDetail(target, vm, showBackButton = false, onBack = onExit)
                        }
                    }
                }
            }
        }
    } else {
        // ==========================================
        // 手机 / 竖屏单栏下钻布局
        // ==========================================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            AnimatedContent(
                targetState = subPage,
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
            ) { page ->
                if (page == SettingsSubPage.MAIN) {
                    SettingsMainPage(
                        vm = vm,
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onNavigate = { target ->
                            searchQuery = ""
                            subPage = target
                        },
                    )
                } else {
                    SettingsDetail(page, vm, showBackButton = true) { subPage = SettingsSubPage.MAIN }
                }
            }
        }
    }
}

@Composable
private fun SettingsDetail(
    page: SettingsSubPage,
    vm: PaintViewModel,
    showBackButton: Boolean,
    onBack: () -> Unit,
) {
    // 双栏过渡时新旧页面同时存在，只有目标页可以消费搜索请求
    val request = SettingsFocus.pending?.takeIf { it.page == page }
    CompositionLocalProvider(LocalSettingsRequest provides request) {
        when (page) {
            SettingsSubPage.MAIN, SettingsSubPage.GENERAL ->
                GeneralSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.THEME -> ThemeSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.LAYOUT -> LayoutSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.STYLUS -> StylusSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.PLUGINS -> PluginSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.PRIVACY ->
                PrivacyAdvancedSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.AUTHOR -> AuthorSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.STATISTICS ->
                StatisticsSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.SYNC -> SyncSettingsSubPage(vm, showBackButton = showBackButton, onBack = onBack)
            SettingsSubPage.ABOUT -> AboutSettingsSubPage(vm = vm, showBackButton = showBackButton, onBack = onBack)
        }
    }
}

@Composable
private fun SettingsMainPage(
    vm: PaintViewModel,
    query: String,
    onQueryChange: (String) -> Unit,
    onNavigate: (SettingsSubPage) -> Unit,
    selectedSubPage: SettingsSubPage? = null,
    compactPadding: Boolean = false,
    showScrollIndicator: Boolean = true,
) {
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion

    RevoSettingsScrollContainer(
        horizontalAlignment = Alignment.CenterHorizontally,
        showScrollIndicator = showScrollIndicator,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .padding(
                    horizontal = if (compactPadding) 16.dp else 20.dp,
                    vertical = if (compactPadding) 18.dp else 24.dp,
                ),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                color = colors.text,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.settings_main_desc),
                color = colors.subText,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 12.dp),
            )

            SettingsSearchBar(
                query = query,
                onQueryChange = onQueryChange,
                vm = vm,
                modifier = Modifier.padding(bottom = 12.dp),
            )

            Column(modifier = Modifier.clearFocusOnTap(LocalFocusManager.current)) {
                AnimatedVisibility(
                    visible = query.isNotBlank(),
                    enter = motion.expandEnter(),
                    exit = motion.collapseExit(),
                ) {
                    Column {
                        SettingsSearchResults(
                            query = query,
                            onPick = { row ->
                                SettingsFocus.request(row.entry.subPage, row.title, row.section)
                                onNavigate(row.entry.subPage)
                            },
                        )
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
    selectedSubPage: SettingsSubPage? = null,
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

    RevoSettingGroup(title = stringResource(R.string.settings_group_tools)) {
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
    Spacer(Modifier.height(4.dp))
    RevoSettingGroup(title = stringResource(R.string.settings_group_creation_copyright)) {
        link(
            SettingsSubPage.AUTHOR, R.drawable.ic_author,
            R.string.settings_author_profile, R.string.settings_nav_author_sub,
        )
        link(
            SettingsSubPage.STATISTICS, R.drawable.ic_chart_bar,
            R.string.settings_creation_stats, R.string.settings_nav_stats_sub,
        )
    }
    Spacer(Modifier.height(4.dp))
    RevoSettingGroup(title = stringResource(R.string.settings_group_sync)) {
        link(
            SettingsSubPage.SYNC, R.drawable.ic_cloud,
            R.string.settings_sync, R.string.settings_nav_sync_sub,
        )
    }
    Spacer(Modifier.height(4.dp))
    RevoSettingGroup(title = stringResource(R.string.settings_group_app_info)) {
        link(
            SettingsSubPage.ABOUT, R.drawable.ic_info_circle,
            R.string.settings_about, R.string.settings_nav_about_sub,
            badge = "v${com.reverie.paint.BuildConfig.VERSION_NAME}",
        )
    }
    Spacer(Modifier.height(100.dp))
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
