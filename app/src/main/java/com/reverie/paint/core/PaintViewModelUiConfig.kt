/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Build
import androidx.core.content.edit
import com.reverie.paint.model.*
import com.reverie.paint.model.workspace.WorkspaceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

// 拆分自 PaintViewModel.kt: 同域实现集中于此 (AGENTS.md §6 单文件行数上限)

internal fun PaintViewModel.updateUiOpacity(v: Float) {
    uiOpacity = v
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("uiOpacity", v)
            .apply()
    }
}

internal fun PaintViewModel.updatePopupPanelOpacity(v: Float) {
    popupPanelOpacity = v
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("popupPanelOpacity", v)
            .apply()
    }
}

internal fun PaintViewModel.updateAppUiScale(scale: Float) {
    val sanitized = com.reverie.paint.model.AppScaleConfig.sanitizeUiScale(scale)
    appUiScale = sanitized
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("app_ui_scale", sanitized)
            .apply()
    }
}

internal fun PaintViewModel.updateAppFontScale(scale: Float) {
    val sanitized = com.reverie.paint.model.AppScaleConfig.sanitizeFontScale(scale)
    appFontScale = sanitized
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("app_font_scale", sanitized)
            .apply()
    }
}

internal fun PaintViewModel.updatePaintingUiScale(scale: Float) {
    paintingUiScale = scale.coerceIn(0.70f, 1.40f)
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("paintingUiScale", paintingUiScale)
            .apply()
    }
}

internal fun PaintViewModel.updateUiCornerScale(scale: Float) {
    val safe = if (scale.isNaN()) 1.0f else scale
    val clamped = safe.coerceIn(
        MIN_CORNER_SCALE,
        MAX_CORNER_SCALE,
    )
    uiCornerScale = clamped
    windowHost?.applyCornerScale(clamped)
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("uiCornerScale", clamped)
            .apply()
    }
}

internal fun PaintViewModel.updateLayerRowHeight(height: Int) {
    layerRowHeightDp = height.coerceIn(40, 80)
    if (isAppContextReady()) {
        prefs
            .edit()
            .putInt("layerRowHeightDp", layerRowHeightDp)
            .apply()
    }
}

internal fun PaintViewModel.updateQuickSliderHeight(height: Int) {
    quickSliderHeightDp = height.coerceIn(100, 260)
    if (isAppContextReady()) {
        prefs
            .edit()
            .putInt("quickSliderHeightDp", quickSliderHeightDp)
            .apply()
    }
}

internal fun PaintViewModel.updateQuickSliderStyle(style: QuickSliderStyle) {
    quickSliderStyle = style
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("quick_slider_style", style.id)
            .apply()
    }
}

internal fun PaintViewModel.updateLeftHandMode(enabled: Boolean) {
    leftHandMode = enabled
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("leftHandMode", enabled)
            .apply()
    }
}

internal fun PaintViewModel.updateFloatingUiEnabled(enabled: Boolean) {
    selectLegacyWorkspace(enabled)
    floatingUiConfig = floatingUiConfig.copy(enabled = enabled)
    persistFloatingUiConfig()
}

internal fun PaintViewModel.applyFloatingLayout(config: FloatingUiConfig) {
    floatingUiConfig = config.copy(enabled = floatingUiConfig.enabled)
    persistFloatingUiConfig()
}

internal fun PaintViewModel.updateFloatingUiScale(scale: Float) {
    floatingUiConfig = floatingUiConfig.copy(scale = scale.coerceIn(0.70f, 1.40f))
    persistFloatingUiConfig()
}

internal fun PaintViewModel.updateFloatingUiPanelOrder(order: List<String>) {
    floatingUiConfig = floatingUiConfig.copy(panelOrder = order)
    persistFloatingUiConfig()
}

