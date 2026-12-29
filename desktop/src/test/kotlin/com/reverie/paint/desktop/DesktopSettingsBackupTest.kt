// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BackKeyAction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.studio.home.CursorPreferences
import com.reverie.paint.studio.home.PaintingPanelDisplay
import com.reverie.paint.model.backup.BackupCategory.*
import com.reverie.paint.model.backup.SettingsBackup
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.CanvasDoubleTap
import com.reverie.paint.studio.CanvasGestureOptions
import com.reverie.paint.studio.CanvasLongPress
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.QuickShapeOptions
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.create.CanvasPresetItem
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.*

class DesktopSettingsBackupTest {
    private val root = Files.createTempDirectory("settings-backup").toFile()
    private val file = root.resolve("backup.revpbak")

    @AfterTest fun clean() {
        root.deleteRecursively()
    }

    @Test fun diagnosticPreviewNeverIncludesAuthorOrReferencePaths() {
        val state = StudioState().apply {
            authorProfiles = authorProfiles.update(AuthorProfile(name = "PrivateIdentity"))
            reference.install(root.resolve("private.png").absolutePath, null)
        }
        val environment = desktopEnvironment(state) {}
        val report = diagnosticReport(state, environment)
        assertTrue(environment.device in report)
        assertTrue(environment.engine in report)
        assertFalse("PrivateIdentity" in report)
        assertFalse("private.png" in report)
        assertFalse(root.absolutePath in report)
    }

