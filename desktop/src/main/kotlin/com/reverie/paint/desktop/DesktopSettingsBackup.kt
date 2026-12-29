// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.BackupCategory.PALETTES
import com.reverie.paint.model.backup.BackupCategory.SETTINGS_LAYOUT
import com.reverie.paint.model.backup.BackupCategory.SHORTCUTS_STYLUS
import com.reverie.paint.model.backup.SettingsBackup
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.model.*
import com.reverie.paint.model.workspace.WorkspaceCodec
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.CanvasDoubleTap
import com.reverie.paint.studio.CanvasGestureOptions
import com.reverie.paint.studio.CanvasLongPress
import com.reverie.paint.studio.StudioPalette
import com.reverie.paint.studio.StudioPalettes
import com.reverie.paint.studio.StudioShortcuts
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.create.CanvasPresetItem
import com.reverie.paint.studio.home.CanvasDisplay
import com.reverie.paint.studio.home.PressureCurveSettings
import com.reverie.paint.studio.home.SettingsBackupActions
import com.reverie.paint.studio.home.SettingsBackupPreview
import com.reverie.paint.studio.home.autoSaveMinutes
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.backup_restore_failed_toast
import com.reverie.paint.model.HomeCardLayoutConfig
import org.json.JSONArray
import org.json.JSONObject