internal fun PaintViewModel.resetFloatingUiEdges() {
    floatingUiConfig = floatingUiConfig.copy(
        topBarPosition = com.reverie.paint.model.PanelPosition(com.reverie.paint.model.PanelEdge.TOP, com.reverie.paint.model.PanelAlignment.END),
        toolRailPosition = com.reverie.paint.model.PanelPosition(com.reverie.paint.model.PanelEdge.LEFT, com.reverie.paint.model.PanelAlignment.START),
        sliderRailPosition = com.reverie.paint.model.PanelPosition(com.reverie.paint.model.PanelEdge.LEFT, com.reverie.paint.model.PanelAlignment.END),
        marginDp = 12,
        scale = 1.0f,
        topBarActionIds = emptyList(),
        panelOrder = com.reverie.paint.model.FloatingUiConfig.DEFAULT_PANEL_ORDER,
    )
    persistFloatingUiConfig()
}

internal fun PaintViewModel.persistFloatingUiConfig() {
    if (isAppContextReady()) prefs.edit().putFloatingUi(floatingUiConfig).apply()
}

// First-run confirmation and the layout editor use the same keys, in one preferences transaction.
private fun SharedPreferences.Editor.putFloatingUi(config: FloatingUiConfig): SharedPreferences.Editor =
    this
        .putBoolean("floatingUi_enabled", config.enabled)
        .putString("floatingUi_topBarEdge", config.topBarPosition.edge.name)
        .putString("floatingUi_topBarAlign", config.topBarPosition.alignment.name)
        .putString("floatingUi_toolRailEdge", config.toolRailPosition.edge.name)
        .putString("floatingUi_toolRailAlign", config.toolRailPosition.alignment.name)
        .putString("floatingUi_sliderRailEdge", config.sliderRailPosition.edge.name)
        .putString("floatingUi_sliderRailAlign", config.sliderRailPosition.alignment.name)
        .putInt("floatingUi_marginDp", config.marginDp)
        .putFloat("floatingUi_scale", config.scale)
        .putString("floatingUi_topBarActions", config.topBarActionIds.joinToString(","))
        .putString("floatingUi_panelOrder", config.panelOrder.joinToString(","))

internal fun PaintViewModel.updateLayerHeaderInheritAlpha(enabled: Boolean) {
    layerHeaderInheritAlpha = enabled
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("layerHeaderInheritAlpha", enabled)
            .apply()
    }
}

internal fun PaintViewModel.updateSelectionMaskColor(hex: String) {
    selectionMaskColorHex = hex
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("selection_mask_color", hex)
            .apply()
    }
}

internal fun PaintViewModel.updateSelectionMaskOpacity(opacity: Float) {
    selectionMaskOpacity = opacity.coerceIn(0.10f, 0.90f)
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("selection_mask_opacity", selectionMaskOpacity)
            .apply()
    }
}

internal fun PaintViewModel.updateCanvasBgColor(hex: String) {
    canvasBgColorHex = hex
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("canvasBgColor", hex)
            .apply()
    }
    applyCurrentTheme()
}

internal fun PaintViewModel.updateFitCanvasToEdges(enabled: Boolean) {
    fitCanvasToEdges = enabled
    if (isAppContextReady()) {
        prefs.edit().putBoolean("fit_canvas_to_edges", enabled).apply()
    }
}

internal fun PaintViewModel.updateCanvasGridEnabled(enabled: Boolean) {
    canvasGridEnabled = enabled
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("canvas_grid_enabled", enabled)
            .apply()
    }
}

internal fun PaintViewModel.updateCanvasGridOpacity(opacity: Float) {
    val clamped = opacity.coerceIn(0.05f, 0.60f)
    canvasGridOpacity = clamped
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("canvas_grid_opacity", clamped)
            .apply()
    }
}

internal fun PaintViewModel.updateCanvasGridSizeDp(sizeDp: Int) {
    val clamped = sizeDp.coerceIn(12, 48)
    canvasGridSizeDp = clamped
    if (isAppContextReady()) {
        prefs
            .edit()
            .putInt("canvas_grid_size_dp", clamped)
            .apply()
    }
}

// 保留旧版键名，确保主题切换与启动恢复使用相同的偏好设置。
internal const val PREF_MONET_ENABLED = "monetEnabled"
internal const val PREF_ACCENT_COLOR = "accentColor"
internal const val PREF_CUSTOM_ACCENT = "custom_accent"
internal const val PREF_THEME_STYLE = "themeStyle"

