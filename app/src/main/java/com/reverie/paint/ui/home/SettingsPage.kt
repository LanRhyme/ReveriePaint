/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.transition.PanelContent
import com.reverie.paint.ui.theme.PaintRevoTheme
import top.reverienook.revo.ui.RevoTheme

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

    val directoryScroll = rememberScrollState()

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
                        scrollState = directoryScroll,
                        selectedSubPage = subPage,
                        onNavigate = { subPage = it },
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
                        PanelContent(
                            targetState = subPage,
                            resize = false,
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
            PanelContent(
                targetState = subPage,
                depth = { if (it == SettingsSubPage.MAIN) 0 else 1 },
                resize = false,
                label = "SettingsSubPageTransition",
            ) { page ->
                if (page == SettingsSubPage.MAIN) {
                    SettingsMainPage(
                        vm = vm,
                        scrollState = directoryScroll,
                        onNavigate = { subPage = it },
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