    @Test fun settingsAssetsAndCustomBindingsRestoreSelectivelyAndSurviveRestart() {
        val original = StudioState().apply {
            autoSaveMaxSnapshots = 16
            renderScheduleMode = RenderScheduleMode.POWER_SAVER
            appearance.panels = PaintingPanelDisplay(.75f, .8f, 1.2f, 224, QuickSliderStyle.PILL_FILL)
            appearance.cursor = CursorPreferences(1, 2, 6, false)
            appearance.layerHeight = 64
            appearance.selectionMaskOpacity = .25f
            appearance.blurBackground = false
            appearance.canvasOpenWaveEnabled = false
            appearance.magnificationInterpolation = true
            appearance.pixelGridEnabled = false
            appearance.autoHidePanelsOnStroke = false
            appearance.gestures = CanvasGestureOptions(150, false, 13f)
            appearance.colorWheelCompareEnabled = false
            secondaryColor = Color.Blue
            railQuickColorOpen = true
            quickColorPlacement.restore(
                collapsed = true,
                landscape = FloatingEdgeAnchor(true, false, 15.25f, 9f),
                portrait = FloatingEdgeAnchor(false, true, 3f, 7.5f),
            )
            quickColorTab = 3
            quickColorFollowsStylus = false
            quickColorAutoHideOnStroke = true
            appearance.homeShaderPreset = HomeShaderPreset.SILK_VEIL
            appearance.homeShaderFollowArtwork = true
            appearance.homeShaderUserForced = true
            appearance.homeHeroKey = "PrivateIdentity"
            layerHeaderInheritAlpha = true
            layerFlash.enabled = true
            appearance.canvasDisplay = appearance.canvasDisplay.copy(grid = false, sizeDp = 36)
            applyStyle(style.copy(mode = WorkspaceMode.FLOATING, leftHand = true, panelPinning = true))
            shortcuts = shortcuts.assign(Command.Save, 1, "Ctrl+F8")
            penOnlyMode = true
            penModeSingleFingerPanEnabled = false
            penModeStylusEyedropperEnabled = true
            speedPressureFingerOnly = false
            speedPressure = true
            speedPressureInfluence = .85f
            pressureSmoothing = .65f
            pressureCurve.edit(listOf(Offset.Zero, Offset(.4f, .7f), Offset(1f, 1f)))
            assertTrue(palettes.create("夏🌻", listOf("#414243")))
            authorProfiles = authorProfiles.update(AuthorProfile(name = "PrivateIdentity"))
        }
        val paper = CanvasPresetItem(name = "A4", width = 800, height = 1200, description = "Print")
        file.outputStream().use { original.captureSettingsBackup(listOf(paper)).write(it, SettingsBackup.supported) }
        ZipFile(file).use { zip ->
            for (entry in zip.entries()) {
                val json = zip.getInputStream(entry).use { it.readBytes().decodeToString() }
                assertFalse("PrivateIdentity" in json)
                assertFalse(root.absolutePath in json)
            }
        }
        val backup = SettingsBackup.read(file)
        assertEquals(2, backup.settings["renderScheduleMode"])
        assertEquals(6, backup.settings["cursorStyleMode"])
        assertEquals("#0000FF", backup.settings["brushSecondaryColor"])
        assertEquals(true, backup.settings["quick_color_open"])
        assertEquals(true, backup.settings["quick_color_collapsed"])
        assertEquals("R:15.25,T:9.0", backup.settings["quick_color_anchor_land"])
        assertEquals("L:3.0,B:7.5", backup.settings["quick_color_anchor_port"])
        assertEquals(3, backup.settings["quick_color_tab"])
        assertEquals(false, backup.settings["quick_color_follows_stylus"])
        assertEquals(true, backup.settings["quick_color_auto_hide_on_stroke"])
        val penOptions = mapOf(
            "penOnlyMode" to true,
            "penModeSingleFingerPanEnabled" to false,
            "penModeStylusEyedropperEnabled" to true,
            "speedPressureFingerOnly" to false,
        )
        for ((key, value) in penOptions) {
            assertFalse(key in backup.settings)
            assertEquals(value, backup.shortcuts[key])
        }
        val plan = PreparedSettingsBackup(backup)
        assertEquals(SettingsBackup.supported, plan.categories)
        file.delete()
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        val localDrags = mapOf("eraser:ALT" to DragAction.OFF)
        state.shortcutDrags = localDrags
        plan.apply(setOf(SETTINGS_LAYOUT), state, prefs)
        assertEquals(original.appearance.cursor, state.appearance.cursor)
        assertEquals(WorkspaceMode.FLOATING, state.style.mode)
        assertTrue(state.style.leftHand)
        assertTrue(state.style.panelPinning)
        assertFalse(state.appearance.canvasDisplay.grid)
        assertTrue(state.appearance.magnificationInterpolation)
        assertFalse(state.appearance.pixelGridEnabled)
        assertFalse(state.appearance.autoHidePanelsOnStroke)
        assertTrue(state.layerFlash.enabled)
        assertEquals(original.appearance.gestures, state.appearance.gestures)
        assertFalse(state.appearance.colorWheelCompareEnabled)
        assertEquals(16, state.autoSaveMaxSnapshots)
        assertEquals(RenderScheduleMode.POWER_SAVER, state.renderScheduleMode)
        assertEquals(0, state.pressureCurve.preset)
        assertFalse(state.penOnlyMode)
        assertTrue(state.penModeSingleFingerPanEnabled)
        assertFalse(state.penModeStylusEyedropperEnabled)
        assertTrue(state.speedPressureFingerOnly)
        assertFalse(state.speedPressure)
        assertEquals(0f, state.pressureSmoothing)
        assertTrue(state.palettes.users.isEmpty())
        assertEquals("A4", prefs.canvasPresets.single().name)

        repeat(2) { plan.apply(plan.categories, state, prefs) }
        assertEquals(1, prefs.canvasPresets.size)
        assertEquals(original.pressureCurve.points, state.pressureCurve.points)
        assertEquals(Command.Save, state.shortcuts.owner("Ctrl+F8"))
        assertEquals(localDrags, state.shortcutDrags)
        assertEquals("夏🌻", state.palettes.users.single().name)
        prefs.save(state)
        val restored = StudioState()
        val reopened = DesktopPreferences(root)
        reopened.restore(restored)
        assertEquals(original.renderScheduleMode, restored.renderScheduleMode)
        assertTrue(restored.style.panelPinning)
        assertNull(restored.overlay)
        assertEquals(original.appearance.panels, restored.appearance.panels)
        assertEquals(original.appearance.cursor, restored.appearance.cursor)
        assertEquals(64, restored.appearance.layerHeight)
        assertFalse(restored.appearance.blurBackground)
        assertFalse(restored.appearance.canvasOpenWaveEnabled)
        assertTrue(restored.appearance.magnificationInterpolation)
        assertFalse(restored.appearance.pixelGridEnabled)
        assertFalse(restored.appearance.autoHidePanelsOnStroke)
        assertEquals(original.appearance.gestures, restored.appearance.gestures)
        assertFalse(restored.appearance.colorWheelCompareEnabled)
        assertEquals(Color.Blue, restored.secondaryColor)
        assertTrue(restored.railQuickColorOpen)
        assertTrue(restored.quickColorPlacement.collapsed)
        for (landscape in listOf(true, false)) {
            assertEquals(original.quickColorPlacement.anchor(landscape), restored.quickColorPlacement.anchor(landscape))
        }
        assertEquals(3, restored.quickColorTab)
        assertFalse(restored.quickColorFollowsStylus)
        assertTrue(restored.quickColorAutoHideOnStroke)
        assertEquals(HomeShaderPreset.SILK_VEIL, restored.appearance.homeShaderPreset)
        assertTrue(restored.appearance.homeShaderFollowArtwork)
        assertFalse(restored.appearance.homeShaderUserForced)
        assertNull(restored.appearance.homeHeroKey)
        assertEquals(.25f, restored.appearance.selectionMaskOpacity)
        assertTrue(restored.layerHeaderInheritAlpha)
        assertTrue(restored.layerFlash.enabled)
        assertEquals(paper.copy(isCustom = true), reopened.canvasPresets.single())
        assertEquals(original.pressureCurve.points, restored.pressureCurve.points)
        assertTrue(restored.penOnlyMode)
        assertFalse(restored.penModeSingleFingerPanEnabled)
        assertTrue(restored.penModeStylusEyedropperEnabled)
        assertFalse(restored.speedPressureFingerOnly)
        assertTrue(restored.speedPressure)
        assertEquals(original.speedPressureInfluence, restored.speedPressureInfluence)
        assertEquals(original.pressureSmoothing, restored.pressureSmoothing)
        assertEquals(Command.Save, restored.shortcuts.owner("Ctrl+F8"))
        assertEquals(localDrags, restored.shortcutDrags)
        assertEquals(state.palettes.users, restored.palettes.users)
    }