private fun Color.hex() = "#" + (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

private fun String.rgb(): Color {
    require(matches(Regex("#[0-9a-fA-F]{6}")))
    return Color(removePrefix("#").toInt(16) or 0xff000000.toInt())
}

/** Only portable preferences. Never include local paths, gallery history, author contacts or secrets. */
internal fun StudioState.captureSettingsBackup(
    presets: List<CanvasPresetItem>,
    homeLayout: HomeCardLayoutConfig = HomeCardLayoutConfig(),
    homePaletteMode: Int = 0,
): SettingsBackup {
    val canvas = appearance.canvasDisplay
    val settings = mutableMapOf<String, Any>(
        "themeMode" to if (appearance.followSystem) "SYSTEM" else if (dark) "DARK" else "LIGHT",
        "themeStyle" to appearance.palette,
        "themeContrast" to appearance.contrast,
        "accentColor" to accent.hex(),
        "custom_accent" to appearance.customAccent,
        "canvasBgColor" to (appearance.canvasBackground?.hex() ?: "DEFAULT"),
        "app_ui_scale" to appearance.uiScale,
        "app_font_scale" to appearance.fontScale,
        "uiCornerScale" to appearance.cornerScale,
        "selection_mask_opacity" to appearance.selectionMaskOpacity,
        "uiOpacity" to appearance.panels.mainOpacity,
        "popupPanelOpacity" to appearance.panels.floatingOpacity,
        "paintingUiScale" to appearance.panels.scale,
        "quickSliderHeightDp" to appearance.panels.sliderHeight,
        "quick_slider_style" to appearance.panels.sliderStyle.id,
        "layerRowHeightDp" to appearance.layerHeight,
        "layerHeaderInheritAlpha" to layerHeaderInheritAlpha,
        "layerFlashEnabled" to layerFlash.enabled,
        "brush_size_scales_with_canvas" to brushSizeScalesWithCanvas,
        "brushSecondaryColor" to secondaryColor.hex(),
        // Android stores these under settings/layout (BackupPreferenceKeys).
        "brushCursorMode" to appearance.cursor.brushMode,
        "eraserCursorMode" to appearance.cursor.eraserMode,
        "cursorStyleMode" to appearance.cursor.style,
        "cursorOutlineReflectsActualSize" to appearance.cursor.reflectSize,
        "uiAnimationSpeed" to appearance.speed.id,
        "blurBackground" to appearance.blurBackground,
        "canvasOpenWaveEnabled" to appearance.canvasOpenWaveEnabled,
        "home_shader_enabled" to appearance.homeShaderEnabled,
        "home_shader_preset" to appearance.homeShaderPreset.key,
        "home_shader_follow_artwork" to appearance.homeShaderFollowArtwork,
        "fit_canvas_to_edges" to canvas.fitToEdges,
        "wheel_zoom_percent" to appearance.gestures.wheelPercent,
        "canvas_rotation" to appearance.gestures.rotation,
        "canvas_rotation_snap" to appearance.gestures.snapDegrees,
        // Android restores gestureConfig as a whole. Never replace it with a partial map.
        CANVAS_LONG_PRESS_ACTION to sampling.longPressAction.id,
        CANVAS_DOUBLE_TAP_ACTION to sampling.doubleTapAction.id,
        CANVAS_MULTI_FINGER_ACTIONS to sampling.multiFinger.serializeDesktopBindings(),
        "backKeyAction" to backKeyAction.id,
        "gestureContinuousUndo" to sampling.continuousUndo,
        BRUSH_SLIDE_ADJUST_ENABLED to sampling.brushSlideAdjustEnabled,
        CanvasEditAction.PREFERENCE_KEY to canvasMenu.encode(),
        "eyedropperSensitivity" to sampling.sensitivity,
        "mag_interpolation" to appearance.magnificationInterpolation,
        "pixel_grid" to appearance.pixelGridEnabled,
        "autoHidePanelsOnStroke" to appearance.autoHidePanelsOnStroke,
        "colorWheelCompareEnabled" to appearance.colorWheelCompareEnabled,
        QUICK_COLOR_OPEN to railQuickColorOpen,
        QUICK_COLOR_COLLAPSED to quickColorPlacement.collapsed,
        QUICK_COLOR_TAB to quickColorTab,
        QUICK_COLOR_FOLLOWS_STYLUS to quickColorFollowsStylus,
        QUICK_COLOR_AUTO_HIDE_ON_STROKE to quickColorAutoHideOnStroke,
        "canvas_grid_enabled" to canvas.grid,
        "canvas_grid_opacity" to canvas.opacity,
        "canvas_grid_size_dp" to canvas.sizeDp,
        "workspace_layout_mode" to style.mode.name,
        "studio_workspace_layout" to WorkspaceCodec.encode(workspace.forDesktop()),
        "leftHandMode" to style.leftHand,
        "panelPinningEnabled" to style.panelPinning,
        "studio_home_visible" to (homeEntry != 2),
        "home_default_tab" to homeEntry.coerceAtMost(1),
        "home_card_layout" to homeLayout.toJson(),
        "home_palette_mode" to homePaletteMode,
        "renderScheduleMode" to renderScheduleMode.id,
        "autoSaveEnabled" to autoSaveEnabled,
        "autoSaveIntervalMinutes" to autoSaveIntervalMinutes,
        "autoSaveMaxSnapshots" to autoSaveMaxSnapshots,
        "autoSaveToastEnabled" to autoSaveToastEnabled,
    )
    quickColorPlacement.anchor(landscape = true)?.let { settings[QUICK_COLOR_ANCHOR_LAND] = it.encode() }
    quickColorPlacement.anchor(landscape = false)?.let { settings[QUICK_COLOR_ANCHOR_PORT] = it.encode() }
    settings.putAll(quickShapeOptions.backupValues())
    val input = mapOf(
        "shortcut_bindings" to shortcuts.encode(),
        "penOnlyMode" to penOnlyMode,
        "penModeSingleFingerPanEnabled" to penModeSingleFingerPanEnabled,
        "penModeStylusEyedropperEnabled" to penModeStylusEyedropperEnabled,
        "speedPressureFingerOnly" to speedPressureFingerOnly,
        "speedSimulatedPressureEnabled" to speedPressure,
        "speedPressureInfluence" to speedPressureInfluence,
        "pressureSmoothing" to pressureSmoothing,
        "pressureCurvePreset" to pressureCurve.preset,
        "pressureControlPoints" to JSONArray(pressureCurve.points.map { point ->
            JSONObject().put("x", point.x.toDouble()).put("y", point.y.toDouble())
        }).toString(),
    )
    val colors = JSONArray(palettes.users.map { item ->
        JSONObject().put("id", item.id).put("name", item.name).put("colors", JSONArray(item.colors))
    })
    val sizes = JSONArray(presets.map { item ->
        JSONObject().put("id", item.id).put("name", item.name).put("width", item.width)
            .put("height", item.height).put("ppi", item.defaultPpi).put("desc", item.description)
    })
    return SettingsBackup(settings, input, colors.toString(), palettes.recent.joinToString(","), sizes.toString())
}

// Android GestureConfig switched from action:trigger to trigger:action. Last binding wins.
private fun Map<String, Any>.androidGestureBinding(trigger: String): String? =
    (this["gestureConfig"] as? String)?.splitToSequence(';')?.mapNotNull { item ->
        if (item.count { it == ':' } != 1) return@mapNotNull null
        val key = item.substringBefore(':')
        val value = item.substringAfter(':', "")
        when {
            key == trigger -> value
            value == trigger -> key
            else -> null
        }
    }?.lastOrNull()

private fun restoredCanvasBindings(values: Map<String, Any>): Map<GestureTrigger, GestureAction> = buildMap {
    val android = values["gestureConfig"] as? String
    // Android only reads the old switches when the whole gesture map is absent.
    if (android.isNullOrBlank()) {
        fun legacySwitch(key: String, trigger: GestureTrigger) {
            val enabled = values[key] as? Boolean ?: return
            put(trigger, if (enabled) GestureConfig.DEFAULT_TRIGGER_MAPPINGS.getValue(trigger) else GestureAction.NONE)
        }
        legacySwitch("gestureTwoFingerUndo", GestureTrigger.TWO_FINGER_TAP)
        legacySwitch("gestureThreeFingerRedo", GestureTrigger.THREE_FINGER_TAP)
        legacySwitch("gestureQuickPinchFit", GestureTrigger.QUICK_PINCH)
        legacySwitch("gestureThreeFingerEditMenu", GestureTrigger.THREE_FINGER_SWIPE_DOWN)
    }
    putAll(GestureConfig.desktopBindings(values[CANVAS_MULTI_FINGER_ACTIONS] as? String))
    putAll(GestureConfig.desktopBindings(android))
}

private fun restoredLongPress(values: Map<String, Any>): CanvasLongPress? {
    val picker = values["longPressEyedropperEnabled"] as? Boolean
    val binding = values.androidGestureBinding("single_finger_long_press")
    if (binding != null) {
        val action = CanvasLongPress.fromId(binding) ?: return null
        return if (action == CanvasLongPress.Eyedropper && picker == false) CanvasLongPress.None else action
    }
    return CanvasLongPress.fromId(values[CANVAS_LONG_PRESS_ACTION] as? String)
        ?: picker?.let { if (it) CanvasLongPress.Eyedropper else CanvasLongPress.None }
}

private fun StudioState.restorePaintingDisplay(values: Map<String, Any>) {
    fun number(key: String) = (values[key] as? Float)?.takeIf { it.isFinite() }
    val panels = appearance.panels
    appearance.panels = panels.copy(
        mainOpacity = number("uiOpacity")?.coerceIn(.2f, 1f) ?: panels.mainOpacity,
        floatingOpacity = number("popupPanelOpacity")?.coerceIn(.2f, 1f) ?: panels.floatingOpacity,
        scale = number("paintingUiScale")?.coerceIn(.75f, 1.35f) ?: panels.scale,
        sliderHeight = (values["quickSliderHeightDp"] as? Int)?.coerceIn(100, 260) ?: panels.sliderHeight,
        sliderStyle = QuickSliderStyle.entries.find { it.id == values["quick_slider_style"] } ?: panels.sliderStyle,
    )
    (values["blurBackground"] as? Boolean)?.let { appearance.blurBackground = it }
    val gestures = appearance.gestures
    appearance.gestures = gestures.copy(
        wheelPercent = (values["wheel_zoom_percent"] as? Int)?.coerceIn(CanvasGestureOptions.wheelRange)
            ?: gestures.wheelPercent,
        rotation = values["canvas_rotation"] as? Boolean ?: gestures.rotation,
        snapDegrees = number("canvas_rotation_snap")?.coerceIn(CanvasGestureOptions.snapRange) ?: gestures.snapDegrees,
    )
    (values["mag_interpolation"] as? Boolean)?.let { appearance.magnificationInterpolation = it }
    (values["colorWheelCompareEnabled"] as? Boolean)?.let { appearance.colorWheelCompareEnabled = it }
    (values[QUICK_COLOR_OPEN] as? Boolean)?.let { railQuickColorOpen = it }
    val collapsed = values[QUICK_COLOR_COLLAPSED] as? Boolean
    val landscape = FloatingEdgeAnchor.decode(values[QUICK_COLOR_ANCHOR_LAND] as? String)
    val portrait = FloatingEdgeAnchor.decode(values[QUICK_COLOR_ANCHOR_PORT] as? String)
    if (collapsed != null || landscape != null || portrait != null) {
        quickColorPlacement.restore(
            collapsed = collapsed ?: quickColorPlacement.collapsed,
            landscape = landscape ?: quickColorPlacement.anchor(landscape = true),
            portrait = portrait ?: quickColorPlacement.anchor(landscape = false),
        )
    }
    (values[QUICK_COLOR_TAB] as? Int)?.takeIf { it in 0..3 }?.let { quickColorTab = it }
    (values[QUICK_COLOR_FOLLOWS_STYLUS] as? Boolean)?.let { quickColorFollowsStylus = it }
    (values[QUICK_COLOR_AUTO_HIDE_ON_STROKE] as? Boolean)?.let { quickColorAutoHideOnStroke = it }
    (values["pixel_grid"] as? Boolean)?.let { appearance.pixelGridEnabled = it }
    (values["autoHidePanelsOnStroke"] as? Boolean)?.let { appearance.autoHidePanelsOnStroke = it }
    (values["canvasOpenWaveEnabled"] as? Boolean)?.let { appearance.canvasOpenWaveEnabled = it }
    (values["home_shader_enabled"] as? Boolean)?.let {
        appearance.homeShaderEnabled = it
        appearance.homeShaderUserForced = false
    }
    HomeShaderPreset.entries.find { it.key == values["home_shader_preset"] }?.let { appearance.homeShaderPreset = it }
    (values["home_shader_follow_artwork"] as? Boolean)?.let { appearance.homeShaderFollowArtwork = it }
    (values["brush_size_scales_with_canvas"] as? Boolean)?.let { brushSizeScalesWithCanvas = it }
    quickShapeOptions = quickShapeOptions.restored(values)
    val cursor = appearance.cursor
    appearance.cursor = cursor.copy(
        brushMode = (values["brushCursorMode"] as? Int)?.takeIf { it in 0..3 } ?: cursor.brushMode,
        eraserMode = (values["eraserCursorMode"] as? Int)?.takeIf { it in 0..3 } ?: cursor.eraserMode,
        style = (values["cursorStyleMode"] as? Int)?.takeIf { it in 0..5 } ?: cursor.style,
        reflectSize = values["cursorOutlineReflectsActualSize"] as? Boolean ?: cursor.reflectSize,
    )
    number("selection_mask_opacity")?.let { appearance.selectionMaskOpacity = it.coerceIn(0.1f, 0.9f) }
    number("uiCornerScale")?.let { appearance.cornerScale = it.coerceIn(MIN_CORNER_SCALE, MAX_CORNER_SCALE) }
    (values["layerRowHeightDp"] as? Int)?.takeIf { it in listOf(44, 52, 64) }?.let { appearance.layerHeight = it }
    (values["layerFlashEnabled"] as? Boolean)?.let { layerFlash.enabled = it }
    (values["layerHeaderInheritAlpha"] as? Boolean)?.let { layerHeaderInheritAlpha = it }
}

// Older Android v1 archives placed pen options in the general settings entry.
private fun preparePenOptions(values: Map<String, Any>): ((StudioState) -> Unit)? {
    val penOnly = values["penOnlyMode"] as? Boolean
    val pan = values["penModeSingleFingerPanEnabled"] as? Boolean
    val eyedropper = values["penModeStylusEyedropperEnabled"] as? Boolean
    val fingerOnly = values["speedPressureFingerOnly"] as? Boolean
    if (penOnly == null && pan == null && eyedropper == null && fingerOnly == null) return null
    return { state ->
        if (penOnly != null) state.penOnlyMode = penOnly
        if (pan != null) state.penModeSingleFingerPanEnabled = pan
        if (eyedropper != null) state.penModeStylusEyedropperEnabled = eyedropper
        if (fingerOnly != null) state.speedPressureFingerOnly = fingerOnly
    }
}

private typealias ApplySetting = (StudioState, DesktopPreferences) -> Unit

/** Stage the entire restore before showing the category picker. Applying a choice must not re-read the file. */
internal class PreparedSettingsBackup(backup: SettingsBackup) {
    private val changes = linkedMapOf<BackupCategory, ApplySetting>()
    val categories: Set<BackupCategory> get() = changes.keys

    init {
        prepareAppearance(backup)
        prepareInput(backup.shortcuts)
        preparePalettes(backup)
        require(categories.isNotEmpty())
    }

    fun apply(selected: Set<BackupCategory>, state: StudioState, prefs: DesktopPreferences) {
        require(selected.isNotEmpty() && categories.containsAll(selected))
        Snapshot.withMutableSnapshot {
            // Apply the dedicated stylus entry after legacy settings, independent of picker order.
            for ((category, change) in changes) if (category in selected) change(state, prefs)
        }
    }

    private fun prepareAppearance(backup: SettingsBackup) {
        val values = backup.settings
        val penOptions = preparePenOptions(values)
        val mode = values["themeMode"] as? String
        val palette = values["themeStyle"] as? String
        val contrast = values["themeContrast"] as? String
        val accent = (values["accentColor"] as? String)?.rgb()
        val secondary = (values["brushSecondaryColor"] as? String)?.rgb()
        val background = values["canvasBgColor"] as? String
        val canvas = background?.takeUnless { it == "DEFAULT" }?.rgb()
        val layout = (values["workspace_layout_mode"] as? String)?.let { WorkspaceMode.valueOf(it) }
        val workspace = (values["studio_workspace_layout"] as? String)?.let {
            requireNotNull(WorkspaceCodec.decode(it)).forDesktop()
        }
        val sizes = backup.presets?.let { decodeCanvasPresets(it) }.orEmpty()
        val longPress = restoredLongPress(values)
        val bindings = restoredCanvasBindings(values)
        val backAction = (values["backKeyAction"] as? String)?.let { id -> BackKeyAction.entries.find { it.id == id } }
        val continuousUndo = values["gestureContinuousUndo"] as? Boolean
        val brushSlide = values[BRUSH_SLIDE_ADJUST_ENABLED] as? Boolean
        val menu = values[CanvasEditAction.PREFERENCE_KEY] as? String
        val doubleTap = CanvasDoubleTap.fromId(
            values.androidGestureBinding("single_finger_double_tap") ?: values[CANVAS_DOUBLE_TAP_ACTION] as? String,
        )
        val sensitivity = values["eyedropperSensitivity"] as? Int
        val supported = setOf(
            "themeMode", "themeStyle", "themeContrast", "accentColor", "custom_accent", "canvasBgColor",
            "app_ui_scale", "app_font_scale", "uiAnimationSpeed", "fit_canvas_to_edges", "canvas_grid_enabled",
            "wheel_zoom_percent", "canvas_rotation", "canvas_rotation_snap",
            "mag_interpolation", "pixel_grid", "colorWheelCompareEnabled", "autoHidePanelsOnStroke",
            QUICK_COLOR_OPEN, QUICK_COLOR_COLLAPSED, QUICK_COLOR_ANCHOR_LAND, QUICK_COLOR_ANCHOR_PORT,
            QUICK_COLOR_TAB, QUICK_COLOR_FOLLOWS_STYLUS, QUICK_COLOR_AUTO_HIDE_ON_STROKE,
            "canvas_grid_opacity", "canvas_grid_size_dp", "workspace_layout_mode", "studio_workspace_layout",
            "home_card_layout", "home_palette_mode", "canvasOpenWaveEnabled",
            "panelPinningEnabled", "leftHandMode",
            "studio_home_visible", "home_default_tab", "autoSaveEnabled", "autoSaveIntervalMinutes",
            "autoSaveMaxSnapshots", "autoSaveToastEnabled", "renderScheduleMode",
            "uiCornerScale", "uiOpacity", "popupPanelOpacity", "paintingUiScale", "quickSliderHeightDp",
            "layerFlashEnabled",
            "quick_slider_style", "layerRowHeightDp", "layerHeaderInheritAlpha", "selection_mask_opacity",
            "brush_size_scales_with_canvas", "brushSecondaryColor",
            "brushCursorMode", "eraserCursorMode", "cursorStyleMode", "cursorOutlineReflectsActualSize",
        )
        if (menu == null && longPress == null && doubleTap == null && sensitivity == null && sizes.isEmpty() &&
            bindings.isEmpty() && backAction == null && continuousUndo == null && brushSlide == null && penOptions == null &&
            values.keys.none { it in supported || it in quickShapeKeys }
        ) return
        val styles = setOf(
            ThemeStyle.MORANDI_TINTED, ThemeStyle.NEUTRAL_STUDIO, ThemeStyle.WARM_EARTHY, ThemeStyle.VIBRANT_GLOW,
        )
        changes[SETTINGS_LAYOUT] = { state, prefs ->
            val options = state.appearance
            state.restorePaintingDisplay(values)
            penOptions?.invoke(state)
            if (menu != null) state.canvasMenu.restore(menu)
            if (longPress != null) state.sampling.longPressAction = longPress
            if (doubleTap != null) state.sampling.doubleTapAction = doubleTap
            if (bindings.isNotEmpty()) {
                state.sampling.multiFinger = GestureConfig(state.sampling.multiFinger.triggerMappings + bindings)
            }
            if (backAction != null) state.backKeyAction = backAction
            if (continuousUndo != null) state.sampling.continuousUndo = continuousUndo
            if (brushSlide != null) state.sampling.brushSlideAdjustEnabled = brushSlide
            if (sensitivity != null) state.sampling.sensitivity = sensitivity
            if (mode in setOf("DARK", "LIGHT", "SYSTEM")) {
                options.followSystem = mode == "SYSTEM"
                if (!options.followSystem) state.dark = mode == "DARK"
            }
            if (palette != null && palette in styles) options.palette = palette
            if (contrast != null && contrast in setOf("STANDARD", "HIGH", "SOFT")) options.contrast = contrast
            if (accent != null) state.accent = accent
            if (secondary != null) state.secondaryColor = secondary
            if (background != null) options.canvasBackground = canvas
            (values["custom_accent"] as? Boolean)?.let { options.customAccent = it }
            (values["app_ui_scale"] as? Float)?.let { options.uiScale = AppScaleConfig.sanitizeUiScale(it) }
            (values["app_font_scale"] as? Float)?.let { options.fontScale = AppScaleConfig.sanitizeFontScale(it) }
            (values["uiAnimationSpeed"] as? String)?.let { options.speed = UiAnimationSpeed.fromId(it) }
            val display = options.canvasDisplay
            options.canvasDisplay = display.copy(
                grid = values["canvas_grid_enabled"] as? Boolean ?: display.grid,
                fitToEdges = values["fit_canvas_to_edges"] as? Boolean ?: display.fitToEdges,
                opacity = (values["canvas_grid_opacity"] as? Float)?.coerceIn(CanvasDisplay.opacityRange)
                    ?: display.opacity,
                sizeDp = (values["canvas_grid_size_dp"] as? Int)?.coerceIn(CanvasDisplay.cellRange) ?: display.sizeDp,
            )
            if (workspace != null) state.workspace = workspace
            state.applyStyle(state.style.copy(
                mode = layout ?: state.style.mode,
                leftHand = values["leftHandMode"] as? Boolean ?: state.style.leftHand,
                panelPinning = values["panelPinningEnabled"] as? Boolean ?: state.style.panelPinning,
            ))
            (values["home_card_layout"] as? String)?.let { prefs.homeLayout = HomeCardLayoutConfig.fromJson(it) }
            (values["home_palette_mode"] as? Int)?.let { prefs.homePaletteMode = it.coerceIn(0, 1) }
            val tab = (values["home_default_tab"] as? Int)?.takeIf { it in 0..1 }
            if (values["studio_home_visible"] == false) state.homeEntry = 2
            else if (tab != null) state.homeEntry = tab
            RenderScheduleMode.entries.find { it.id == values["renderScheduleMode"] }?.let {
                state.renderScheduleMode = it
            }
            (values["autoSaveEnabled"] as? Boolean)?.let { state.autoSaveEnabled = it }
            (values["autoSaveToastEnabled"] as? Boolean)?.let { state.autoSaveToastEnabled = it }
            (values["autoSaveIntervalMinutes"] as? Int)?.takeIf { it in autoSaveMinutes }
                ?.let { state.autoSaveIntervalMinutes = it }
            (values["autoSaveMaxSnapshots"] as? Int)?.takeIf { it in SnapshotLimits.choices }
                ?.let { state.autoSaveMaxSnapshots = it }
            val merged = (prefs.canvasPresets + sizes).distinctBy { it.id }.distinctBy {
                listOf(it.name, it.width, it.height, it.defaultPpi)
            }
            require(merged.size <= MAX_CANVAS_PRESETS)
            prefs.canvasPresets = merged
        }
    }

    private fun prepareInput(values: Map<String, Any>) {
        val penOptions = preparePenOptions(values)
        val raw = values["shortcut_bindings"] as? String
        val mappings = raw?.let { source ->
            require(source.length <= 32768)
            val decoded = StudioShortcuts.decode(source)
            // Ignore a scheme with only mobile actions rather than resetting the desktop controls.
            decoded.takeIf { source.isBlank() || it.encode().isNotBlank() }
        }
        val pressure = (values["pressureCurvePreset"] as? Int)?.let { preset ->
            require(preset in 0..PressureCurveMath.CUSTOM)
            val curve = PressureCurveSettings()
            if (preset == PressureCurveMath.CUSTOM) {
                val array = SettingsBackup.array(values.getValue("pressureControlPoints") as String)
                require(array.length() in 2..6)
                curve.edit(List(array.length()) { index ->
                    val point = array.getJSONObject(index)
                    Offset(point.getDouble("x").toFloat(), point.getDouble("y").toFloat())
                })
                require(curve.preset == preset)
            } else curve.select(preset)
            curve.encode()
        }
        val smoothing = values["pressureSmoothing"] as? Float
        val speed = values["speedSimulatedPressureEnabled"] as? Boolean
        val influence = values["speedPressureInfluence"] as? Float
        if (mappings == null && pressure == null && smoothing == null && speed == null && influence == null &&
            penOptions == null
        ) return
        changes[SHORTCUTS_STYLUS] = { state, _ ->
            penOptions?.invoke(state)
            if (mappings != null) state.shortcuts = mappings
            if (pressure != null) state.pressureCurve.restore(pressure)
            if (smoothing != null) state.pressureSmoothing = smoothing.coerceIn(0f, 1f)
            if (speed != null) state.speedPressure = speed
            if (influence != null) state.speedPressureInfluence = influence.coerceIn(.05f, 1f)
        }
    }

    private fun preparePalettes(backup: SettingsBackup) {
        val entries = SettingsBackup.array(backup.palettes ?: return)
        require(entries.length() <= StudioPalettes.MAX_PALETTES)
        val users = List(entries.length()) { index ->
            val item = entries.getJSONObject(index)
            val colors = item.getJSONArray("colors")
            require(colors.length() <= StudioPalettes.MAX_COLORS)
            StudioPalette(item.getString("id"), item.getString("name"), List(colors.length()) { colors.getString(it) })
        }
        val checked = StudioPalettes()
        checked.restore(users, null, backup.recent.orEmpty().split(','))
        require(checked.users.size == users.size)
        changes[PALETTES] = { state, _ ->
            val palettes = state.palettes
            // Desktop IDs are local counters. Different machines may both have a distinct palette_1.
            val merged = StudioPalettes()
            merged.restore((palettes.users + checked.users).distinctBy { it.id }, null, emptyList())
            for (item in checked.users) {
                if (merged.users.none { it.name == item.name && it.colors == item.colors }) {
                    require(merged.create(item.name, item.colors))
                }
            }
            palettes.restore(merged.users, palettes.selectedId, checked.recent + palettes.recent)
        }
    }

    private fun decodeCanvasPresets(text: String): List<CanvasPresetItem> {
        val entries = SettingsBackup.array(text)
        require(entries.length() <= MAX_CANVAS_PRESETS)
        return (0 until entries.length()).mapNotNull { i ->
            val item = entries.getJSONObject(i)
            if (item.optBoolean("infinite_canvas", false)) return@mapNotNull null
            requireNotNull(customCanvasPreset(
                item.optString("id"), item.getString("name"), item.getInt("width"), item.getInt("height"),
                item.optInt("ppi", 300), item.optString("desc"),
            ))
        }
    }
}

internal fun DesktopController.captureBackup() =
    state.captureSettingsBackup(prefs.canvasPresets, prefs.homeLayout, prefs.homePaletteMode)

internal fun DesktopController.backupActions() = SettingsBackupActions(
    schedule = localBackups.actions, connect = this::connectSettings,
    export = { title, selected, done ->
        val data = captureBackup()
        assetFile(title, listOf("revpbak"), save = true, transfer = { file ->
            atomicWrite(file) { data.write(it, selected) }
        }) { done() }
    },
    inspect = { title, ready ->
        assetFile(title, listOf("revpbak"), save = false, transfer = { file ->
            try {
                PreparedSettingsBackup(SettingsBackup.read(file))
            } catch (e: Exception) {
                fail(FileError.DAMAGED, e)
            }
        }, unsupported = Res.string.backup_restore_failed_toast) { plan ->
            ready(SettingsBackupPreview(plan.categories) { selected ->
                try {
                    plan.apply(selected, state, prefs)
                    true
                } catch (_: IllegalArgumentException) {
                    false
                }
            })
        }
    },
)
