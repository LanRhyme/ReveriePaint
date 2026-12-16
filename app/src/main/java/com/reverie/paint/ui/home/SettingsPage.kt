/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.reverie.paint.ui.components.ReSettingsScrollContainer
import com.reverie.paint.ui.components.ReTopRightScrollIndicator
import com.reverie.paint.ui.components.verticalFeatherEdge
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.parseColor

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
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val isTabletLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
            com.reverie.paint.core.DeviceUtils.isTablet(context)

    var subPage by remember {
        mutableStateOf(
            if (vm.settingsInitialSubPage == "STYLUS") SettingsSubPage.STYLUS
            else if (vm.settingsInitialSubPage == "GENERAL") SettingsSubPage.GENERAL
            else if (vm.settingsInitialSubPage == "LAYOUT") SettingsSubPage.LAYOUT
            else if (vm.settingsInitialSubPage == "PRIVACY") SettingsSubPage.PRIVACY
            else if (vm.settingsInitialSubPage == "AUTHOR") SettingsSubPage.AUTHOR
            else if (vm.settingsInitialSubPage == "STATISTICS") SettingsSubPage.STATISTICS
            else if (isTabletLandscape) SettingsSubPage.GENERAL
            else SettingsSubPage.MAIN,
        )
    }

    androidx.compose.runtime.LaunchedEffect(isTabletLandscape) {
        if (isTabletLandscape && subPage == SettingsSubPage.MAIN) {
            subPage = SettingsSubPage.GENERAL
        }
    }

    androidx.compose.runtime.LaunchedEffect(vm.settingsInitialSubPage) {
        if (vm.settingsInitialSubPage == "GENERAL") {
            subPage = SettingsSubPage.GENERAL
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "STYLUS") {
            subPage = SettingsSubPage.STYLUS
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "THEME") {
            subPage = SettingsSubPage.THEME
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "LAYOUT") {
            subPage = SettingsSubPage.LAYOUT
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "PRIVACY") {
            subPage = SettingsSubPage.PRIVACY
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "AUTHOR") {
            subPage = SettingsSubPage.AUTHOR
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "STATISTICS") {
            subPage = SettingsSubPage.STATISTICS
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "ABOUT") {
            subPage = SettingsSubPage.ABOUT
            vm.settingsInitialSubPage = "MAIN"
        } else if (vm.settingsInitialSubPage == "PLUGINS") {
            subPage = SettingsSubPage.PLUGINS
            vm.settingsInitialSubPage = "MAIN"
        }
    }

    androidx.activity.compose.BackHandler(enabled = !isTabletLandscape && subPage != SettingsSubPage.MAIN) {
        subPage = SettingsSubPage.MAIN
    }

    // 主页内嵌时无退出入口；绘画页覆盖层通过 onExit 返回画布
    androidx.activity.compose.BackHandler(enabled = isTabletLandscape || subPage == SettingsSubPage.MAIN) {
        onExit()
    }

    val colors = Theme.current

    val hasCustomBg = vm.homeCustomBgEnabled && vm.getHomeCustomBgFile() != null

    var searchQuery by remember { mutableStateOf("") }

    if (isTabletLandscape) {
        // ==========================================
        // 平板横屏 Material 双栏布局（左侧复用设置主页分组卡片，宽度收窄且不显示滚动条）
        // ==========================================
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(if (hasCustomBg) Color.Transparent else colors.bg)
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
                        hasCustomBg = hasCustomBg,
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
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalSettingsContentMaxWidth provides 840.dp,
                    ) {
                        AnimatedContent(
                            targetState = subPage,
                            transitionSpec = {
                                if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    fadeIn(Motion.exitTween(180)).togetherWith(fadeOut(Motion.exitTween(140)))
                                }
                            },
                            label = "TabletDetailTransition",
                            modifier = Modifier.fillMaxSize(),
                        ) { target ->
                            when (target) {
                                SettingsSubPage.GENERAL -> GeneralSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.THEME -> ThemeSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.LAYOUT -> LayoutSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.STYLUS -> StylusSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.PRIVACY -> PrivacyAdvancedSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.AUTHOR -> AuthorSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.STATISTICS -> StatisticsSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.SYNC -> SyncSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.PLUGINS -> PluginSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.ABOUT -> AboutSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                                SettingsSubPage.MAIN -> GeneralSettingsSubPage(vm = vm, showBackButton = false, onBack = onExit)
                            }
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
                .background(if (hasCustomBg) Color.Transparent else colors.bg)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            AnimatedContent(
                targetState = subPage,
                transitionSpec = {
                    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else if (targetState != SettingsSubPage.MAIN) {
                        (slideInHorizontally(Motion.enterSpring()) { it / 4 } + fadeIn(Motion.exitTween(180)))
                            .togetherWith(slideOutHorizontally(Motion.exitTween(180)) { -it / 4 } + fadeOut(Motion.exitTween(140)))
                    } else {
                        (slideInHorizontally(Motion.enterSpring()) { -it / 4 } + fadeIn(Motion.exitTween(180)))
                            .togetherWith(slideOutHorizontally(Motion.exitTween(180)) { it / 4 } + fadeOut(Motion.exitTween(140)))
                    }
                },
                label = "SettingsSubPageTransition",
            ) { page ->
            when (page) {
                SettingsSubPage.MAIN -> {
                    SettingsMainPage(
                        vm = vm,
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onNavigate = { page ->
                            searchQuery = ""
                            subPage = page
                        },
                        hasCustomBg = hasCustomBg,
                    )
                }

                SettingsSubPage.GENERAL -> {
                    GeneralSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.THEME -> {
                    ThemeSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.LAYOUT -> {
                    LayoutSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.STYLUS -> {
                    StylusSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.PRIVACY -> {
                    PrivacyAdvancedSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.AUTHOR -> {
                    AuthorSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.STATISTICS -> {
                    StatisticsSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.SYNC -> {
                    SyncSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.PLUGINS -> {
                    PluginSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }

                SettingsSubPage.ABOUT -> {
                    AboutSettingsSubPage(
                        vm = vm,
                        onBack = { subPage = SettingsSubPage.MAIN },
                    )
                }
            }
        }
    }
}
}

@Composable
private fun SettingsMainPage(
    vm: PaintViewModel,
    query: String,
    onQueryChange: (String) -> Unit,
    onNavigate: (SettingsSubPage) -> Unit,
    hasCustomBg: Boolean = false,
    selectedSubPage: SettingsSubPage? = null,
    compactPadding: Boolean = false,
    showScrollIndicator: Boolean = true,
) {
    val colors = Theme.current

    ReSettingsScrollContainer(
        backgroundColor = if (hasCustomBg) Color.Transparent else colors.bg,
        horizontalAlignment = Alignment.CenterHorizontally,
        showScrollIndicator = showScrollIndicator,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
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
                    enter = Motion.expandEnter(),
                    exit = Motion.collapseExit(),
                ) {
                    Column {
                        SettingsSearchResults(
                            query = query,
                            onPick = { row ->
                                SettingsFocus.request(row.title, row.section)
                                onNavigate(row.entry.subPage)
                            },
                        )
                        Spacer(Modifier.height(100.dp))
                    }
                }

                AnimatedVisibility(
                    visible = query.isBlank(),
                    enter = Motion.expandEnter(),
                    exit = Motion.collapseExit(),
                ) {
                    SettingsMainGroups(
                        selectedSubPage = selectedSubPage,
                        onNavigate = onNavigate,
                    )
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
    Column {
            SettingCategoryTitle(stringResource(R.string.settings_group_tools))
            SettingGroup {
                SettingNavGroupItem(
                    icon = R.drawable.ic_settings,
                    title = stringResource(R.string.settings_general),
                    summary = stringResource(R.string.settings_general_sub),
                    shape = settingGroupShape(0, 6),
                    selected = selectedSubPage == SettingsSubPage.GENERAL,
                    onClick = { onNavigate(SettingsSubPage.GENERAL) },
                )
                SettingNavGroupItem(
                    icon = R.drawable.ic_palette,
                    title = stringResource(R.string.settings_theme),
                    summary = stringResource(R.string.settings_nav_theme_sub),
                    shape = settingGroupShape(1, 6),
                    selected = selectedSubPage == SettingsSubPage.THEME,
                    onClick = { onNavigate(SettingsSubPage.THEME) },
                )
                SettingNavGroupItem(
                    icon = R.drawable.ic_panel_frame,
                    title = stringResource(R.string.settings_layout),
                    summary = stringResource(R.string.settings_layout_sub),
                    shape = settingGroupShape(2, 6),
                    selected = selectedSubPage == SettingsSubPage.LAYOUT,
                    onClick = { onNavigate(SettingsSubPage.LAYOUT) },
                )
                SettingNavGroupItem(
                    icon = R.drawable.ic_pencil,
                    title = stringResource(R.string.settings_stylus),
                    summary = stringResource(R.string.settings_nav_stylus_sub),
                    shape = settingGroupShape(3, 6),
                    selected = selectedSubPage == SettingsSubPage.STYLUS,
                    onClick = { onNavigate(SettingsSubPage.STYLUS) },
                )
                SettingNavGroupItem(
                    icon = R.drawable.ic_plugin,
                    title = stringResource(R.string.plugin_manager_entry),
                    summary = stringResource(R.string.plugin_manager_entry_desc),
                    shape = settingGroupShape(4, 6),
                    selected = selectedSubPage == SettingsSubPage.PLUGINS,
                    onClick = { onNavigate(SettingsSubPage.PLUGINS) },
                )
                SettingNavGroupItem(
                    icon = R.drawable.ic_lock,
                    title = stringResource(R.string.settings_privacy_advanced),
                    summary = stringResource(R.string.settings_privacy_advanced_sub),
                    shape = settingGroupShape(5, 6),
                    selected = selectedSubPage == SettingsSubPage.PRIVACY,
                    onClick = { onNavigate(SettingsSubPage.PRIVACY) },
                )
            }

            Spacer(Modifier.height(4.dp))

            SettingCategoryTitle(stringResource(R.string.settings_group_creation_copyright))
            SettingGroup {
                SettingNavGroupItem(
                    icon = R.drawable.ic_author,
                    title = stringResource(R.string.settings_author_profile),
                    summary = stringResource(R.string.settings_nav_author_sub),
                    shape = settingGroupShape(0, 2),
                    selected = selectedSubPage == SettingsSubPage.AUTHOR,
                    onClick = { onNavigate(SettingsSubPage.AUTHOR) },
                )
                SettingNavGroupItem(
                    icon = R.drawable.ic_chart_bar,
                    title = stringResource(R.string.settings_creation_stats),
                    summary = stringResource(R.string.settings_nav_stats_sub),
                    shape = settingGroupShape(1, 2),
                    selected = selectedSubPage == SettingsSubPage.STATISTICS,
                    onClick = { onNavigate(SettingsSubPage.STATISTICS) },
                )
            }

            Spacer(Modifier.height(4.dp))

            SettingCategoryTitle(stringResource(R.string.settings_group_sync))
            SettingGroup {
                SettingNavGroupItem(
                    icon = R.drawable.ic_cloud,
                    title = stringResource(R.string.settings_sync),
                    summary = stringResource(R.string.settings_nav_sync_sub),
                    shape = settingGroupShape(0, 1),
                    selected = selectedSubPage == SettingsSubPage.SYNC,
                    onClick = { onNavigate(SettingsSubPage.SYNC) },
                )
            }

            Spacer(Modifier.height(4.dp))

            SettingCategoryTitle(stringResource(R.string.settings_group_app_info))
            SettingGroup {
                SettingNavGroupItem(
                    icon = R.drawable.ic_info_circle,
                    title = stringResource(R.string.settings_about),
                    summary = stringResource(R.string.settings_nav_about_sub),
                    badge = "v${com.reverie.paint.BuildConfig.VERSION_NAME}",
                    shape = settingGroupShape(0, 1),
                    selected = selectedSubPage == SettingsSubPage.ABOUT,
                    onClick = { onNavigate(SettingsSubPage.ABOUT) },
                )
            }

            Spacer(Modifier.height(100.dp))
    }
}