// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BackKeyAction
import com.reverie.paint.studio.KritaTip
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.create.CanvasPresetItem
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.KritaShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.DragKey
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.EyedropperOffsetDirection
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.GestureAction
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.studio.FillOptions
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.OnionDecayMode
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.StrokeFilterOptions
import com.reverie.paint.model.workspace.*
import com.reverie.paint.model.workspace.DockItem.*
import com.reverie.paint.studio.BrushTip
import com.reverie.paint.studio.CanvasDoubleTap
import com.reverie.paint.studio.CanvasLongPress
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.FrameDisplay
import com.reverie.paint.studio.FrameMode
import com.reverie.paint.studio.OnionSettings
import com.reverie.paint.studio.WarpMode
import com.reverie.paint.studio.StudioColorTab
import com.reverie.paint.studio.StudioGradient
import com.reverie.paint.studio.StudioLayoutStyle
import com.reverie.paint.studio.SelectionOptions
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.TimelapseSettings
import com.reverie.paint.studio.TimelapseStats
import com.reverie.paint.studio.StudioTool
import com.reverie.paint.studio.studioKey
import java.io.IOException
import java.nio.file.Files
import java.util.Properties
import kotlin.test.*

class DesktopPreferencesTest {
    private val root = Files.createTempDirectory("reverie-settings-").toFile()
    private val file = root.resolve("settings.properties")