    @Test fun legacyPenOptionsFollowTheirOriginalCategoryAndDedicatedOptionsWinWhenBothAreSelected() {
        // Before BackupPreferenceKeys, Android v1 archives stored these flags in preferences.json.
        ZipOutputStream(file.outputStream()).use { out ->
            fun entry(name: String, text: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.encodeToByteArray())
                out.closeEntry()
            }
            entry("manifest.json", """{"version":1,"categories":["settings_layout","shortcuts_stylus"]}""")
            entry("data/preferences.json", """{
                "penOnlyMode":{"t":"bool","v":true},
                "penModeStylusEyedropperEnabled":{"t":"bool","v":true},
                "penModeSingleFingerPanEnabled":{"t":"bool","v":false}
            }""")
            entry("data/shortcuts_stylus.json", """{
                "penOnlyMode":{"t":"bool","v":false},
                "penModeStylusEyedropperEnabled":{"t":"bool","v":false},
                "speedPressureFingerOnly":{"t":"bool","v":false},
                "penModeSingleFingerPanEnabled":{"t":"str","v":"true"}
            }""")
        }
        val plan = PreparedSettingsBackup(SettingsBackup.read(file))
        assertEquals(setOf(SETTINGS_LAYOUT, SHORTCUTS_STYLUS), plan.categories)
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        plan.apply(setOf(SETTINGS_LAYOUT), state, prefs)
        assertTrue(state.penOnlyMode)
        assertTrue(state.penModeStylusEyedropperEnabled)
        assertFalse(state.penModeSingleFingerPanEnabled)
        assertTrue(state.speedPressureFingerOnly)
        plan.apply(setOf(SHORTCUTS_STYLUS), state, prefs)
        assertFalse(state.penOnlyMode)
        assertFalse(state.penModeStylusEyedropperEnabled)
        assertFalse(state.penModeSingleFingerPanEnabled)
        assertFalse(state.speedPressureFingerOnly)
        val combined = StudioState()
        plan.apply(linkedSetOf(SHORTCUTS_STYLUS, SETTINGS_LAYOUT), combined, prefs)
        assertFalse(combined.penOnlyMode)
        assertFalse(combined.penModeStylusEyedropperEnabled)
        assertFalse(combined.penModeSingleFingerPanEnabled)
        assertFalse(combined.speedPressureFingerOnly)
    }

    @Test fun invalidShortcutBackupsKeepLocalBindingsWhileRestoringPenOptions() {
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        val local = state.shortcuts.assign(Command.Save, 0, "F7").assign(Command.DeleteLayer, 0, "F8")
        state.shortcuts = local
        for (bad in listOf(
            "layer_delete\tCtrl+S", "layer_delete\tDelete\nundo\tDelete", "layer_delete\tAlt+F4",
            "plugin_sc:unknown\tQ", "garbage", "x".repeat(32769),
        )) {
            state.penOnlyMode = false
            val plan = PreparedSettingsBackup(SettingsBackup(shortcuts = mapOf(
                "shortcut_bindings" to bad, "penOnlyMode" to true,
            )))
            plan.apply(setOf(SHORTCUTS_STYLUS), state, prefs)
            assertTrue(state.penOnlyMode)
            assertSame(local, state.shortcuts)
            assertNull(state.shortcuts.owner("Delete"))
        }
    }

    @Test fun restoringAnExplicitLayerUnbindingKeepsSelectionEraseSeparateAfterRestart() {
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        val backup = SettingsBackup(shortcuts = mapOf(
            "shortcut_bindings" to "layer_delete\nlayer_clear\tF7\nselection_erase\tDelete",
        ))
        PreparedSettingsBackup(backup).apply(setOf(SHORTCUTS_STYLUS), state, prefs)
        prefs.save(state)
        val restored = StudioState()
        prefs.restore(restored)
        assertEquals(Command.Clear, restored.shortcuts.owner("F7"))
        assertEquals(Command.EraseSelection, restored.shortcuts.owner("Delete"))
        assertNull(restored.shortcuts.owner("Backspace"))
        assertTrue(restored.shortcuts.keys(Command.DeleteLayer).isEmpty())
    }

    @Test fun restoringOnlyThePenEyedropperKeepsTheLongPressBindingAndPenMode() {
        val key = "penModeStylusEyedropperEnabled"
        val state = StudioState().apply { sampling.longPressAction = CanvasLongPress.RotateHold }
        val prefs = DesktopPreferences(root)
        val plan = PreparedSettingsBackup(SettingsBackup(shortcuts = mapOf(key to true)))
        assertEquals(setOf(SHORTCUTS_STYLUS), plan.categories)
        plan.apply(plan.categories, state, prefs)
        assertTrue(state.penModeStylusEyedropperEnabled)
        assertFalse(state.penOnlyMode)
        assertEquals(CanvasLongPress.RotateHold, state.sampling.longPressAction)
        val invalid = SettingsBackup(shortcuts = mapOf(key to "false", "penOnlyMode" to true))
        PreparedSettingsBackup(invalid).apply(plan.categories, state, prefs)
        assertTrue(state.penModeStylusEyedropperEnabled)
        assertTrue(state.penOnlyMode)
    }

    @Test fun savingOnASmallCanvasDoesNotReplaceTheChosenBrushSize() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        assertTrue(state.brushSizeScalesWithCanvas)
        state.diameter = 310f
        state.document = state.document.copy(width = 240, height = 320)
        assertEquals(160f, state.diameter)
        prefs.save(state)
        val next = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(310f, next.diameter)
        assertTrue(next.brushSizeScalesWithCanvas)
        state.brushSizeScalesWithCanvas = false
        val plan = PreparedSettingsBackup(state.captureSettingsBackup(emptyList()))
        plan.apply(setOf(SETTINGS_LAYOUT), next, prefs)
        assertFalse(next.brushSizeScalesWithCanvas)
        prefs.save(next)
        assertFalse(StudioState().also(DesktopPreferences(root)::restore).brushSizeScalesWithCanvas)
    }

    @Test fun quickShapeRestoresFromAndroidBackupAndKeepsDisabledOptionsOnRestart() {
        val state = StudioState()
        val prefs = DesktopPreferences(root)
        val partial = SettingsBackup(settings = mapOf(
            "quickShapeEnabledV2" to false, "quickShapeHoldDelayMs" to -42, "quickShapeArcEnabled" to true,
        ))
        val plan = PreparedSettingsBackup(partial)
        assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
        plan.apply(plan.categories, state, prefs)
        assertEquals(QuickShapeOptions(enabled = false, delayMs = 150, arcs = true), state.quickShapeOptions)

        val options = QuickShapeOptions(
            enabled = false, delayMs = 1050, quadrilaterals = true, arcs = true, curves = true, relaxed = true,
            snap = true, perPointPressure = true, boxHandles = true, contour = true,
        )
        state.quickShapeOptions = options
        prefs.save(state)
        val reopened = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(options, reopened.quickShapeOptions)
        val backup = reopened.captureSettingsBackup(emptyList())
        assertEquals(false, backup.settings["quickShapeEnabledV2"])
        assertEquals(1050, backup.settings["quickShapeHoldDelayMs"])
        val target = StudioState()
        val full = PreparedSettingsBackup(backup)
        full.apply(setOf(SHORTCUTS_STYLUS), target, prefs)
        assertEquals(QuickShapeOptions(), target.quickShapeOptions)
        full.apply(setOf(SETTINGS_LAYOUT), target, prefs)
        assertEquals(options, target.quickShapeOptions)
        assertEquals(QuickShapeOptions(), restoreQuickShapeOptions("{"))
        val invalid = mapOf("quickShapeHoldDelayMs" to 2000, "quickShapeCurveEnabled" to 0)
        assertEquals(options.copy(delayMs = 1200), options.restored(invalid))
    }

    @Test fun gestureActionsAndSensitivityRoundTripOnlyWithSettingsWithoutReplacingAndroidGestureBindings() {
        val original = StudioState().apply {
            backKeyAction = BackKeyAction.OPEN_SETTINGS
            sampling.longPressAction = CanvasLongPress.RotateHold
            sampling.doubleTapAction = CanvasDoubleTap.ResetRotation
            sampling.multiFinger = GestureConfig()
                .withTriggerMapping(GestureTrigger.TWO_FINGER_TAP, GestureAction.NONE)
                .withTriggerMapping(GestureTrigger.TWO_FINGER_DOUBLE_TAP, GestureAction.FLIP_CANVAS_V)
                .withTriggerMapping(GestureTrigger.FOUR_FINGER_TAP, GestureAction.LOCK_VIEW)
                .withTriggerMapping(GestureTrigger.TWO_FINGER_LONG_PRESS, GestureAction.FIT_CANVAS)
                .withTriggerMapping(GestureTrigger.THREE_FINGER_LONG_PRESS, GestureAction.FULLSCREEN)
                .withTriggerMapping(GestureTrigger.QUICK_PINCH, GestureAction.RESET_ROTATION)
                .withTriggerMapping(GestureTrigger.THREE_FINGER_SWIPE_DOWN, GestureAction.CLEAR_LAYER)
            sampling.continuousUndo = false
            sampling.brushSlideAdjustEnabled = false
            sampling.sensitivity = 5
        }
        val backup = original.captureSettingsBackup(emptyList())
        file.outputStream().use { backup.write(it, SettingsBackup.supported) }
        val decoded = SettingsBackup.read(file)
        assertEquals("rotate_hold", decoded.settings["canvas_long_press_action"])
        assertEquals("reset_rotation", decoded.settings["canvas_double_tap_action"])
        assertEquals(
            original.sampling.multiFinger.serializeMultiFingerBindings(),
            decoded.settings[CANVAS_MULTI_FINGER_ACTIONS],
        )
        assertEquals("open_settings", decoded.settings["backKeyAction"])
        assertEquals(false, decoded.settings["gestureContinuousUndo"])
        assertEquals(false, decoded.settings["brush_slide_adjust_enabled"])
        assertFalse("gestureQuickPinchFit" in decoded.settings)
        assertFalse("gestureThreeFingerEditMenu" in decoded.settings)
        assertFalse("gestureConfig" in decoded.settings)
        assertFalse("gestureTwoFingerUndo" in decoded.settings)
        assertFalse("gestureThreeFingerRedo" in decoded.settings)
        assertFalse("longPressEyedropperEnabled" in decoded.settings)
        val plan = PreparedSettingsBackup(decoded)
        val prefs = DesktopPreferences(root)
        val target = StudioState()
        plan.apply(setOf(SHORTCUTS_STYLUS), target, prefs)
        assertEquals(CanvasLongPress.Eyedropper, target.sampling.longPressAction)
        assertEquals(CanvasDoubleTap.SelectLayer, target.sampling.doubleTapAction)
        assertEquals(GestureConfig(), target.sampling.multiFinger)
        assertEquals(BackKeyAction.NONE, target.backKeyAction)
        assertTrue(target.sampling.continuousUndo)
        assertTrue(target.sampling.brushSlideAdjustEnabled)
        assertEquals(3, target.sampling.sensitivity)
        plan.apply(setOf(SETTINGS_LAYOUT), target, prefs)
        assertEquals(CanvasLongPress.RotateHold, target.sampling.longPressAction)
        assertEquals(CanvasDoubleTap.ResetRotation, target.sampling.doubleTapAction)
        assertEquals(original.sampling.multiFinger, target.sampling.multiFinger)
        assertEquals(BackKeyAction.OPEN_SETTINGS, target.backKeyAction)
        assertFalse(target.sampling.continuousUndo)
        assertFalse(target.sampling.brushSlideAdjustEnabled)
        assertEquals(5, target.sampling.sensitivity)
        prefs.save(target)
        val reopened = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(CanvasLongPress.RotateHold, reopened.sampling.longPressAction)
        assertEquals(CanvasDoubleTap.ResetRotation, reopened.sampling.doubleTapAction)
        assertEquals(original.sampling.multiFinger, reopened.sampling.multiFinger)
        assertFalse(reopened.sampling.continuousUndo)
        assertFalse(reopened.sampling.brushSlideAdjustEnabled)
        assertEquals(5, reopened.sampling.sensitivity)
    }

    @Test fun legacySlideBackupsKeepExplicitDisablesAndPreferValidAndroidEntries() {
        val target = StudioState()
        val slide = GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE
        val key = CANVAS_MULTI_FINGER_ACTIONS
        fun restore(vararg entries: Pair<String, Any>): GestureConfig {
            val plan = PreparedSettingsBackup(SettingsBackup(settings = mapOf(*entries)))
            assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
            plan.apply(plan.categories, target, DesktopPreferences(root))
            return target.sampling.multiFinger
        }
        val enabled = restore(
            key to "single_finger_touch_slide:none",
            "gestureConfig" to "three_finger_swipe_down:none;quick_menu:single_finger_touch_slide",
        )
        assertEquals(slide, enabled.getTrigger(GestureAction.QUICK_MENU))
        assertEquals(enabled, restore("gestureConfig" to "single_finger_touch_slide:undo;two_finger_tap:undo"))
        assertEquals(enabled, restore(key to "three_finger_tap:redo"))
        fun roundTrip(expected: GestureConfig) {
            val backup = target.captureSettingsBackup(emptyList())
            file.outputStream().use { backup.write(it, setOf(SETTINGS_LAYOUT)) }
            val decoded = SettingsBackup.read(file)
            assertFalse("gestureConfig" in decoded.settings)
            assertEquals(expected.serializeDesktopBindings(), decoded.settings[key])
            val next = StudioState()
            PreparedSettingsBackup(decoded).apply(setOf(SETTINGS_LAYOUT), next, DesktopPreferences(root))
            assertEquals(expected, next.sampling.multiFinger)
        }
        roundTrip(enabled)
        val disabled = restore(
            key to "single_finger_touch_slide:quick_menu",
            "gestureConfig" to "single_finger_touch_slide:none",
        )
        assertEquals(GestureAction.NONE, disabled.triggerMappings[slide])
        roundTrip(disabled)
        assertEquals(enabled, restore(
            key to "single_finger_touch_slide:quick_menu",
            "gestureConfig" to "single_finger_touch_slide:future",
        ))
    }

    @Test fun androidGestureSwitchesAndLegacyFallbacksDoNotReplaceUnrelatedMappings() {
        val target = StudioState()
        fun restore(vararg entries: Pair<String, Any>): GestureConfig {
            val plan = PreparedSettingsBackup(SettingsBackup(settings = mapOf(*entries)))
            assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
            plan.apply(plan.categories, target, DesktopPreferences(root))
            return target.sampling.multiFinger
        }
        val disabled = GestureConfig()
            .withTriggerMapping(GestureTrigger.QUICK_PINCH, GestureAction.NONE)
            .withTriggerMapping(GestureTrigger.THREE_FINGER_SWIPE_DOWN, GestureAction.NONE)
        assertEquals(disabled, restore("gestureQuickPinchFit" to false, "gestureThreeFingerEditMenu" to false))
        assertEquals(disabled, restore("gestureContinuousUndo" to false))
        assertFalse(target.sampling.continuousUndo)
        assertTrue(target.sampling.brushSlideAdjustEnabled)
        val extended = disabled
            .withTriggerMapping(GestureTrigger.TWO_FINGER_LONG_PRESS, GestureAction.QUICK_MENU)
            .withTriggerMapping(GestureTrigger.THREE_FINGER_LONG_PRESS, GestureAction.CLEAR_LAYER)
            .withTriggerMapping(GestureTrigger.QUICK_PINCH, GestureAction.RESET_ROTATION)
        assertEquals(extended, restore(
            "gestureQuickPinchFit" to false,
            "gestureThreeFingerEditMenu" to true,
            "gestureConfig" to "quick_menu:two_finger_long_press;three_finger_long_press:clear_layer;" +
                "quick_pinch:reset_rotation",
        ))
        assertEquals(extended, restore(CANVAS_MULTI_FINGER_ACTIONS to "two_finger_tap:undo"))
        assertEquals(extended, restore("brush_slide_adjust_enabled" to false, "gestureContinuousUndo" to "bad"))
        assertFalse(target.sampling.continuousUndo)
        assertFalse(target.sampling.brushSlideAdjustEnabled)
    }

    @Test fun androidTapBindingsOverrideDesktopAndLegacySettingsWithoutResettingUnrelatedBindings() {
        val target = StudioState()
        val sampling = target.sampling
        sampling.doubleTapAction = CanvasDoubleTap.FitCanvas
        sampling.longPressAction = CanvasLongPress.RotateHold
        fun restore(vararg entries: Pair<String, Any>): GestureConfig {
            val plan = PreparedSettingsBackup(SettingsBackup(settings = mapOf(*entries)))
            assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
            plan.apply(plan.categories, target, DesktopPreferences(root))
            return sampling.multiFinger
        }
        val undoOff = "gestureTwoFingerUndo" to false
        val redoOff = "gestureThreeFingerRedo" to false
        val disabled = GestureConfig()
            .withTriggerMapping(GestureTrigger.TWO_FINGER_TAP, GestureAction.NONE)
            .withTriggerMapping(GestureTrigger.THREE_FINGER_TAP, GestureAction.NONE)
        assertEquals(disabled, restore(undoOff, redoOff))
        assertEquals(GestureConfig(), restore(
            "gestureConfig" to "", "gestureTwoFingerUndo" to true, "gestureThreeFingerRedo" to true,
        ))
        val expected = GestureConfig()
            .withTriggerMapping(GestureTrigger.TWO_FINGER_TAP, GestureAction.TOGGLE_ERASER)
            .withTriggerMapping(GestureTrigger.TWO_FINGER_DOUBLE_TAP, GestureAction.RESET_ROTATION)
            .withTriggerMapping(GestureTrigger.FOUR_FINGER_TAP, GestureAction.QUICK_MENU)
        assertEquals(expected, restore(
            CANVAS_MULTI_FINGER_ACTIONS to "two_finger_tap:none;four_finger_tap:quick_menu",
            "gestureConfig" to "two_finger_tap:undo;toggle_eraser:two_finger_tap;two_finger_double_tap:reset_rotation",
            undoOff, redoOff,
        ))
        assertEquals(expected, restore(
            "gestureConfig" to "three_finger_tap:unknown;two_finger_tap:fullscreen;four_finger_tap:invalid:entry",
            "pixel_grid" to true,
        ))
        assertEquals(CanvasDoubleTap.FitCanvas, sampling.doubleTapAction)
        assertEquals(CanvasLongPress.RotateHold, sampling.longPressAction)
    }

    @Test fun androidLongPressSupportsBothMappingFormatsAndIgnoresUnsupportedActions() {
        val target = StudioState()
        fun restore(vararg entries: Pair<String, Any>): CanvasLongPress {
            val plan = PreparedSettingsBackup(SettingsBackup(settings = mapOf(*entries)))
            assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
            plan.apply(plan.categories, target, DesktopPreferences(root))
            return target.sampling.longPressAction
        }
        val disabled = "longPressEyedropperEnabled" to false
        val hold = "single_finger_long_press"
        assertEquals(CanvasLongPress.None, restore(disabled))
        assertEquals(CanvasLongPress.RotateHold, restore("gestureConfig" to "rotate_hold:$hold", disabled))
        assertEquals(CanvasLongPress.Eyedropper, restore("gestureConfig" to "$hold:eyedropper"))
        assertEquals(CanvasLongPress.None, restore("gestureConfig" to "$hold:eyedropper", disabled))
        assertEquals(CanvasLongPress.RotateHold, restore(
            "gestureConfig" to "two_finger_tap:undo;$hold:none;$hold:rotate_hold", disabled,
        ))
        assertEquals(CanvasLongPress.QuickMenu, restore(
            "gestureConfig" to "$hold:quick_menu", disabled, "eyedropperSensitivity" to 8,
        ))
        assertEquals(5, target.sampling.sensitivity)
        assertEquals(CanvasLongPress.QuickMenu, restore("canvas_long_press_action" to "future", "pixel_grid" to true))
        assertEquals(CanvasLongPress.None, restore("gestureConfig" to "$hold:none"))
    }

    @Test fun canvasMenuKeepsTheAndroidOrderAcrossBackupAndPreferenceRestore() {
        val order = "paste,quick:plugin_window,quick:undo,copy,cut"
        val original = StudioState().apply {
            sampling.longPressAction = CanvasLongPress.QuickMenu
            canvasMenu.restore(order)
        }
        val backup = original.captureSettingsBackup(emptyList())
        file.outputStream().use { backup.write(it, SettingsBackup.supported) }
        val restored = SettingsBackup.read(file)
        assertEquals(order, restored.settings["canvas_edit_menu_actions"])
        val plan = PreparedSettingsBackup(restored)
        val prefs = DesktopPreferences(root)
        val target = StudioState()
        plan.apply(setOf(SHORTCUTS_STYLUS), target, prefs)
        assertEquals("cut,copy,paste", target.canvasMenu.encode())
        plan.apply(setOf(SETTINGS_LAYOUT), target, prefs)
        assertEquals(order, target.canvasMenu.encode())
        prefs.save(target)
        val reopened = StudioState()
        prefs.restore(reopened)
        assertEquals(order, reopened.canvasMenu.encode())
        assertEquals(CanvasLongPress.QuickMenu, reopened.sampling.longPressAction)
    }

    @Test fun androidDoubleTapRestoresBothMappingFormatsWithoutResettingUnrelatedBindings() {
        val target = StudioState()
        val tap = "single_finger_double_tap"
        val hold = "single_finger_long_press"
        fun restore(vararg entries: Pair<String, Any>): CanvasDoubleTap {
            val plan = PreparedSettingsBackup(SettingsBackup(settings = mapOf(*entries)))
            assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
            plan.apply(plan.categories, target, DesktopPreferences(root))
            return target.sampling.doubleTapAction
        }
        assertEquals(CanvasDoubleTap.FitCanvas, restore("gestureConfig" to "fit_canvas:$tap;$tap:invalid:entry"))
        assertEquals(CanvasLongPress.Eyedropper, target.sampling.longPressAction)
        assertEquals(CanvasDoubleTap.Eyedropper, restore("gestureConfig" to "$tap:eyedropper;$hold:eyedropper"))
        assertEquals(CanvasLongPress.Eyedropper, target.sampling.longPressAction)
        assertEquals(CanvasDoubleTap.Eyedropper, restore("longPressEyedropperEnabled" to false))
        assertEquals(CanvasLongPress.None, target.sampling.longPressAction)
        assertEquals(CanvasDoubleTap.Eyedropper, restore("canvas_long_press_action" to "rotate_hold"))
        assertEquals(CanvasLongPress.RotateHold, target.sampling.longPressAction)
        assertEquals(CanvasDoubleTap.None, restore("gestureConfig" to "$tap:fit_canvas;$tap:none"))
        assertEquals(CanvasDoubleTap.None, restore("gestureConfig" to "$tap:rotate_hold", "pixel_grid" to true))
        assertEquals(CanvasDoubleTap.None, restore("canvas_double_tap_action" to "future", "pixel_grid" to false))
        assertEquals(CanvasDoubleTap.SelectLayer, restore("gestureConfig" to "$tap:select_layer_at_point"))
        assertEquals(CanvasLongPress.RotateHold, target.sampling.longPressAction)
    }

    @Test fun androidSecondaryBrushColorImportsWithoutReplacingTheForegroundOrComparisonColor() {
        val state = StudioState().apply {
            color = Color.Red
            previousColor = Color.Green
        }
        val backup = SettingsBackup(settings = mapOf("brushSecondaryColor" to "#13cd6a"))
        val plan = PreparedSettingsBackup(backup)
        assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
        plan.apply(plan.categories, state, DesktopPreferences(root))
        assertEquals(Color(0xFF13CD6A), state.secondaryColor)
        assertEquals(Color.Red, state.color)
        assertEquals(Color.Green, state.previousColor)
        assertFailsWith<IllegalArgumentException> {
            PreparedSettingsBackup(SettingsBackup(settings = mapOf("brushSecondaryColor" to "#notrgb")))
        }
    }

    @Test fun partialAndroidQuickColorImportsOnlyChangeValidLayoutValues() {
        val state = StudioState()
        val prefs = DesktopPreferences(root)
        fun applyLayout(vararg entries: Pair<String, Any>) {
            val plan = PreparedSettingsBackup(SettingsBackup(settings = mapOf(*entries)))
            assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
            plan.apply(plan.categories, state, prefs)
        }
        assertFalse("quick_color_anchor_land" in state.captureSettingsBackup(emptyList()).settings)
        applyLayout("quick_color_open" to true)
        applyLayout("quick_color_collapsed" to true)
        applyLayout("quick_color_anchor_land" to "R:8,T:6")
        applyLayout("quick_color_anchor_port" to "L:1,B:5")
        applyLayout("quick_color_tab" to 2)
        applyLayout("quick_color_follows_stylus" to false)
        applyLayout("quick_color_auto_hide_on_stroke" to true)
        applyLayout(
            "quick_color_open" to "false",
            "quick_color_collapsed" to 0,
            "quick_color_anchor_land" to "L:Infinity,B:8",
            "quick_color_anchor_port" to false,
            "quick_color_tab" to 4,
            "quick_color_follows_stylus" to "true",
            "quick_color_auto_hide_on_stroke" to 0,
        )
        assertTrue(state.railQuickColorOpen)
        assertTrue(state.quickColorPlacement.collapsed)
        assertEquals(FloatingEdgeAnchor(true, false, 8f, 6f), state.quickColorPlacement.anchor(landscape = true))
        assertEquals(FloatingEdgeAnchor(false, true, 1f, 5f), state.quickColorPlacement.anchor(landscape = false))
        applyLayout("quick_color_collapsed" to false, "quick_color_anchor_port" to "broken")
        assertFalse(state.quickColorPlacement.collapsed)
        assertEquals(FloatingEdgeAnchor(false, true, 1f, 5f), state.quickColorPlacement.anchor(landscape = false))
        assertEquals(2, state.quickColorTab)
        assertFalse(state.quickColorFollowsStylus)
        assertTrue(state.quickColorAutoHideOnStroke)
    }

    @Test fun standaloneAndroidOpeningWavePreferenceRestoresInTheLayoutCategory() {
        val backup = SettingsBackup(settings = mapOf("canvasOpenWaveEnabled" to false))
        val state = StudioState()
        val plan = PreparedSettingsBackup(backup)
        assertEquals(setOf(SETTINGS_LAYOUT), plan.categories)
        plan.apply(plan.categories, state, DesktopPreferences(root))
        assertFalse(state.appearance.canvasOpenWaveEnabled)
        assertTrue(state.appearance.homeShaderEnabled)
    }

    @Test fun invalidCursorAndLayoutSettingsLeaveWorkingValuesIntact() {
        val state = StudioState()
        state.renderScheduleMode = RenderScheduleMode.BALANCED
        state.appearance.cursor = CursorPreferences(style = 1)
        val backup = SettingsBackup(settings = mapOf(
            "renderScheduleMode" to 99, "cursorStyleMode" to 7, "brushCursorMode" to 12, "layerRowHeightDp" to 0,
            "quick_slider_style" to "unknown", "paintingUiScale" to Float.POSITIVE_INFINITY,
            "quickSliderHeightDp" to 420, "uiOpacity" to Float.NaN,
        ))
        PreparedSettingsBackup(backup).apply(setOf(SETTINGS_LAYOUT), state, DesktopPreferences(root))
        assertEquals(RenderScheduleMode.BALANCED, state.renderScheduleMode)
        assertEquals(CursorPreferences(style = 1), state.appearance.cursor)
        assertEquals(52, state.appearance.layerHeight)
        assertEquals(PaintingPanelDisplay(sliderHeight = 260), state.appearance.panels)
    }

    @Test fun distinctPalettesWithTheSameLocalIdSurviveRepeatedImports() {
        val original = StudioState()
        val local = StudioState()
        val prefs = DesktopPreferences(root)
        assertTrue(original.palettes.create("Remote", listOf("#FF00FF")))
        assertTrue(local.palettes.create("Local", listOf("#00FFFF")))
        val plan = PreparedSettingsBackup(original.captureSettingsBackup(emptyList()))
        repeat(2) { plan.apply(setOf(PALETTES), local, prefs) }
        assertEquals(listOf("Local", "Remote"), local.palettes.users.map { it.name })
        assertEquals(2, local.palettes.users.distinctBy { it.id }.size)
    }

    @Test fun invalidWorkspacesAndOversizedCollectionsCannotPartiallyApplyPreferences() {
        assertFailsWith<IllegalArgumentException> {
            PreparedSettingsBackup(SettingsBackup(settings = mapOf("studio_workspace_layout" to "broken")))
        }
        val prefs = DesktopPreferences(root)
        prefs.canvasPresets = List(MAX_CANVAS_PRESETS) {
            CanvasPresetItem(name = "Local-$it", width = 800, height = 600)
        }
        val plan = PreparedSettingsBackup(SettingsBackup(
            settings = mapOf("autoSaveEnabled" to false),
            presets = """[{"name":"Another","width":128,"height":256}]""",
        ))
        val state = StudioState()
        assertFailsWith<IllegalArgumentException> { plan.apply(plan.categories, state, prefs) }
        assertTrue(state.autoSaveEnabled)
        assertEquals(MAX_CANVAS_PRESETS, prefs.canvasPresets.size)
    }

    @Test fun unsupportedAndDeeplyNestedArchivesFailWithoutExtractingPaths() {
        fun archive(manifest: String) {
            ZipOutputStream(file.outputStream()).use { out ->
                out.putNextEntry(ZipEntry("manifest.json"))
                out.write(manifest.toByteArray())
                out.closeEntry()
                out.putNextEntry(ZipEntry("../unrelated"))
                out.write(10)
                out.closeEntry()
            }
        }
        archive("""{"version":2,"categories":["settings_layout"]}""")
        assertFailsWith<IllegalArgumentException> { SettingsBackup.read(file) }
        archive("""{"categories":["projects"]}""")
        assertFailsWith<IllegalArgumentException> { SettingsBackup.read(file) }
        archive("[".repeat(6000) + "]".repeat(6000))
        assertFailsWith<IllegalArgumentException> { SettingsBackup.read(file) }
        assertFalse(root.resolve("unrelated").exists())
    }
}
