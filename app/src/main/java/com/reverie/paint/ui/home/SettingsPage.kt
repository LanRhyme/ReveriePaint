// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.studio.home.SettingsShell
import com.reverie.paint.ui.theme.PaintRevoTheme

typealias SettingsSubPage = com.reverie.paint.studio.home.SettingsSubPage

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

    SettingsShell(
        page = subPage,
        onNavigate = { subPage = it },
        selection = SettingsFocus,
        twoPane = isTabletLandscape,
        onExit = onExit,
        inputGuard = { Modifier.settingsInputGuard(vm) },
        hostBackHandler = { androidx.activity.compose.BackHandler(onBack = it) },
        searchRows = { settingsSearchRows() },
        pages = SettingsSubPage.entries.toSet(),
        version = "v${com.reverie.paint.BuildConfig.VERSION_NAME}",
    ) { page, showBackButton, onBack ->
        SettingsDetail(page, vm, showBackButton, onBack)
    }
}

@Composable
private fun SettingsDetail(
    page: SettingsSubPage,
    vm: PaintViewModel,
    showBackButton: Boolean,
    onBack: () -> Unit,
) {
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