    @Test fun deleteLayerIsDefaultOnlyForNewProfilesAndDoesNotStealLegacyKeys() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        val first = restore()
        assertEquals(Command.DeleteLayer, first.shortcuts.owner("Delete"))
        DesktopPreferences(root).save(first)
        assertEquals(Command.DeleteLayer, restore().shortcuts.owner("Backspace"))
        for (old in listOf("", "shortcuts=", "shortcuts_v2=")) {
            file.writeText("version=1\n$old\n")
            val migrated = restore()
            assertNull(migrated.shortcuts.owner("Delete"))
            assertNull(migrated.shortcuts.owner("Backspace"))
            DesktopPreferences(root).save(migrated)
            assertEquals(migrated.shortcuts.encode(), restore().shortcuts.encode())
        }
        file.writeText("version=1\nshortcuts_v2=selection_erase\tDelete\\nlayer_clear\tF7\n")
        val custom = restore()
        assertEquals(Command.EraseSelection, custom.shortcuts.owner("Delete"))
        assertEquals(Command.Clear, custom.shortcuts.owner("F7"))
        assertNull(custom.shortcuts.owner("Backspace"))
        DesktopPreferences(root).save(custom)
        assertEquals(custom.shortcuts.encode(), restore().shortcuts.encode())
    }

    @Test fun shapeTypeAndPivotSurviveRestartButUnconfirmedGeometryStaysOnTheCanvas() {
        val state = StudioState()
        state.tool = com.reverie.paint.studio.StudioTool.Bezier
        state.shape.pivot = com.reverie.paint.model.ShapePivot.BOTTOM_RIGHT
        state.shape.fillMode = com.reverie.paint.model.ShapeFillMode.STROKE_AND_FILL
        state.tool = com.reverie.paint.studio.StudioTool.Brush
        DesktopPreferences(root).save(state)
        val next = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(state.tool, next.tool)
        assertEquals(com.reverie.paint.model.ShapeType.BEZIER, next.shape.type)
        assertEquals(state.shape.pivot, next.shape.pivot)
        assertEquals(state.shapeOptions, next.shapeOptions)
        assertFalse(next.shape.active)
        assertTrue(next.shape.nodes.isEmpty())
    }

    @Test fun referenceOptionsAreGlobalButImagesAndViewTransformsArePrivateToProjects() {
        val state = StudioState()
        assertTrue(state.referenceAllowRotation)
        assertTrue(state.referenceShowViewport)
        state.referenceAllowRotation = false
        state.referenceShowViewport = false
        state.reference.grayscale = true
        state.reference.install("local-image.png", androidx.compose.ui.graphics.ImageBitmap(4, 4))
        DesktopPreferences(root).save(state)
        val next = StudioState().also(DesktopPreferences(root)::restore)
        assertFalse(next.referenceAllowRotation)
        assertFalse(next.referenceShowViewport)
        assertFalse(next.reference.grayscale)
        assertNull(next.reference.image)
        assertFalse(file.readText().contains("local-image.png"))
    }

    @Test fun referenceSamplingNeverOverwritesTheIndependentToolDefaults() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        val fill = FillOptions(41, LayerSampling.CURRENT, -12, 6, 3, 0.4, "multiply")
        with(state.sampling) {
            this.fill = fill
            picker = LayerSampling.CURRENT
            loupe = EyedropperLoupeStyle.CLASSIC
            offset = EyedropperOffsetDirection.TOP_LEFT
            after = PickerAfterAction.BRUSH
            syncReference(534)
            picker = LayerSampling.REFERENCE
            selection = selection.copy(sampleLayers = LayerSampling.REFERENCE)
            assertEquals(LayerSampling.REFERENCE, this.fill.sampleLayers)
        }
        prefs.save(state)
        val next = StudioState().also(DesktopPreferences(root)::restore)
        with(next.sampling) {
            assertEquals(fill, this.fill)
            assertEquals(LayerSampling.CURRENT, picker)
            assertEquals(LayerSampling.ALL, selection.sampleLayers)
            assertEquals(EyedropperLoupeStyle.CLASSIC, loupe)
            assertEquals(EyedropperOffsetDirection.TOP_LEFT, offset)
            assertEquals(PickerAfterAction.BRUSH, after)
        }
    }

    @Test fun galleryRestoresMembershipAndCoverFromTheNormalizedPathAfterAnInvalidEntry() {
        val artwork = root.resolve("Sketch 0.ora")
        val stored = root.invariantSeparatorsPath + "/Drafts/../Sketch 0.ora"
        file.writeText(
            """
            version=1
            gallery_folder_0=Books
            gallery_0=relative.ora
            gallery_1=$stored
            gallery_member_1=0
            gallery_cover_0=1
            """.trimIndent(),
        )
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        fun checkGallery(restored: DesktopPreferences) {
            assertEquals(listOf(artwork), restored.gallery)
            assertEquals(mapOf(artwork.path to "Books"), restored.galleryFolders.membership)
            assertEquals(mapOf("Books" to artwork.path), restored.galleryFolders.covers)
        }
        checkGallery(prefs)
        prefs.save(state)
        checkGallery(DesktopPreferences(root).also { it.restore(StudioState()) })
    }

    @Test fun smudgeSettingsAndOrdinaryBrushSurviveRestartWithoutOverwritingEachOther() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        state.diameter = 75f
        state.opacity = .33f
        state.brushFlow = .8f
        state.smudgeUseBuiltin()
        state.tool = StudioTool.Smudge
        state.diameter = 22f
        state.opacity = .58f
        state.brushFlow = .12f
        prefs.save(state)
        val restored = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(StudioTool.Smudge, restored.tool)
        assertEquals("", restored.smudgePresetId)
        assertEquals(22f, restored.diameter)
        assertEquals(.58f, restored.opacity)
        assertEquals(.12f, restored.brushFlow)
        restored.tool = StudioTool.Brush
        assertEquals(75f, restored.diameter)
        assertEquals(.33f, restored.opacity)
        assertEquals(.8f, restored.brushFlow)
    }

    @Test fun smallCanvasesNeverReplaceTheSavedLargeDiameterOfTheBrushEraserOrSmudge() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        state.document = state.document.copy(width = 2400, height = 128)
        val sizes = mapOf(StudioTool.Brush to 750f, StudioTool.Eraser to 880f, StudioTool.Smudge to 1000f)
        for ((tool, size) in sizes) {
            state.tool = tool
            state.diameter = size
            assertEquals(size, state.diameter)
        }
        state.document = state.document.copy(width = 200)
        for (tool in sizes.keys) assertEquals(100f, state.diameterFor(tool))
        prefs.save(state)
        val restored = StudioState().also(DesktopPreferences(root)::restore)
        restored.document = state.document.copy(width = 2400)
        for ((tool, size) in sizes) assertEquals(size, restored.diameterFor(tool))
    }

    @Test fun aFullyTransparentBrushRemainsTransparentOnRestart() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        state.opacity = 0f
        prefs.save(state)
        assertEquals(0f, StudioState().also(DesktopPreferences(root)::restore).opacity)
    }

    @Test fun quickSliderChoiceAndPortableFlowSurviveRestartIndependentlyOfOpacityAndPresetFlow() {
        val prefs = DesktopPreferences(root)
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        val state = restore()
        assertEquals(0, state.quickSliderMode)
        assertEquals(1f, state.portableBrushFlow)
        state.quickSliderMode = 1
        state.portableBrushFlow = .27f
        state.opacity = .8f
        state.applyStyle(state.style.copy(panelPinning = true))
        prefs.save(state)
        file.appendText("\npreset_name=Round.kpp\npreset_flow=0.6\n")
        with(restore()) {
            assertEquals(1, quickSliderMode)
            assertEquals(.27f, portableBrushFlow)
            assertEquals(.8f, opacity)
            assertEquals(.6f, presets.active?.flow)
            assertTrue(style.panelPinning)
        }
        file.appendText("\nquick_slider=-1\nportable_brush_flow=0\n")
        assertEquals(0f, restore().portableBrushFlow)
        for (bad in listOf("NaN", "Infinity", "-0.01", "1.1", "oops")) {
            file.appendText("\nquick_slider=2\nportable_brush_flow=$bad\n")
            with(restore()) {
                assertEquals(0, quickSliderMode)
                assertEquals(1f, portableBrushFlow)
            }
        }
    }

    @Test fun longPressActionMigratesTheLegacySwitchAndSurvivesRestart() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        file.writeText("version=1\nlong_press_eyedropper_enabled=false\n")
        val state = restore()
        assertEquals(CanvasLongPress.None, state.sampling.longPressAction)
        file.appendText("canvas_long_press_action=future_action\n")
        assertEquals(CanvasLongPress.None, restore().sampling.longPressAction)
        file.appendText("long_press_eyedropper_enabled=true\n")
        assertEquals(CanvasLongPress.Eyedropper, restore().sampling.longPressAction)
        for (action in CanvasLongPress.entries) {
            state.sampling.longPressAction = action
            DesktopPreferences(root).save(state)
            assertContains(file.readText(), "canvas_long_press_action=${action.id}")
            assertContains(file.readText(), "long_press_eyedropper_enabled=${action == CanvasLongPress.Eyedropper}")
            assertEquals(action, restore().sampling.longPressAction)
        }
    }

    @Test fun doubleTapDefaultsToLayerSelectionAndPersistsIndependentlyOfLongPress() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        file.writeText("version=1\ncanvas_long_press_action=select_layer_at_point\n")
        val state = restore()
        assertEquals(CanvasDoubleTap.SelectLayer, state.sampling.doubleTapAction)
        assertEquals(CanvasLongPress.SelectLayer, state.sampling.longPressAction)
        file.appendText("canvas_double_tap_action=future_action\n")
        assertEquals(CanvasDoubleTap.SelectLayer, restore().sampling.doubleTapAction)
        for (action in CanvasDoubleTap.entries) {
            state.sampling.doubleTapAction = action
            DesktopPreferences(root).save(state)
            assertContains(file.readText(), "canvas_double_tap_action=${action.id}")
            val restored = restore().sampling
            assertEquals(action, restored.doubleTapAction)
            assertEquals(CanvasLongPress.SelectLayer, restored.longPressAction)
        }
    }

    @Test fun multiFingerPreferencesPreserveInactiveDoubleTapsAndIgnoreOtherGestureKeys() {
        val prefs = DesktopPreferences(root)
        file.writeText("version=1\ncanvas_double_tap_action=none\n")
        val state = StudioState().also(prefs::restore)
        assertEquals(GestureConfig(), state.sampling.multiFinger)
        state.sampling.multiFinger = GestureConfig()
            .withTriggerMapping(GestureTrigger.TWO_FINGER_DOUBLE_TAP, GestureAction.FLIP_CANVAS_H)
            .withTriggerMapping(GestureTrigger.THREE_FINGER_TAP, GestureAction.NONE)
            .withTriggerMapping(GestureTrigger.FOUR_FINGER_TAP, GestureAction.NEW_LAYER)
        prefs.save(state)
        val properties = Properties().apply { file.inputStream().use { load(it) } }
        val encoded = properties.getProperty("canvas_multi_finger_actions")
        assertEquals(state.sampling.multiFinger.serializeMultiFingerBindings(), encoded)
        assertFalse("gestureConfig" in properties.keys)
        val restored = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(state.sampling.multiFinger, restored.sampling.multiFinger)
        assertTrue(restored.sampling.multiFinger.isTapConflict(GestureTrigger.TWO_FINGER_DOUBLE_TAP))
        assertEquals(CanvasDoubleTap.None, restored.sampling.doubleTapAction)

        file.writeText(
            "version=1\ncanvas_multi_finger_actions=two_finger_tap:future;three_finger_tap:rotate_hold;" +
                "quick_menu:four_finger_tap;single_finger_long_press:none\n",
        )
        val partial = StudioState().also(DesktopPreferences(root)::restore)
        val expected = GestureConfig().withTriggerMapping(GestureTrigger.FOUR_FINGER_TAP, GestureAction.QUICK_MENU)
        assertEquals(expected, partial.sampling.multiFinger)
        assertEquals(CanvasLongPress.Eyedropper, partial.sampling.longPressAction)
    }

    @Test fun legacyTouchSlideSurvivesRestartWithoutDuplicatingSingleFingerPreferences() {
        val key = CANVAS_MULTI_FINGER_ACTIONS
        val slide = GestureTrigger.SINGLE_FINGER_TOUCH_SLIDE
        file.writeText("version=1\n$key=three_finger_swipe_down:none;quick_menu:single_finger_touch_slide\n")
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        assertEquals(slide, state.sampling.multiFinger.getTrigger(GestureAction.QUICK_MENU))
        state.sampling.doubleTapAction = CanvasDoubleTap.None
        fun saved(): String {
            prefs.save(state)
            val data = Properties().apply { file.inputStream().use { load(it) } }
            val reopened = StudioState().also(DesktopPreferences(root)::restore)
            assertEquals(state.sampling.multiFinger, reopened.sampling.multiFinger)
            assertEquals(CanvasDoubleTap.None, reopened.sampling.doubleTapAction)
            return data.getProperty(key)
        }
        val enabled = saved()
        assertContains(enabled, "single_finger_touch_slide:quick_menu")
        assertFalse("single_finger_double_tap" in enabled)
        assertFalse("single_finger_long_press" in enabled)
        state.sampling.multiFinger = state.sampling.multiFinger.withTriggerMapping(slide, GestureAction.NONE)
        assertContains(saved(), "single_finger_touch_slide:none")
        state.sampling.multiFinger = GestureConfig()
        assertEquals(GestureConfig().serializeMultiFingerBindings(), saved())
    }

    @Test fun olderTapOnlyPreferencesGainAndroidDefaultsAndNewRowsSurviveRestart() {
        val old = "two_finger_tap:none;two_finger_double_tap:none;three_finger_tap:redo;" +
            "three_finger_double_tap:none;four_finger_tap:fullscreen"
        file.writeText("version=1\ncanvas_multi_finger_actions=$old\n")
        val state = StudioState().also(DesktopPreferences(root)::restore)
        val expected = GestureConfig().withTriggerMapping(GestureTrigger.TWO_FINGER_TAP, GestureAction.NONE)
        assertEquals(expected, state.sampling.multiFinger)
        assertTrue(state.sampling.continuousUndo)
        assertTrue(state.sampling.brushSlideAdjustEnabled)
        state.sampling.multiFinger = expected
            .withTriggerMapping(GestureTrigger.TWO_FINGER_LONG_PRESS, GestureAction.EYEDROPPER)
            .withTriggerMapping(GestureTrigger.THREE_FINGER_LONG_PRESS, GestureAction.CLEAR_LAYER)
            .withTriggerMapping(GestureTrigger.QUICK_PINCH, GestureAction.RESET_ROTATION)
            .withTriggerMapping(GestureTrigger.THREE_FINGER_SWIPE_DOWN, GestureAction.NONE)
        state.sampling.continuousUndo = false
        state.sampling.brushSlideAdjustEnabled = false
        DesktopPreferences(root).save(state)
        val restored = StudioState().also(DesktopPreferences(root)::restore).sampling
        assertEquals(state.sampling.multiFinger, restored.multiFinger)
        assertFalse(restored.continuousUndo)
        assertFalse(restored.brushSlideAdjustEnabled)
        assertContains(file.readText(), "gesture_continuous_undo=false")
        assertContains(file.readText(), "brush_slide_adjust_enabled=false")
        file.writeText("version=1\ngestureContinuousUndo=false\nbrush_slide_adjust_enabled=bad\n")
        val legacy = StudioState().also(DesktopPreferences(root)::restore).sampling
        assertFalse(legacy.continuousUndo)
        assertTrue(legacy.brushSlideAdjustEnabled)
    }

    @Test fun canvasBackDefaultsToNoActionAndKeepsTheAndroidIdsAcrossRestart() {
        fun read() = StudioState().also(DesktopPreferences(root)::restore).backKeyAction
        assertEquals(BackKeyAction.NONE, read())
        file.writeText("version=1\nbackKeyAction=open_settings\n")
        assertEquals(BackKeyAction.OPEN_SETTINGS, read())
        file.writeText("version=1\nback_key_action=unknown\nbackKeyAction=exit\n")
        assertEquals(BackKeyAction.NONE, read())
        for (action in BackKeyAction.entries) {
            DesktopPreferences(root).save(StudioState().apply { backKeyAction = action })
            assertContains(file.readText(), "back_key_action=" + action.id)
            assertEquals(action, read())
        }
    }

    @Test fun longPressPickerKeepsTheLevelWhileDisabledAndBoundsInvalidPreferences() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        with(state.sampling) {
            assertTrue(longPressEnabled)
            assertEquals(3, sensitivity)
            assertEquals(380L, longPressDelayMs)
            assertEquals(1.5f, longPressSlopDp)
            sensitivity = 5
            longPressEnabled = false
        }
        prefs.save(state)
        fun restored() = StudioState().also(DesktopPreferences(root)::restore).sampling
        with(restored()) {
            assertFalse(longPressEnabled)
            assertEquals(5, sensitivity)
            assertEquals(240L, longPressDelayMs)
            assertEquals(2.1f, longPressSlopDp, .001f)
        }
        file.appendText("\ncanvas_long_press_action=invalid")
        file.appendText("\nlong_press_eyedropper_enabled=oops\neyedropper_sensitivity=-1\n")
        with(restored()) {
            assertTrue(longPressEnabled)
            assertEquals(1, sensitivity)
            assertEquals(520L, longPressDelayMs)
            assertEquals(.9f, longPressSlopDp, .001f)
        }
        file.appendText("\neyedropper_sensitivity=7\n")
        assertEquals(5, restored().sensitivity)
        file.appendText("\neyedropper_sensitivity=bad\n")
        assertEquals(3, restored().sensitivity)
    }

    @Test fun quickColorUsesAndroidDefaultsAndRestartsIndependentlyOfTheColorPanel() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        fun checkDefaults() {
            val state = restore()
            assertEquals(0, state.quickColorTab)
            assertTrue(state.quickColorFollowsStylus)
            assertFalse(state.quickColorAutoHideOnStroke)
        }
        checkDefaults()
        file.writeText("version=1\n")
        checkDefaults()
        val state = restore()
        state.colorTab = StudioColorTab.Palette
        for (tab in 0..3) {
            state.quickColorTab = tab
            state.quickColorFollowsStylus = tab % 2 == 0
            state.quickColorAutoHideOnStroke = tab >= 2
            DesktopPreferences(root).save(state)
            val restored = restore()
            assertEquals(tab, restored.quickColorTab)
            assertEquals(state.quickColorFollowsStylus, restored.quickColorFollowsStylus)
            assertEquals(state.quickColorAutoHideOnStroke, restored.quickColorAutoHideOnStroke)
            assertEquals(StudioColorTab.Palette, restored.colorTab)
        }
        val values = Properties().apply { file.reader().use { load(it) } }
        assertEquals("3", values.getProperty("quick_color_tab"))
        assertEquals("false", values.getProperty("quick_color_follows_stylus"))
        assertEquals("true", values.getProperty("quick_color_auto_hide_on_stroke"))
        file.appendText("\nquick_color_follows_stylus=0\nquick_color_auto_hide_on_stroke=1\n")
        for (invalid in listOf("-1", "4", "bad")) {
            file.appendText("quick_color_tab=$invalid\n")
            checkDefaults()
        }
    }

    @Test fun quickColorWindowRetainsIndependentLandscapeAndPortraitAnchorsAcrossRestarts() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        val landscape = FloatingEdgeAnchor(true, true, 15.25f, 9f)
        val portrait = FloatingEdgeAnchor(false, false, 3f, 7.5f)
        val state = restore()
        state.applyStyle(state.style.selectMode(WorkspaceMode.ATTACHED))
        state.showPanel(QUICK_COLOR)
        state.quickColorPlacement.restore(true, landscape, portrait)
        state.applyStyle(state.style.selectMode(WorkspaceMode.STUDIO))
        DesktopPreferences(root).save(state)
        val values = Properties().apply { file.reader().use { load(it) } }
        assertEquals("true", values.getProperty("quick_color_open"))
        assertEquals("true", values.getProperty("quick_color_collapsed"))
        assertEquals("R:15.25,B:9.0", values.getProperty("quick_color_anchor_land"))
        assertEquals("L:3.0,T:7.5", values.getProperty("quick_color_anchor_port"))

        val restored = restore()
        assertTrue(restored.railQuickColorOpen)
        assertTrue(restored.quickColorPlacement.collapsed)
        assertEquals(landscape, restored.quickColorPlacement.anchor(landscape = true))
        assertEquals(portrait, restored.quickColorPlacement.anchor(landscape = false))
        assertFalse(restored.panelVisible(QUICK_COLOR))
        restored.applyStyle(restored.style.selectMode(WorkspaceMode.FLOATING))
        assertTrue(restored.panelVisible(QUICK_COLOR))
        restored.showPanel(QUICK_COLOR, false)
        restored.quickColorPlacement.restore(false, null, portrait)
        DesktopPreferences(root).save(restored)
        val reopened = restore()
        assertFalse(reopened.railQuickColorOpen)
        assertFalse(reopened.quickColorPlacement.collapsed)
        assertNull(reopened.quickColorPlacement.anchor(landscape = true))
        assertEquals(portrait, reopened.quickColorPlacement.anchor(landscape = false))
        assertFalse("quick_color_anchor_land" in file.readText())
    }

    @Test fun malformedQuickColorWindowSettingsFallBackIndependently() {
        file.writeText(
            "version=1\nquick_color_open=1\nquick_color_collapsed=TRUE\n" +
                "quick_color_anchor_land=R:NaN,B:10\nquick_color_anchor_port=L:3,T:7\n",
        )
        val restored = StudioState().also(DesktopPreferences(root)::restore)
        assertFalse(restored.railQuickColorOpen)
        assertFalse(restored.quickColorPlacement.collapsed)
        assertNull(restored.quickColorPlacement.anchor(landscape = true))
        assertEquals(FloatingEdgeAnchor(false, false, 3f, 7f), restored.quickColorPlacement.anchor(landscape = false))
    }

    @Test fun previousColorOnlySeedsTheSecondaryBrushColorForLegacyProfiles() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(Color.White, restore().secondaryColor)
        for (key in listOf("previous_color", "previousColor")) {
            file.writeText("version=1\n$key=${Color.Blue.toArgb()}\n")
            val migrated = restore()
            assertEquals(Color.Blue, migrated.previousColor)
            assertEquals(Color.Blue, migrated.secondaryColor)

            migrated.previousColor = Color.Red
            DesktopPreferences(root).save(migrated)
            val reopened = restore()
            assertEquals(Color.Red, reopened.previousColor)
            assertEquals(Color.Blue, reopened.secondaryColor)
        }
        file.appendText("\nsecondary_color=invalid\n")
        val damaged = restore()
        assertEquals(Color.Red, damaged.previousColor)
        assertEquals(Color.White, damaged.secondaryColor)
    }

    @Test fun colorSelectionRestoresAllModifiersButNeverATemporaryReference() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        assertEquals(SelectionOptions(), state.selectionOptions)
        state.tool = StudioTool.SelectSimilar
        state.selectionOptions = SelectionOptions(
            tolerance = 38, sampleLayers = 0, closeGap = 3, expand = -4, smooth = 5, feather = 9,
        )
        prefs.save(state)
        val next = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(state.selectionOptions, next.selectionOptions)
        assertEquals(state.tool, next.tool)
        file.appendText("\nsel_sample=2\nsel_tol=1000\nsel_feather=-42\nsel_expand=oops\n")
        val repaired = StudioState().also(DesktopPreferences(root)::restore).selectionOptions
        assertTrue(repaired.sampleLayers in 0..1)
        assertEquals(100, repaired.tolerance)
        assertEquals(0, repaired.feather)
        assertEquals(0, repaired.expand)
    }

    @Test fun performanceHudIsOffByDefaultAndOptInIsLocalToThisMachine() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        assertFalse(state.performanceHudEnabled)
        state.performanceHudEnabled = true
        prefs.save(state)
        assertTrue(StudioState().also(DesktopPreferences(root)::restore).performanceHudEnabled)
        val backup = state.captureSettingsBackup(emptyList())
        assertFalse("performance_hud_enabled" in backup.settings)
        assertFalse("perfHud" in backup.settings)
        state.performanceHudEnabled = false
        prefs.save(state)
        assertFalse(StudioState().also(DesktopPreferences(root)::restore).performanceHudEnabled)
    }

    @Test fun renderSchedulingUsesStableIdsAndOldOrDamagedProfilesKeepTheOriginalCadence() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        assertEquals(RenderScheduleMode.PERFORMANCE, state.renderScheduleMode)
        for (mode in RenderScheduleMode.entries) {
            state.renderScheduleMode = mode
            prefs.save(state)
            val restored = StudioState().also(DesktopPreferences(root)::restore)
            assertEquals(mode, restored.renderScheduleMode)
        }
        for (extra in listOf("", "render_schedule_mode=broken", "render_schedule_mode=99")) {
            file.writeText("version=1\nmax_undo_steps=200\n$extra\n")
            val restored = StudioState().also(DesktopPreferences(root)::restore)
            assertEquals(RenderScheduleMode.PERFORMANCE, restored.renderScheduleMode)
            assertEquals(200, restored.maxUndoSteps)
        }
    }

    @Test fun historyControlsDefaultToEnabledAndPersistIndependently() {
        val prefs = DesktopPreferences(root)
        val initial = StudioState().also(prefs::restore)
        assertTrue(initial.history.barEnabled)
        assertTrue(initial.history.toastEnabled)
        assertEquals(50, initial.maxUndoSteps)
        initial.maxUndoSteps = 200
        initial.history.barEnabled = false
        prefs.save(initial)
        val next = StudioState().also(DesktopPreferences(root)::restore)
        assertFalse(next.history.barEnabled)
        assertTrue(next.history.toastEnabled)
        assertEquals(200, next.maxUndoSteps)
        next.history.barEnabled = true
        next.history.toastEnabled = false
        prefs.save(next)
        val restored = StudioState().also(DesktopPreferences(root)::restore)
        assertTrue(restored.history.barEnabled)
        assertFalse(restored.history.toastEnabled)
    }

    @Test fun layerHeaderAlphaShortcutDefaultsToClippingAndRestoresTheUserChoice() {
        val prefs = DesktopPreferences(root)
        val initial = StudioState()
        prefs.restore(initial)
        assertFalse(initial.layerHeaderInheritAlpha)
        initial.layerHeaderInheritAlpha = true
        prefs.save(initial)
        val next = StudioState()
        DesktopPreferences(root).restore(next)
        assertTrue(next.layerHeaderInheritAlpha)
    }

    @Test fun canvasTourCompletionIsIndependentOfInitialLayoutSetupAndOlderInstalls() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        val fresh = restore()
        assertFalse(fresh.onboarding.completed)
        val prefs = DesktopPreferences(root).apply { workspaceSetupCompleted = true }
        prefs.save(fresh)
        assertFalse(restore().onboarding.completed)
        fresh.onboarding.completed = true
        prefs.save(fresh)
        assertTrue(restore().onboarding.completed)
        file.writeText("version=1\nworkspace_setup_completed_v2=true\n")
        assertTrue(restore().onboarding.completed)
    }

    @Test fun onlyFreshProfilesNeedTheLayoutGuideAndAnUnfinishedGuideRemainsPending() {
        val state = StudioState()
        val prefs = DesktopPreferences(root).apply { restore(state) }
        assertFalse(prefs.workspaceSetupCompleted)
        assertTrue(state.studio)
        prefs.save(state)
        assertFalse(DesktopPreferences(root).apply { restore(StudioState()) }.workspaceSetupCompleted)
        prefs.workspaceSetupCompleted = true
        state.promptSaveOnExit = false
        state.appLanguage = "en"
        prefs.save(state)
        val next = StudioState()
        assertTrue(DesktopPreferences(root).apply { restore(next) }.workspaceSetupCompleted)
        assertFalse(next.promptSaveOnExit)
        assertEquals("en", next.appLanguage)
        file.writeText("version=1\n")
        val upgraded = StudioState()
        assertTrue(DesktopPreferences(root).apply { restore(upgraded) }.workspaceSetupCompleted)
        assertTrue(upgraded.promptSaveOnExit)
    }

    @Test fun homeRemembersOnlyExplicitProjectsAndRestoresGalleryLayoutAndPresetEdits() {
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        assertEquals(0, state.homeEntry)
        assertTrue(state.studio)
        state.homeEntry = 2
        state.autoSaveEnabled = false
        state.autoSaveIntervalMinutes = 15
        state.autoSaveMaxSnapshots = 12
        state.autoSaveToastEnabled = false
        val files = (0..9).map { root.resolve("$it 🎨.ora").apply { writeText("test") } }
        files.forEach(prefs::rememberProject)
        prefs.rememberProject(files[4])
        prefs.forgetProjects(setOf(files[8].path))
        assertTrue(files[8].exists())
        prefs.homeLayout = legacyHomeLayout("quick_canvas,unknown,quick_canvas,continue_artwork,color_inspiration")
        prefs.homePaletteMode = 1
        prefs.galleryOptions.sort = "NAME"
        prefs.galleryOptions.cardSize = "LARGE"
        prefs.galleryOptions.showMeta = false
        assertFalse(prefs.ignoreLargeCanvasWarning)
        prefs.ignoreLargeCanvasWarning = true
        prefs.canvasPresets = listOf(CanvasPresetItem(name = "Print", width = 510, height = 512, defaultPpi = 240))
        state.presets.active = StudioPreset("paint.kpp", 1f, 0f, 0f, dynamics = PresetDynamics.restore("mask=1"))
        prefs.save(state)
        val restored = StudioState()
        val next = DesktopPreferences(root).apply { restore(restored) }
        assertEquals(2, restored.homeEntry)
        assertFalse(restored.autoSaveEnabled)
        assertEquals(15, restored.autoSaveIntervalMinutes)
        assertEquals(12, restored.autoSaveMaxSnapshots)
        assertFalse(restored.autoSaveToastEnabled)
        assertEquals("mask=1", restored.presets.active?.dynamics?.encoded)
        assertEquals(prefs.homeLayout, next.homeLayout)
        assertEquals(1, next.homePaletteMode)
        assertEquals(
            listOf("quick_canvas", "continue_artwork", "color_inspiration"),
            next.homeLayout.visibleCards().map { it.key },
        )
        assertEquals(6, legacyHomeLayout("future_card").visibleCards().size)
        assertEquals("LARGE", next.galleryOptions.cardSize)
        assertEquals("NAME", next.galleryOptions.sort)
        assertFalse(next.galleryOptions.showMeta)
        assertEquals(9, next.gallery.size)
        assertEquals(files[4], next.gallery.first())
        assertFalse(files[8] in next.gallery)
        assertEquals(240, next.canvasPresets.single().defaultPpi)
        assertTrue(next.ignoreLargeCanvasWarning)
        assertEquals(0, maxCanvasLayers(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(128, maxCanvasLayers(64, 64))
    }

    @Test fun editorSettingsSurviveRestartAndInvalidShapesNeverEnableAnUnsupportedColorModel() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().apply {
            colorModel = "hsl"
            harmonyHue = 142f
            shadingSphere = true
            sphereBase = color
            autoTip = KritaTip(KritaShape.Rectangle, .5f, .63f, .12f, -27f)
        }
        prefs.save(state)
        val roundTrip = StudioState().also(prefs::restore)
        assertEquals(state.autoTip, roundTrip.autoTip)
        assertEquals("hsl", roundTrip.colorModel)
        assertEquals(142f, roundTrip.harmonyHue)
        assertTrue(roundTrip.shadingSphere)
        assertEquals(state.sphereBase, roundTrip.sphereBase)
        assertFalse(BrushTip.Krita in roundTrip.brushTips)
        roundTrip.kritaAvailable = true
        assertTrue(BrushTip.Krita in roundTrip.brushTips)

        file.appendText("\nwheel_shape=CIRCLE\nkrita_hardness=NaN\nkrita_ratio=0\nkrita_angle=200\n")
        val restored = StudioState().also(prefs::restore)
        assertEquals("CIRCLE", restored.wheelShape)
        assertEquals("hsv", restored.colorModel)
        assertEquals(KritaTip(shape = KritaShape.Rectangle, spacing = .12f), restored.autoTip)
    }

    @Test fun closingAtHomeDoesNotFreezeTheFallbackTipAndSavedChoicesWin() {
        val fresh = DesktopPreferences(root)
        val state = StudioState()
        fresh.restore(state)
        assertTrue(fresh.initialBrushPending)
        fresh.save(state)
        val next = DesktopPreferences(root)
        next.restore(state)
        assertTrue(next.initialBrushPending)
        state.presets.names = listOf("basic.kpp")
        next.save(state)
        val saved = DesktopPreferences(root)
        saved.restore(StudioState())
        assertFalse(saved.initialBrushPending)
    }

    @Test fun presetSelectionAndFavoritesAreRestoredWithBoundedControls() {
        val prefs = DesktopPreferences(root)
        val state = StudioState().apply {
            presets.active = StudioPreset("Basic_mix.kpp", .5f, -90f, .17f)
            presets.favorites = setOf("Basic_circle.kpp", "Basic_mix.kpp")
        }
        prefs.save(state)
        val restored = StudioState().also(prefs::restore)
        assertEquals(state.activePreset, restored.activePreset)
        assertEquals(state.presets.favorites, restored.presets.favorites)
        file.appendText("\npreset_flow=NaN\npreset_angle=800\npreset_spacing=-1\n")
        assertEquals(StudioPreset("Basic_mix.kpp", 1f, 0f, 0f), StudioState().also(prefs::restore).activePreset)
    }

    @AfterTest fun cleanUp() {
        root.deleteRecursively()
    }

    @Test fun layoutModesShareTheDocumentButKeepTheirOptionsAndRestoreOnlyStableState() {
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        val original = Workspace.default().hide(BRUSH).copy(locked = true)
        state.workspace = original
        val options = state.style.floating.copy(
            topBarPosition = PanelPosition(PanelEdge.RIGHT),
            sliderRailPosition = PanelPosition(PanelEdge.BOTTOM, PanelAlignment.START),
            toolRailPosition = PanelPosition(PanelEdge.TOP, PanelAlignment.CENTER),
            marginDp = 35, scale = 1.25f,
            panelOrder = state.style.floating.panelOrder.reversed(), topBarActionIds = listOf("copy", "paste"),
        )
        for (mode in WorkspaceMode.entries) {
            val style = StudioLayoutStyle(mode, leftHand = true, floating = options, status = true)
            state.applyStyle(style)
            assertNull(state.overlay)
            if (!state.studio) {
                state.showPanel(LAYERS)
                state.showPanel(COLOR)
                assertFalse(state.panelVisible(LAYERS))
                assertTrue(state.panelVisible(COLOR))
            }
            state.colorTab = StudioColorTab.Palette
            prefs.save(state)
            val restored = StudioState().also(prefs::restore)
            assertEquals(original, restored.workspace)
            assertEquals(style, restored.style)
            assertEquals(StudioColorTab.Palette, restored.colorTab)
            assertNull(restored.overlay)
        }
        state.resetLayout()
        assertEquals(original, state.workspace)
        assertEquals(options, state.style.floating)
    }

    @Test fun oldOrMalformedPreferencesDefaultToStudioAndValidateEachRailIndependently() {
        val prefs = DesktopPreferences(root)
        fun restore() = StudioState().also(prefs::restore)
        assertEquals(WorkspaceMode.STUDIO, restore().style.mode)
        file.writeText("version=1\n")
        assertEquals(StudioLayoutStyle(), restore().style)
        file.writeText(
            """
            version=1
            workspace_layout_mode=other
            floating_margin_dp=70
            floating_scale=NaN
            floating_top_bar=RIGHT.START
            floating_tool_rail=LEFT.INVALID
            color_panel_tab=invalid
            """.trimIndent(),
        )
        val defaults = StudioLayoutStyle()
        val config = defaults.floating.copy(topBarPosition = PanelPosition(PanelEdge.RIGHT, PanelAlignment.START))
        assertEquals(defaults.copy(floating = config), restore().style)
        assertEquals(StudioColorTab.Wheel, restore().colorTab)
    }

    @Test fun timelapseOptInAndBudgetsSurviveRestartButNoSessionStatisticsLeak() {
        val prefs = DesktopPreferences(root)
        assertFalse(StudioState().also(prefs::restore).timelapse.settings.enabled)
        assertFalse(prefs.recordingDirectory.exists())
        val recording = TimelapseSettings(true, 500, 1234, 1440, 92)
        prefs.save(StudioState().apply {
            timelapse.settings = recording
            timelapse.stats = TimelapseStats(111, 33_400)
        })
        val restored = StudioState().also(DesktopPreferences(root)::restore).timelapse
        assertEquals(recording, restored.settings)
        assertEquals(TimelapseStats(), restored.stats)
        file.writeText(
            "version=1\ntimelapse_recording=yes\ntimelapse_min_interval_ms=0\ntimelapse_quality=9999\n" +
                "timelapse_max_frames=bad\ntimelapse_resolution=99999999\n",
        )
        val invalid = StudioState().also(prefs::restore).timelapse
        assertEquals(TimelapseSettings(false, 100, 3000, 3840, 100), invalid.settings)
    }

    @Test fun onionTuningPersistsButOpeningAnUnrelatedWorkNeverHidesLayers() {
        val settings = OnionSettings(3, 0, 112, 98, OnionDecayMode.SMOOTH)
        val view = FrameDisplay(FrameMode.ONION, true, settings)
        val prefs = DesktopPreferences(root)
        prefs.save(StudioState().apply { flipbook.display = view })
        fun load() = StudioState().also(prefs::restore).flipbook.display
        assertEquals(view.copy(mode = FrameMode.ALL), load())
        file.writeText("version=1\nonion_previous=-1\nonion_next=11\nonion_decay=other\nonion_tint=101\n")
        assertEquals(FrameDisplay(), load())
    }

    @Test fun timelineAndFlipbookTuningStayIndependentAcrossLaunches() {
        val prefs = DesktopPreferences(root)
        val tuned = OnionSettings(2, 4, 80, 45, OnionDecayMode.SMOOTH, keyframesOnly = true)
        val flipbook = OnionSettings(0, 2, 240, 30, OnionDecayMode.SMOOTH)
        prefs.save(StudioState().apply {
            animation.manualKeyframes = true
            animation.onionSkin = true
            animation.onionSettings = tuned
            this.flipbook.display = FrameDisplay(onion = flipbook)
        })
        val state = StudioState().also(prefs::restore)
        assertEquals(tuned, state.animation.onionSettings)
        assertEquals(flipbook, state.flipbook.display.onion)
        assertTrue(state.animation.manualKeyframes)
        assertFalse(state.animation.onionSkin)
        file.writeText("version=1\nmanual_keyframes=other\ntimeline_onion_tint=101\ntimeline_onion_keyframes=yes\n")
        val defaults = StudioState().also(prefs::restore)
        assertFalse(defaults.animation.manualKeyframes)
        assertEquals(OnionSettings(), defaults.animation.onionSettings)
    }

    @Test fun dragOverridesKeepExplicitOffAndResumeGlobalInheritanceWhenRemoved() {
        val prefs = DesktopPreferences(root)
        val state = StudioState()
        assertTrue(state.shortcutDrags.isEmpty())
        state.shortcutDrags = mapOf(
            DragKey.ALT.slot("global") to DragAction.SIZE,
            DragKey.ALT.slot("brush") to DragAction.ERASE,
            DragKey.ALT.slot("eraser") to DragAction.OFF,
            DragKey.ZOOM.slot("eraser") to DragAction.ROTATE,
        )
        prefs.save(state)
        val reopened = DesktopPreferences(root)
        val restored = StudioState().also(reopened::restore)
        assertEquals(state.shortcutDrags, restored.shortcutDrags)
        assertEquals(DragAction.SIZE, DragKey.ALT.resolve(restored.shortcutDrags, "global"))
        assertEquals(DragAction.ERASE, DragKey.ALT.resolve(restored.shortcutDrags, "brush"))
        assertEquals(DragAction.OFF, DragKey.ALT.resolve(restored.shortcutDrags, "eraser"))
        restored.shortcutDrags -= DragKey.ALT.slot("eraser")
        reopened.save(restored)
        val latest = StudioState().also(DesktopPreferences(root)::restore)
        assertEquals(DragAction.SIZE, DragKey.ALT.resolve(latest.shortcutDrags, "eraser"))
        assertEquals(DragAction.ROTATE, DragKey.ZOOM.resolve(latest.shortcutDrags, "eraser"))
    }

    @Test fun galleryEditsAndDragResetsRetainUnrecognizedAndroidBindings() {
        val key = "shortcut_drag_actions"
        val unknown = listOf("global:ALT:FUTURE", "pencil:SIZE:ZOOM", "brush:OTHER:ERASE", "bad")
        val values = Properties().apply {
            setProperty("version", "1")
            setProperty(key, (unknown + "global:Q:PAN").joinToString("\n"))
        }
        file.writer().use { values.writeSettings(it) }
        fun entries(): Set<String> {
            val saved = Properties()
            file.reader().use { saved.load(it) }
            return saved.getProperty(key).lines().toSet()
        }
        val prefs = DesktopPreferences(root)
        val state = StudioState().also(prefs::restore)
        assertEquals(mapOf("global:Q" to DragAction.PAN), state.shortcutDrags)
        prefs.rememberProject(root.resolve("Sketch.ora"))
        prefs.save(state)
        assertEquals((unknown + "global:Q:PAN").toSet(), entries())
        state.shortcutDrags = emptyMap()
        prefs.save(state)
        assertEquals(unknown.toSet(), entries())
        state.shortcutDrags = mapOf("global:ALT" to DragAction.OFF)
        prefs.save(state)
        assertEquals((unknown.drop(1) + "global:ALT:OFF").toSet(), entries())
        assertEquals(state.shortcutDrags, StudioState().also(DesktopPreferences(root)::restore).shortcutDrags)
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun restoresEditorWindowAndRecentFilesWithoutDocumentOrInputState() {
        val state = StudioState().apply {
            workspace = Workspace.default().hide(BRUSH).copy(locked = true)
            dark = false
            fadeToTransparent = true
            liquify = liquify.copy(mode = WarpMode.Left, size = 419.5f, strength = .55f, hardness = .76f)
            mixing.pigment = false
            mixing.radius = 42f
            shortcuts = shortcuts.assign(Command.Undo, 1, "Ctrl+U", transfer = true).assign(StudioTool.Brush, 0, null)
            tool = StudioTool.Eraser
            tip = BrushTip.Soft
            diameter = 325.75f
            pressureSmoothing = .45f
            pressureCurve.select(3)
            speedPressure = true
            speedPressureInfluence = .85f
            smoothing = BrushSmoothing(
                BrushSmoothing.STABILIZER, .75,
                StrokeFilterOptions(mass = .21, drag = .89, samples = 101, finishCurve = false),
            )
            opacity = .32f
            color = Color(0xFFAA8822)
            previousColor = Color(0xFF123456)
            val press = KeyEvent(Key.Spacebar, KeyEventType.KeyDown)
            assertTrue(studioKey(this, press, drawing = false, cancel = { fail() }) { fail() })
            assertTrue(handHeld)
            busy = true
            viewport.pan(25f, 32f)
        }
        val files = (0 until 10).map { root.resolve("调色板 #$it=🌈.revp") }
        val preferences = DesktopPreferences(root).apply {
            directory = root.resolve("工作图").apply { mkdir() }
            recent = listOf(files[0]) + files
            windowWidth = 1560
            windowHeight = 1080
            maximized = true
            save(state)
        }
        val loaded = StudioState()
        val restored = DesktopPreferences(root).apply { restore(loaded) }
        assertEquals(preferences.directory, restored.directory)
        assertEquals(files.take(8), preferences.recent)
        assertEquals(files.take(8), restored.recent)
        assertEquals(1560, restored.windowWidth)
        assertEquals(1080, restored.windowHeight)
        assertTrue(restored.maximized)
        assertEquals(state.workspace, loaded.workspace)
        assertFalse(loaded.dark)
        assertTrue(loaded.fadeToTransparent)
        assertEquals(state.liquify, loaded.liquify)
        assertFalse(loaded.mixing.pigment)
        assertEquals(42f, loaded.mixing.radius)
        assertEquals(state.shortcuts.encode(), loaded.shortcuts.encode())
        assertEquals(Command.Undo, loaded.shortcuts.owner("Ctrl+U"))
        assertNull(loaded.shortcuts.owner("B"))
        assertEquals(state.tool, loaded.tool)
        assertEquals(state.tip, loaded.tip)
        assertEquals(state.diameter, loaded.diameter)
        assertEquals(state.smoothing, loaded.smoothing)
        assertEquals(state.pressureSmoothing, loaded.pressureSmoothing)
        assertEquals(3, loaded.pressureCurve.preset)
        assertEquals(state.pressureCurve.points, loaded.pressureCurve.points)
        assertTrue(loaded.speedPressure)
        assertEquals(.85f, loaded.speedPressureInfluence)
        assertEquals(state.opacity, loaded.opacity)
        assertEquals(state.color, loaded.color)
        assertEquals(state.previousColor, loaded.previousColor)
        assertFalse(loaded.busy)
        assertFalse(loaded.handHeld)
        assertEquals(0f, loaded.viewport.view.panX)
    }

    @Test fun gradientCompositingStartsFreshAfterRestartAsOnAndroid() {
        val state = StudioState().apply {
            gradient = StudioGradient(
                opacity = .6f, blendMode = com.reverie.paint.studio.LayerMode.Burn, dither = false,
            )
        }
        DesktopPreferences(root).save(state)
        val loaded = StudioState()
        DesktopPreferences(root).restore(loaded)
        assertEquals(StudioGradient(opacity = .6f), loaded.gradient)
    }

    @Test fun penInputDefaultsMatchAndroidAndSurviveRestartWithDependentSwitchesOff() {
        fun restore() = StudioState().also(DesktopPreferences(root)::restore)
        fun checkDefaults(state: StudioState) {
            assertFalse(state.penOnlyMode)
            assertTrue(state.penModeSingleFingerPanEnabled)
            assertFalse(state.penModeStylusEyedropperEnabled)
            assertTrue(state.speedPressureFingerOnly)
        }
        checkDefaults(restore())
        file.writeText("version=1\nspeed_pressure=true\n")
        checkDefaults(restore())
        file.writeText(
            "version=1\npen_only_mode=1\npen_mode_single_finger_pan_enabled=FALSE\n" +
                "pen_mode_stylus_eyedropper_enabled=1\nspeed_pressure_finger_only=no\n",
        )
        checkDefaults(restore())
        file.writeText(
            "version=1\npenOnlyMode=true\npenModeSingleFingerPanEnabled=false\n" +
                "penModeStylusEyedropperEnabled=true\nspeedPressureFingerOnly=false\n",
        )
        val state = restore()
        assertTrue(state.penOnlyMode)
        assertFalse(state.penModeSingleFingerPanEnabled)
        assertTrue(state.penModeStylusEyedropperEnabled)
        assertFalse(state.speedPressureFingerOnly)
        state.penOnlyMode = false
        state.speedPressure = false
        DesktopPreferences(root).save(state)
        val text = file.readText()
        assertContains(text, "pen_only_mode=false")
        assertContains(text, "pen_mode_single_finger_pan_enabled=false")
        assertContains(text, "pen_mode_stylus_eyedropper_enabled=true")
        assertFalse("penModeStylusEyedropperEnabled=" in text)
        assertContains(text, "speed_pressure_finger_only=false")
        assertFalse("penOnlyMode=" in text)
        val reopened = restore()
        assertFalse(reopened.penOnlyMode)
        assertFalse(reopened.penModeSingleFingerPanEnabled)
        assertTrue(reopened.penModeStylusEyedropperEnabled)
        assertFalse(reopened.speedPressure)
        assertFalse(reopened.speedPressureFingerOnly)
    }

    @Test fun gradientsKeepStopPrecisionAndDefaultToTheOriginalToolForOlderSettings() {
        val state = StudioState()
        assertFalse(state.speedPressure)
        state.tool = StudioTool.LinearGradient
        state.opacity = .2f
        state.gradient = StudioGradient(
            opacity = .7f,
            kind = 3, repeat = 2, reverse = true,
            stops = listOf(GradientColorStop(.12345679f, -1), GradientColorStop(.9f, 0x00112233)),
        )
        DesktopPreferences(root).save(state)
        val loaded = StudioState()
        DesktopPreferences(root).restore(loaded)
        assertEquals(state.tool, loaded.tool)
        assertEquals(state.gradient, loaded.gradient)
        val values = Properties().apply {
            setProperty("version", "1")
            setProperty("tool", "RadialGradient")
            setProperty("opacity", ".45")
            setProperty("speed_pressure_influence", "NaN")
            setProperty("gradient_stops", "0.34:-1,0.15:-1")
        }
        file.writer().use { values.store(it, null) }
        DesktopPreferences(root).restore(loaded)
        assertEquals(StudioTool.RadialGradient, loaded.tool)
        assertEquals(StudioGradient(kind = 1, opacity = .45f), loaded.gradient)
        assertEquals(.45f, loaded.opacity)
        assertEquals(.7f, loaded.speedPressureInfluence)
        assertFalse(loaded.speedPressure)
        loaded.tool = StudioTool.LinearGradient
        assertEquals(0, loaded.gradient.kind)
        loaded.gradient = loaded.gradient.copy(kind = 1)
        assertEquals(StudioTool.RadialGradient, loaded.tool)
    }

    @Test fun filtersUnsupportedTabsAndRestoreAnchorsButKeepsFloatingTimelineEvenWhenLocked() {
        val mobile = Workspace(
            main = Tabs(listOf(CANVAS, PLUGINS, BRUSH), PLUGINS),
            windows = listOf(DockWindow(TIMELINE.single(), DockRect(25f, 40f, 620f, 240f))),
            locked = true,
            hidden = listOf(
                DockSlot(LAYERS.single(), null, listOf(PLUGINS, BRUSH, CANVAS), index = 2),
                DockSlot(MIXING.single(), null),
                DockSlot(QUICK_OKLCH.single(), null),
            ),
        )
        val values = Properties().apply {
            setProperty("version", "1")
            setProperty("workspace", WorkspaceCodec.encode(mobile))
        }
        file.writer().use { values.store(it, null) }
        val state = StudioState()
        DesktopPreferences(root).restore(state)
        val restored = state.workspace
        assertTrue(restored.locked)
        assertEquals(Tabs(listOf(CANVAS, BRUSH)), restored.main)
        assertEquals(mobile.windows, restored.windows)
        assertEquals(listOf(LAYERS, MIXING, QUICK_OKLCH), restored.hidden.map { it.item })
        val slot = restored.hidden.first()
        assertEquals(LAYERS, slot.item)
        assertEquals(listOf(BRUSH, CANVAS), slot.neighbours)
        assertEquals(1, slot.index)
        assertEquals(restored, restored.forDesktop())
        assertEquals(restored, WorkspaceCodec.decode(WorkspaceCodec.encode(restored)))
    }

    @Test fun malformedFieldsFallBackIndividually() {
        file.writeText("""
            version=1
            workspace=bad
            tool=Missing
            tip=Soft
            dark=false
            color=invalid
            diameter=NaN
            opacity=Infinity
            width=-1
            height=2147483647
            maximized=unknown
            directory=relative
            recent.0=relative
        """.trimIndent())
        val state = StudioState().apply { workspace = Workspace(CANVAS.single()) }
        val preferences = DesktopPreferences(root).apply { restore(state) }
        assertEquals(Workspace.default(), state.workspace)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(BrushTip.Soft.diameter, state.diameter)
        assertEquals(1f, state.opacity)
        assertFalse(state.dark)
        assertEquals(StudioState().color, state.color)
        assertEquals(1280, preferences.windowWidth)
        assertEquals(830, preferences.windowHeight)
        assertFalse(preferences.maximized)
        assertNull(preferences.directory)
        assertTrue(preferences.recent.isEmpty())
    }

    @Test fun absentUnknownCorruptAndOversizedSettingsLeaveDefaultsIntact() {
        val preferences = DesktopPreferences(root)
        val state = StudioState()
        preferences.restore(state)
        assertFalse(file.exists())
        for (invalid in listOf(
            "version=2\ndark=false",
            "version=1\ndark=false\ntool=\\uZZZZ",
            "version=1\ndark=false\n#" + "x".repeat(128 * 1024),
        )) {
            file.writeText(invalid)
            preferences.restore(state)
            assertTrue(state.dark)
            assertEquals(Workspace.default(), state.workspace)
        }
    }

    @Test fun firstLaunchUsesAndroidSwatchesAndNeverRestoresAnExplicitlyDeletedLibrary() {
        val preferences = DesktopPreferences(root)
        val state = StudioState()
        preferences.restore(state)
        preferences.paletteStore.seedIfAbsent(state.palettes, "Basic", "Morandi")
        assertEquals("builtin_basic", state.palettes.selectedId)
        assertEquals(com.reverie.paint.model.PaintingColorDefaults.basic, state.palettes.colors)
        assertEquals(com.reverie.paint.model.PaintingColorDefaults.morandi, state.palettes.users.last().colors)
        assertTrue(state.palettes.delete("builtin_morandi"))
        assertTrue(state.palettes.delete("builtin_basic"))
        preferences.save(state)
        val again = DesktopPreferences(root)
        val restored = StudioState()
        again.restore(restored)
        again.paletteStore.seedIfAbsent(restored.palettes, "Basic", "Morandi")
        assertTrue(restored.palettes.users.isEmpty())
    }

    @Test fun userPalettesSurviveRestartIncludingEmptySetsAndLibrariesLargerThanSettings() {
        val state = StudioState()
        val colors = List(256) { "#" + it.toString(16).padStart(6, '0') }
        repeat(127) { assertTrue(state.palettes.create("颜料 🎨 $it", colors)) }
        assertTrue(state.palettes.create("Empty = 128"))
        state.palettes.addRecent(Color.Blue)
        state.palettes.addRecent(Color.Red)
        state.palettes.addRecent(Color.Blue)
        DesktopPreferences(root).save(state)
        val archive = root.resolve("palettes.properties")
        assertTrue(archive.length() > 128 * 1024)
        val restored = StudioState()
        val preferences = DesktopPreferences(root)
        preferences.restore(restored)
        assertEquals(state.palettes.users, restored.palettes.users)
        assertEquals("Empty = 128", restored.palettes.current?.name)
        assertEquals(listOf("#0000FF", "#FF0000"), restored.palettes.recent)
        restored.palettes.restore(emptyList(), null, emptyList())
        preferences.save(restored)
        val next = StudioState()
        DesktopPreferences(root).restore(next)
        assertTrue(next.palettes.users.isEmpty())
        assertTrue(next.palettes.recent.isEmpty())
        assertNull(next.palettes.current)
    }

    @Test fun twoInstancesKeepIndependentAdditionsAndResolveLocalSelectionAfterAnIdCollision() {
        val first = DesktopPreferences(root)
        val second = DesktopPreferences(root)
        val a = StudioState().also { first.restore(it) }
        val b = StudioState().also { second.restore(it) }
        assertTrue(a.palettes.create("A", listOf("#000000")))
        assertTrue(b.palettes.create("B", listOf("#FFFFFF")))
        assertEquals(a.palettes.selectedId, b.palettes.selectedId)
        first.save(a)
        second.save(b)
        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(listOf("A", "B"), restored.palettes.users.map { it.name })
        assertEquals("#FFFFFF", restored.palettes.current?.colors?.single())
        assertEquals(2, restored.palettes.users.map { it.id }.distinct().size)
        second.save(b)
        assertEquals(2, b.palettes.users.size)
    }

    @Test fun concurrentPaletteEditsSurviveEachOtherAndUnrelatedDeletionsDoNotReappear() {
        val original = StudioState()
        assertTrue(original.palettes.create("Remove"))
        assertTrue(original.palettes.create("Edit"))
        DesktopPreferences(root).save(original)
        val first = DesktopPreferences(root)
        val second = DesktopPreferences(root)
        val a = StudioState().also { first.restore(it) }
        val b = StudioState().also { second.restore(it) }
        assertTrue(a.palettes.add(Color.Red))
        assertTrue(a.palettes.select(a.palettes.users.first().id))
        assertTrue(a.palettes.delete())
        assertTrue(b.palettes.add(Color.Blue))
        first.save(a)
        second.save(b)
        val restored = StudioState()
        DesktopPreferences(root).restore(restored)
        assertEquals(listOf("#FF0000", "#0000FF"), restored.palettes.users.map { it.colors.single() })
        assertEquals("#0000FF", restored.palettes.current?.colors?.single())
    }

    @Test fun aCorruptLibraryCreatedWhileRunningCannotBeReplaced() {
        val preferences = DesktopPreferences(root)
        val state = StudioState().also { preferences.restore(it) }
        val archive = root.resolve("palettes.properties")
        val bad = "version=1\ncount=1\nid_0=a\ncolors_0=\nname_0=".encodeToByteArray() + 0xff.toByte()
        archive.writeBytes(bad)
        assertTrue(state.palettes.create("Blue", listOf("#0000FF")))
        assertFailsWith<IOException> { preferences.save(state) }
        assertContentEquals(bad, archive.readBytes())
        assertEquals("Blue", state.palettes.current?.name)
    }

    @Test fun unknownPaletteVersionsCannotBeOverwrittenByAnOlderSession() {
        val archive = root.resolve("palettes.properties")
        val original = "version=9\ncount=1\n"
        archive.writeText(original)
        val preferences = DesktopPreferences(root)
        val state = StudioState()
        preferences.restore(state)
        assertTrue(state.palettes.users.isEmpty())
        assertTrue(state.palettes.create("New"))
        assertFailsWith<IOException> { preferences.save(state) }
        assertEquals(original, archive.readText())
    }

    @Test fun repeatedWritesReplaceSettingsAndAnInvalidTargetRaisesAnIoError() {
        val state = StudioState()
        val preferences = DesktopPreferences(root)
        preferences.save(state)
        state.dark = false
        preferences.save(state)
        // Only the atomic settings target and the shared, persistent brush lock should remain.
        assertEquals(setOf(file, root.resolve("brushes.lock")), root.listFiles()!!.toSet())
        val loaded = StudioState()
        DesktopPreferences(root).restore(loaded)
        assertFalse(loaded.dark)
        val before = file.readBytes()
        assertFailsWith<IOException> { DesktopPreferences(file).save(state) }
        assertContentEquals(before, file.readBytes())
    }
}