internal fun PaintViewModel.updateAccentColor(hex: String, custom: Boolean = isCustomAccent(hex)) {
    if (!isAccentHex(hex)) return
    accentColorHex = hex
    customAccent = custom
    monetEnabled = false
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString(PREF_ACCENT_COLOR, hex)
            .putBoolean(PREF_CUSTOM_ACCENT, custom)
            .putBoolean(PREF_MONET_ENABLED, false)
            .apply()
    }
    applyCurrentTheme()
}

internal fun PaintViewModel.updateMonetEnabled(enable: Boolean) {
    monetEnabled = enable
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean(PREF_MONET_ENABLED, enable)
            .apply()
    }
    applyCurrentTheme()
}

internal fun PaintViewModel.updateThemeMode(mode: String) {
    themeMode = mode
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("themeMode", mode)
            .apply()
    }
    applyCurrentTheme()
}

internal fun PaintViewModel.updateThemeContrast(contrast: String) {
    themeContrast = contrast
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("themeContrast", contrast)
            .apply()
    }
    applyCurrentTheme()
}

internal fun PaintViewModel.updateThemeStyle(style: String) {
    themeStyle = ThemeStyle.fromId(style)
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString(PREF_THEME_STYLE, themeStyle)
            .apply()
    }
    applyCurrentTheme()
}

internal fun PaintViewModel.isCurrentlyDark(): Boolean {
    return when (themeMode) {
        "LIGHT" -> false
        "SYSTEM" -> {
            if (isAppContextReady()) {
                val uiMode =
                    appContext.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
                uiMode == android.content.res.Configuration.UI_MODE_NIGHT_YES
            } else {
                true
            }
        }
        else -> true
    }
}

internal fun PaintViewModel.applyCurrentTheme() {
    if (!isAppContextReady()) return
    val host = windowHost ?: return
    host.applyTheme(
        context = appContext,
        isDark = isCurrentlyDark(),
        accentColorHex = accentColorHex,
        customAccent = customAccent,
        monetEnabled = monetEnabled,
        themeContrast = themeContrast,
        themeStyle = themeStyle,
        canvasBgColorHex = canvasBgColorHex,
    )
}

internal fun PaintViewModel.updateImmersiveMode(enable: Boolean) {
    immersiveMode = true
    val shouldImmerse = (currentPage == Page.PAINTING)
    windowHost?.applyImmersive(shouldImmerse, extendToCutout)
}

internal fun PaintViewModel.updateExtendToCutout(extend: Boolean) {
    extendToCutout = extend
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("extendToCutout", extend)
            .apply()
    }
    val shouldImmerse = (currentPage == Page.PAINTING)
    windowHost?.applyImmersive(shouldImmerse, extend)
}

internal fun PaintViewModel.updateBlurBackground(enable: Boolean) {
    blurBackground = enable
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("blurBackground", enable)
            .apply()
    }
}

internal fun PaintViewModel.updateCanvasOpenWaveEnabled(enable: Boolean) {
    val supported = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    val actual = enable && supported
    canvasOpenWaveEnabled = actual
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("canvasOpenWaveEnabled", actual)
            .apply()
    }
}

internal fun PaintViewModel.getHomeCustomBgFile(): File? {
    if (!isAppContextReady()) return null
    val file = File(appContext.filesDir, "custom_bg/home_wallpaper.png")
    return if (file.exists() && file.length() > 0) file else null
}

internal suspend fun PaintViewModel.importHomeBackground(uri: android.net.Uri, context: android.content.Context): Boolean {
    val dir = File(context.filesDir, "custom_bg")
    val targetFile = File(dir, "home_wallpaper.png")
    val saved = withContext(Dispatchers.IO) {
        try {
            if (!dir.exists()) dir.mkdirs()
            val tmpPng = File(dir, "home_wallpaper.png.tmp")
            val maxEdge = 2560
            val decoded = ImageImportHelper.decodeUriSafely(context, uri, maxDimension = maxEdge)
                ?: return@withContext false
            val finalBmp = try {
                val maxDim = maxOf(decoded.width, decoded.height)
                if (maxDim > maxEdge && maxDim > 0) {
                    val scale = maxEdge.toFloat() / maxDim.toFloat()
                    val sw = (decoded.width * scale).roundToInt().coerceAtLeast(1)
                    val sh = (decoded.height * scale).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, sw, sh, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
            } catch (t: Throwable) {
                decoded.recycle()
                throw t
            }
            val ok = try {
                java.io.FileOutputStream(tmpPng).use { out ->
                    finalBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } finally {
                finalBmp.recycle()
            }
            if (!ok || !tmpPng.exists() || tmpPng.length() <= 0L) {
                tmpPng.delete()
                return@withContext false
            }
            if (targetFile.exists()) targetFile.delete()
            tmpPng.renameTo(targetFile) || (tmpPng.copyTo(targetFile, overwrite = true).let {
                tmpPng.delete()
                true
            })
        } catch (t: Throwable) {
            android.util.Log.e("PaintViewModel", "Failed to import home background", t)
            false
        }
    }
    return if (saved && targetFile.exists() && targetFile.length() > 0L) {
        homeCustomBgEnabled = true
        homeCustomBgVersion = System.currentTimeMillis()
        context.getSharedPreferences("paint_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .putBoolean("home_custom_bg_enabled", true)
            .apply()
        true
    } else {
        false
    }
}

internal fun PaintViewModel.clearHomeBackground() {
    if (isAppContextReady()) {
        val file = File(appContext.filesDir, "custom_bg/home_wallpaper.png")
        if (file.exists()) file.delete()
        prefs
            .edit()
            .putBoolean("home_custom_bg_enabled", false)
            .apply()
    }
    homeCustomBgEnabled = false
    homeCustomBgVersion = System.currentTimeMillis()
}

internal fun PaintViewModel.updateHomeBgOpacity(opacity: Float) {
    val clamped = opacity.coerceIn(0.1f, 1.0f)
    homeCustomBgOpacity = clamped
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("home_custom_bg_opacity", clamped)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeBgBlurDp(blurDp: Float) {
    val clamped = blurDp.coerceIn(0f, 30f)
    homeCustomBgBlurDp = clamped
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("home_custom_bg_blur", clamped)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeBgScaleMode(mode: String) {
    homeCustomBgScaleMode = mode
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("home_custom_bg_scale", mode)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeBgMaskAlpha(alpha: Float) {
    val clamped = alpha.coerceIn(0f, 0.8f)
    homeCustomBgMaskAlpha = clamped
    if (isAppContextReady()) {
        prefs
            .edit()
            .putFloat("home_custom_bg_mask", clamped)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeShaderEnabled(
    enabled: Boolean,
    fromUserSettings: Boolean = false,
) {
    homeShaderEnabled = enabled
    val forced = if (!enabled) false else (fromUserSettings || homeShaderUserForced)
    homeShaderUserForced = forced
    if (enabled) {
        homeShaderAutoDisabledNoticePending = false
    }
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("home_shader_enabled", enabled)
            .putBoolean("home_shader_user_forced", forced)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeShaderFollowArtwork(follow: Boolean) {
    homeShaderFollowArtwork = follow
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("home_shader_follow_artwork", follow)
            .apply()
    }
}

internal fun PaintViewModel.autoDisableHomeShaderForPerf() {
    if (!homeShaderEnabled) return
    homeShaderEnabled = false
    homeShaderAutoDisabledNoticePending = true
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("home_shader_enabled", false)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeShaderPreset(preset: com.reverie.paint.model.HomeShaderPreset) {
    homeShaderPreset = preset
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("home_shader_preset", preset.key)
            .apply()
    }
}

internal fun PaintViewModel.currentHomeEntryMode(): com.reverie.paint.model.HomeEntryMode =
    com.reverie.paint.model.HomeEntryMode.fromPrefs(studioHomeVisible, homeDefaultTab)

internal fun PaintViewModel.updateHomeEntryMode(mode: com.reverie.paint.model.HomeEntryMode) {
    studioHomeVisible = mode.studioHomeVisible
    homeDefaultTab = mode.defaultTab
    homeSelectedTab = mode.sanitizeSelectedTab(homeSelectedTab)
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("studio_home_visible", mode.studioHomeVisible)
            .putInt("home_default_tab", mode.defaultTab)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeDefaultTab(tab: Int) {
    val sanitized = tab.coerceIn(0, 1)
    studioHomeVisible = true
    homeDefaultTab = sanitized
    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("studio_home_visible", true)
            .putInt("home_default_tab", sanitized)
            .apply()
    }
}

internal const val WORKSPACE_SETUP_COMPLETED = "workspace_setup_completed_v2"

/** A returning user can keep every preference, including settings this dialog does not expose. */
internal fun PaintViewModel.keepWorkspaceSetup() {
    if (workspaceSetupStage != WorkspaceSetupStage.UPGRADE) return
    if (isAppContextReady()) prefs.edit { putBoolean(WORKSPACE_SETUP_COMPLETED, true) }
    workspaceSetupStage = WorkspaceSetupStage.DONE
}

internal fun PaintViewModel.completeWorkspaceSetup(
    enableStudioHome: Boolean,
    enableShader: Boolean,
    uiScale: Float,
    fontScale: Float,
    layout: WorkspaceMode = workspaceMode,
    floating: FloatingUiConfig = floatingUiConfig,
) {
    val mode = currentHomeEntryMode().withHomeVisible(enableStudioHome)
    val keepShaderOverride = enableShader && homeShaderUserForced
    val sanitizedUi = com.reverie.paint.model.AppScaleConfig.sanitizeUiScale(uiScale)
    val sanitizedFont = com.reverie.paint.model.AppScaleConfig.sanitizeFontScale(fontScale)

    studioHomeVisible = mode.studioHomeVisible
    homeDefaultTab = mode.defaultTab
    homeSelectedTab = mode.defaultTab
    homeDefaultTabApplied = true
    homeShaderEnabled = enableShader
    homeShaderUserForced = keepShaderOverride
    homeShaderAutoDisabledNoticePending = false
    appUiScale = sanitizedUi
    appFontScale = sanitizedFont
    workspaceMode = layout
    floatingUiConfig = floating.copy(enabled = layout.legacyFloating(floatingUiConfig.enabled))
    workspaceSetupStage = WorkspaceSetupStage.DONE

    if (isAppContextReady()) {
        prefs
            .edit()
            .putBoolean("studio_home_visible", mode.studioHomeVisible)
            .putInt("home_default_tab", mode.defaultTab)
            .putBoolean("home_shader_enabled", enableShader)
            .putBoolean("home_shader_user_forced", keepShaderOverride)
            .putFloat("app_ui_scale", sanitizedUi)
            .putFloat("app_font_scale", sanitizedFont)
            .putString(WORKSPACE_MODE_KEY, layout.name)
            .putFloatingUi(floatingUiConfig)
            .putBoolean("workspace_setup_completed_v1", true)
            .putBoolean(WORKSPACE_SETUP_COMPLETED, true)
            .apply()
    }
}

internal fun PaintViewModel.updateHomeCardLayout(config: com.reverie.paint.model.HomeCardLayoutConfig) {
    val normalized = config.normalized()
    homeCardLayout = normalized
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("home_card_layout", normalized.toJson())
            .apply()
    }
}

internal fun PaintViewModel.updateHomeHeroProjectPath(path: String?) {
    val sanitized = path?.takeIf { it.isNotBlank() }
    if (homeHeroProjectPath == sanitized) return
    homeHeroProjectPath = sanitized
    if (isAppContextReady()) {
        prefs
            .edit()
            .putString("home_hero_project_path", sanitized)
            .apply()
    }
}

internal fun PaintViewModel.updateHomePaletteMode(mode: Int) {
    val sanitized = mode.coerceIn(0, 1)
    homePaletteMode = sanitized
    if (isAppContextReady()) {
        prefs
            .edit()
            .putInt("home_palette_mode", sanitized)
            .apply()
    }
}
