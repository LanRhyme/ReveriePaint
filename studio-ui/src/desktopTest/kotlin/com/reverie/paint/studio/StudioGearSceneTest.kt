// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import com.reverie.paint.model.BackKeyAction
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.EyedropperOffsetDirection
import com.reverie.paint.model.QuickSliderStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.home.SettingsSubPage
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioGearSceneTest {
    private val layer = StudioLayer(4L, "Ink", true, false, 255)
    private val doc = StudioDocument(640, 480, listOf(layer), 0, true, false, false)

    @Test fun popupStaysInsideEachEdgeAndHandlesAnUndersizedWindow() {
        val menu = GearPosition(8)
        for (left in listOf(0, 868)) for (top in listOf(0, 608)) {
            val at = menu.calculatePosition(
                IntRect(left, top, left + 32, top + 32), IntSize(900, 640), LayoutDirection.Ltr, IntSize(350, 410),
            )
            assertEquals(if (left == 0) 8 else 542, at.x)
            assertEquals(if (top == 0) 40 else 190, at.y)
        }
        assertEquals(
            IntOffset.Zero, menu.calculatePosition(
                IntRect.Zero, IntSize(20, 32), LayoutDirection.Rtl, IntSize(90, 80),
            ),
        )
    }

    @Test fun flipsShareOneToastWithHistoryAndIgnoreTheUndoToastPreference() {
        val state = StudioState()
        val actions = state.actions
        state.history.toastEnabled = false
        actions.viewFlip(horizontal = true, active = true)
        assertEquals(Res.string.toast_view_flip_h_on, actions.message)
        assertEquals(Res.drawable.ic_flip_horizontal, actions.icon)
        actions.viewFlip(horizontal = false, active = false)
        assertEquals(Res.string.toast_view_flip_v_off, actions.message)
        assertEquals(Res.drawable.ic_flip_vertical, actions.icon)
        actions.canvasFlip(horizontal = false)
        val revision = actions.revision
        actions.canvasFlip(horizontal = false)
        assertEquals(revision + 1, actions.revision)
        state.history.notifyAction(redo = false)
        assertEquals(Res.string.toast_canvas_flip_v_done, actions.message)
        state.history.toastEnabled = true
        state.history.notifyAction(redo = false)
        assertEquals(Res.string.toast_undo, actions.message)
        state.history.reset()
        assertNull(actions.message)
    }

    @Test fun exportChoicesReflectCurrentLayerSupport() {
        val flat = listOf("png", "jpg", "webp", "tiff")
        val all = listOf("png", "jpg", "webp", "psd", "kra", "tiff", "revp")
        val withKra = all - "psd"
        val withInfinite = flat + "revp"
        assertEquals(all, doc.gearExportFormats().map { it.extension })
        val global = PaintingSavedSelection("saved", "Edge", null)
        val local = global.copy(id = "mask", hostId = layer.id)
        assertEquals(withInfinite, doc.gearExportFormats(listOf(global)).map { it.extension })
        assertEquals(withKra - "revp", doc.gearExportFormats(listOf(local)).map { it.extension })
        assertEquals(flat, doc.gearExportFormats(listOf(local, global)).map { it.extension })
        val group = layer.copy(id = 5L, node = LayerNode(LayerKind.Group))
        val grouped = doc.copy(layers = listOf(layer.copy(node = LayerNode(depth = 1)), group))
        assertEquals(all, grouped.gearExportFormats().map { it.extension })
        val onFolder = local.copy(id = "folder", hostId = group.id)
        assertEquals(withKra - "revp", grouped.gearExportFormats(listOf(local, onFolder)).map { it.extension })
        val clone = group.copy(node = LayerNode(LayerKind.Clone, argument = 0))
        val cloned = doc.copy(layers = listOf(layer, clone))
        assertEquals(flat, cloned.gearExportFormats(listOf(onFolder)).map { it.extension })
        val pass = group.copy(node = group.node.copy(passThrough = true))
        fun formats(folder: StudioLayer) =
            grouped.copy(layers = listOf(grouped.layers.first(), folder)).gearExportFormats().map { it.extension }
        // PSD uses its group blend key to store pass-through. Keep inactive style settings in KRA.
        assertEquals(all, formats(pass))
        assertEquals(withKra, formats(pass.copy(opacity = 254)))
        assertEquals(withKra, formats(pass.copy(blend = LayerMode.Multiply)))
        assertEquals(all, formats(group.copy(opacity = 154, blend = LayerMode.Multiply)))
        for (enabled in listOf(true, false)) {
            val mask = group.node.copy(maskEnabled = enabled)
            assertEquals(all, formats(group.copy(node = mask)))
            assertEquals(all - "kra", formats(group.copy(node = mask.copy(maskDefaultBlack = true))))
            assertEquals(withInfinite, formats(group.copy(node = mask.copy(maskOpacity = 180))))
            assertEquals(withInfinite, formats(group.copy(node = mask.copy(passThrough = true))))
            assertEquals(withInfinite, formats(group.copy(node = mask.copy(alpha = LayerAlpha.Clip))))
        }
        assertEquals(flat, doc.copy(layers = listOf(group)).gearExportFormats().map { it.extension })
        for (extra in listOf(
            layer.copy(node = LayerNode(LayerKind.Clone, argument = 0)),
            layer.copy(blend = LayerMode.Glow), layer.copy(colorLabel = 7),
            layer.copy(node = LayerNode(maskEnabled = true, maskLocked = true)),
            layer.copy(node = LayerNode(maskEnabled = true, maskName = "Edge")),
        )) {
            val document = doc.copy(layers = listOf(layer, extra.copy(id = 5L)))
            val formats = if (extra.node.kind == LayerKind.Clone) withKra - "revp" else withKra
            assertEquals(formats, document.gearExportFormats().map { it.extension })
        }
        for (enabled in listOf(false, true)) {
            val masked = layer.copy(node = LayerNode(maskEnabled = enabled), colorLabel = 3)
            assertEquals(all, doc.copy(layers = listOf(masked)).gearExportFormats().map { it.extension })
            val black = masked.copy(node = masked.node.copy(maskDefaultBlack = true))
            assertEquals(all - "kra", doc.copy(layers = listOf(black)).gearExportFormats().map { it.extension })
        }
        val filter = LayerNode(LayerKind.Adjustment, argument = LayerAdjustment.Invert.encode())
        for (extra in listOf(
            layer.copy(isReference = true), layer.copy(node = filter), layer.copy(node = LayerNode(LayerKind.Fill)),
            layer.copy(node = LayerNode(maskEnabled = true, maskOpacity = 137)),
            layer.copy(node = LayerNode(alpha = LayerAlpha.Clip)),
        )) {
            val unsupported = doc.copy(layers = listOf(layer, extra.copy(id = 5L)))
            val expected = if (extra.isReference) flat else withInfinite
            assertEquals(expected, unsupported.gearExportFormats().map { it.extension })
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun verifyPressureKeypad(
        scene: ImageComposeScene,
        state: StudioState,
        render: () -> Unit,
        find: (String) -> SemanticsNode,
        click: (String) -> Unit,
    ) {
        fun type(keys: List<Key>) {
            for (key in keys) {
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            }
            render()
        }
        state.speedPressure = true
        state.speedPressureInfluence = .6725f
        render()
        click("67%")
        find("67.25")
        type(listOf(Key.Five, Key.Escape))
        assertEquals(.6725f, state.speedPressureInfluence)
        assertTrue(state.workspaceMenuOpen)

        click("67%")
        type(listOf(Key.Four, Key.Period, Key.Nine, Key.Nine, Key.Enter))
        find("4.99")
        assertEquals(.6725f, state.speedPressureInfluence)
        type(listOf(Key.C, Key.One, Key.Zero, Key.One, Key.Enter))
        find("101")
        assertEquals(.6725f, state.speedPressureInfluence)
        type(listOf(Key.C, Key.Five, Key.Enter))
        assertEquals(.05f, state.speedPressureInfluence)
        click("5%")
        type(listOf(Key.One, Key.Zero, Key.Zero, Key.Enter))
        assertEquals(1f, state.speedPressureInfluence)
        click("100%")
        type(listOf(Key.Three, Key.Seven, Key.Period, Key.Nine, Key.Five, Key.Six, Key.Enter))
        assertEquals(.3795f, state.speedPressureInfluence)
        assertTrue(state.workspaceMenuOpen)

        // The speed slider scales [0, 1] to [5%, 100%]. The keypad keeps the fraction behind the integer label.
        val readout = find("37%")
        val slider = generateSequence(readout) { it.parent }.firstNotNullOf { parent ->
            parent.children.firstOrNull { SemanticsActions.SetProgress in it.config }
        }
        val progress = slider.config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals((.3795f - .05f) / .95f, progress.current, .00001f)
        assertTrue(assertNotNull(slider.config[SemanticsActions.SetProgress].action)(.5f))
        render()
        assertEquals(.525f, state.speedPressureInfluence, .00001f)
        click("52%")
        find("52.5")
        type(listOf(Key.Escape))
        state.speedPressure = false
        render()
        assertEquals(.525f, state.speedPressureInfluence, .00001f)
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun allLayoutsOpenTheThreeTabsAndRetainTheNestedMenu() {
        for (mode in WorkspaceMode.entries) {
            val state = StudioState().apply {
                document = doc
                updatePigmentMixing = { pigmentMixing = it }
                appearance.speed = UiAnimationSpeed.OFF
                applyStyle(StudioLayoutStyle(mode))
            }
            val edits = mutableListOf<LayerEdit>()
            val commands = mutableListOf<Command>()
            val flips = mutableListOf<Boolean>()
            val exports = mutableListOf<String>()
            val settings = mutableListOf<SettingsSubPage>()
            val memory = mutableStateOf(false)
            val hasHistory = mutableStateOf(true)
            var clears = 0
            var releases = 0
            val host = StudioGearHost(
                { done -> done(GearInfo(RasterMetadata(227, 2, 18, 123), "2026/04/01", "10 / 15 MiB")) },
                edits::add, exports::add, settings::add, { memory.value = true }, flips::add,
            )
            val height = if (mode == WorkspaceMode.FLOATING) 420 else 700
            val scene = ImageComposeScene(780, height, coroutineContext = Dispatchers.Unconfined) {
                StudioTheme(state, painting = true) {
                    CompositionLocalProvider(LocalStudioGear provides host) {
                        WorkspaceMenu(state, commands::add, "Canvas", ColorPainter(Color.Blue))
                        if (memory.value) {
                            val font = if (mode == WorkspaceMode.FLOATING) 1.6f else 1f
                            CompositionLocalProvider(LocalDensity provides Density(1f, font)) {
                                StudioMemoryDialog(
                                    "10 / 15 MiB", if (hasHistory.value) 11 else 0, 0, hasHistory.value,
                                    onDismiss = { memory.value = false },
                                    onClear = { clears++; hasHistory.value = false },
                                    onReleaseCache = { done -> releases++; done("8 / 15 MiB") },
                                )
                            }
                        }
                    }
                }
            }
            var frame = 0L
            fun render() {
                repeat(5) {
                    Snapshot.sendApplyNotifications()
                    scene.render(frame++ * 40_000_000L).close()
                }
            }
            fun find(label: String, descriptionOnly: Boolean = false, radio: Boolean = false): SemanticsNode {
                fun visit(node: SemanticsNode): SemanticsNode? {
                    val config = node.config
                    val textMatches = config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                    if ((!descriptionOnly && textMatches) ||
                        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                    ) {
                        if (!radio || generateSequence(node) { it.parent }.any {
                                it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton
                            }
                        ) return node
                    }
                    return node.children.firstNotNullOfOrNull(::visit)
                }
                return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }, label)
            }
            fun settingsList(): SemanticsConfiguration {
                val title = runBlocking { getString(Res.string.settings_view_display) }
                return generateSequence(find(title)) { it.parent }.map { it.config }
                    .first { SemanticsProperties.VerticalScrollAxisRange in it }
            }
            fun scrollForDetails(): Float {
                if (mode != WorkspaceMode.FLOATING) return 0f
                val action = settingsList()[SemanticsActions.ScrollBy].action
                assertTrue(assertNotNull(action)(0f, 105f))
                repeat(5) { render() }
                return settingsList()[SemanticsProperties.VerticalScrollAxisRange].value().also {
                    assertTrue(it > 0f)
                }
            }
            fun revealGesture(id: StringResource) {
                val text = runBlocking { getString(id) }
                val label = find(text)
                val scroll = generateSequence(label) { it.parent }.first { SemanticsActions.ScrollBy in it.config }
                val delta = label.positionInRoot.y + label.size.height / 2f - scroll.boundsInRoot.center.y
                assertTrue(scroll.config[SemanticsActions.ScrollBy].action?.invoke(0f, delta) == true)
                repeat(4) { render() }
                assertTrue(find(text).boundsInRoot.height > 0f, text)
            }
            fun adjust(title: StringResource, amount: Float) {
                val label = runBlocking { getString(title) }
                fun visit(node: SemanticsNode): SemanticsNode? {
                    if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true &&
                        SemanticsActions.SetProgress in node.config
                    ) return node
                    return node.children.firstNotNullOfOrNull(::visit)
                }
                val slider = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) })
                assertTrue(assertNotNull(slider.config[SemanticsActions.SetProgress].action)(amount))
                render()
            }
            fun clickText(label: String, descriptionOnly: Boolean = false, radio: Boolean = false) {
                val action = generateSequence(find(label, descriptionOnly, radio)) { it.parent }
                    .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                assertTrue(assertNotNull(action, label)(), label)
                render()
            }
            fun click(id: StringResource) = clickText(runBlocking { getString(id) })
            try {
                val initial = state.style
                state.guidePanelOpen = true
                if (!state.studio) {
                    state.applyStyle(initial.copy(panelPinning = true))
                    state.showPanel(DockItem.LAYERS)
                    state.togglePanelPin(DockItem.LAYERS)
                    state.showPanel(DockItem.BRUSH)
                }
                render()
                click(Res.string.layout_menu)
                assertTrue(state.workspaceMenuOpen)
                assertEquals(mode == WorkspaceMode.STUDIO, state.guidePanelOpen)
                if (!state.studio) {
                    assertNull(state.overlay)
                    assertEquals(listOf(DockItem.LAYERS), state.pinnedPanels)
                    state.applyStyle(initial)
                }
                state.guidePanelOpen = false
                find("640 × 480 (227 PPI)")
                click(Res.string.gear_jvm_heap)
                find("11")
                find(runBlocking { getString(Res.string.canvas_memory_release_hint) })
                click(Res.string.canvas_memory_btn_release)
                assertEquals(1, releases)
                assertEquals(0, clears)
                find("8 / 15 MiB")
                find("11")
                click(Res.string.canvas_memory_btn_clear_history)
                click(Res.string.common_cancel)
                assertEquals(0, clears)
                click(Res.string.canvas_memory_btn_clear_history)
                click(Res.string.canvas_memory_btn_clear_history)
                assertEquals(1, clears)
                val clearLabel = runBlocking { getString(Res.string.canvas_memory_btn_clear_history) }
                if (mode == WorkspaceMode.FLOATING) {
                    val release = runBlocking { getString(Res.string.canvas_memory_btn_release) }
                    assertTrue(find(clearLabel).boundsInRoot.bottom <= find(release).boundsInRoot.top)
                }
                val button = generateSequence(find(clearLabel)) { it.parent }
                assertTrue(button.any { SemanticsProperties.Disabled in it.config })
                click(Res.string.canvas_memory_btn_release)
                assertEquals(2, releases)
                click(Res.string.common_close)
                click(Res.string.layout_menu)
                state.viewport.locked = true
                render()
                for ((title, command) in listOf(
                    Res.string.canvas_action_flip_h to Command.Mirror,
                    Res.string.canvas_action_flip_v to Command.FlipVertical,
                )) {
                    click(title)
                    assertEquals(command, commands.single())
                    commands.clear()
                    click(Res.string.layout_menu)
                    val label = runBlocking { getString(title) }
                    val hold = generateSequence(find(label)) { it.parent }
                        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnLongClick)?.action }
                    assertTrue(assertNotNull(hold, label)())
                    render()
                    assertEquals(command == Command.Mirror, flips.single())
                    assertTrue(commands.isEmpty())
                    flips.clear()
                    click(Res.string.layout_menu)
                }
                assertTrue(state.viewport.locked)
                state.viewport.locked = false
                val locked = layer.copy(id = 5L, locked = true, node = LayerNode(LayerKind.Group))
                state.document = doc.copy(layers = listOf(layer.copy(node = LayerNode(depth = 1)), locked))
                render()
                click(Res.string.canvas_action_stamp)
                val stamped = edits.single() as LayerEdit.Node
                assertEquals(NodeAction.StampVisible, stamped.action)
                assertEquals(0, stamped.index)
                state.document = doc
                render()
                click(Res.string.layout_menu)
                click(Res.string.canvas_action_filters)
                assertEquals(Command.Filters, commands.single())
                commands.clear()
                click(Res.string.layout_menu)
                click(Res.string.settings_auto_save_history)
                assertEquals(Command.Recovery, commands.single())
                commands.clear()
                for (format in listOf("JPEG", "WEBP", "KRA", "TIFF", "REVP")) {
                    click(Res.string.layout_menu)
                    click(Res.string.panel_tab_export)
                    clickText(format)
                    clickText(runBlocking { getString(Res.string.export_to_file_format, format) })
                }
                assertEquals(listOf("jpg", "webp", "kra", "tiff", "revp"), exports)
                click(Res.string.layout_menu)
                click(Res.string.panel_tab_settings)
                val pen = runBlocking { getString(Res.string.settings_pen_mode) }
                val speed = runBlocking { getString(Res.string.setting_speed_simulated_pressure_title) }
                assertTrue(find(pen).positionInRoot.y < find(speed).positionInRoot.y)
                assertFalse(state.penOnlyMode)
                clickText(pen, descriptionOnly = true)
                assertTrue(state.penOnlyMode)
                assertFalse(state.speedPressure)
                assertTrue(state.workspaceMenuOpen)
                verifyPressureKeypad(scene, state, ::render, { find(it) }, { clickText(it) })
                val beforeView = scrollForDetails()
                click(Res.string.pigment_mixing)
                assertTrue(state.pigmentMixing)
                click(Res.string.pigment_mixing)
                assertFalse(state.pigmentMixing)
                click(Res.string.settings_view_display)
                assertTrue(settings.isEmpty())
                assertEquals(0, state.quickSliderMode)
                click(Res.string.settings_quick_slider_flow)
                assertEquals(1, state.quickSliderMode)
                val pinTitle = runBlocking { getString(Res.string.settings_panel_pinning_title) }
                assertFalse(state.style.panelPinning)
                clickText(pinTitle, descriptionOnly = true)
                assertTrue(state.style.panelPinning)
                if (!state.studio) {
                    state.showPanel(DockItem.LAYERS)
                    state.togglePanelPin(DockItem.LAYERS)
                    assertEquals(listOf(DockItem.LAYERS), state.pinnedPanels)
                }
                assertTrue(state.appearance.pixelGridEnabled)
                assertFalse(state.appearance.magnificationInterpolation)
                click(Res.string.settings_magnification_interpolation)
                click(Res.string.settings_pixel_grid)
                click(Res.string.layout_quick_slider_style_pill_fill)
                assertTrue(state.appearance.autoHidePanelsOnStroke)
                click(Res.string.auto_hide_panels_on_stroke_title)
                assertFalse(state.appearance.autoHidePanelsOnStroke)
                click(Res.string.settings_layer_header_inherit_alpha_title)
                click(Res.string.settings_undo_toast)
                click(Res.string.settings_undo_scrub_bar_title)
                assertFalse(state.layerFlash.enabled)
                click(Res.string.settings_layer_flash)
                assertTrue(state.layerFlash.enabled)
                assertTrue(state.brushSizeScalesWithCanvas)
                state.restoreBrushDiameter(420f)
                assertEquals(320f, state.diameter)
                click(Res.string.settings_brush_size_scales_with_canvas_title)
                assertFalse(state.brushSizeScalesWithCanvas)
                assertEquals(420f, state.diameter)
                assertTrue(state.appearance.magnificationInterpolation)
                assertFalse(state.appearance.pixelGridEnabled)
                assertEquals(QuickSliderStyle.PILL_FILL, state.appearance.panels.sliderStyle)
                assertTrue(state.layerHeaderInheritAlpha)
                assertFalse(state.history.toastEnabled)
                assertFalse(state.history.barEnabled)
                click(Res.string.common_back)
                assertEquals(beforeView, settingsList()[SemanticsProperties.VerticalScrollAxisRange].value())
                click(Res.string.settings_view_display)
                assertEquals(1, state.quickSliderMode)
                click(Res.string.settings_quick_slider_opacity)
                assertEquals(0, state.quickSliderMode)
                assertTrue(state.style.panelPinning)
                clickText(pinTitle, descriptionOnly = true)
                assertFalse(state.style.panelPinning)
                assertTrue(state.pinnedPanels.isEmpty())
                click(Res.string.settings_pixel_grid)
                assertTrue(state.appearance.pixelGridEnabled)
                assertTrue(state.appearance.magnificationInterpolation)
                click(Res.string.settings_layout)
                assertEquals(SettingsSubPage.LAYOUT, settings.single())
                settings.clear()
                click(Res.string.layout_menu)
                click(Res.string.panel_tab_settings)
                val beforeColor = scrollForDetails()
                click(Res.string.settings_color_title)
                val switch = runBlocking { getString(Res.string.settings_eyedropper_long_press_title) }
                assertTrue(state.sampling.longPressEnabled)
                assertEquals(3, state.sampling.sensitivity)
                clickText(runBlocking { getString(Res.string.settings_eyedropper_level_suffix, 5) })
                assertEquals(5, state.sampling.sensitivity)
                clickText(switch, descriptionOnly = true)
                assertFalse(state.sampling.longPressEnabled)
                clickText(switch, descriptionOnly = true)
                assertTrue(state.sampling.longPressEnabled)
                find(runBlocking {
                    getString(
                        Res.string.settings_eyedropper_level_summary,
                        5, getString(Res.string.settings_eyedropper_speed_highest), "240ms",
                    )
                })
                click(Res.string.settings_eyedropper_style_classic)
                click(Res.string.settings_eyedropper_offset_top_left)
                assertTrue(state.appearance.colorWheelCompareEnabled)
                click(Res.string.settings_color_wheel_compare_title)
                assertFalse(state.appearance.colorWheelCompareEnabled)
                assertEquals(EyedropperLoupeStyle.CLASSIC, state.sampling.loupe)
                assertEquals(EyedropperOffsetDirection.TOP_LEFT, state.sampling.offset)
                click(Res.string.common_back)
                assertEquals(beforeColor, settingsList()[SemanticsProperties.VerticalScrollAxisRange].value())
                click(Res.string.settings_gestures)
                if (mode == WorkspaceMode.FLOATING) {
                    // The editor opens over a focusable gear popup and must leave its subpage open.
                    val original = listOf<CanvasEditAction>(CanvasEditAction.Clipboard.COPY)
                    state.canvasMenu.save(original)
                    revealGesture(Res.string.canvas_edit_customize)
                    click(Res.string.canvas_edit_customize)
                    click(Res.string.quick_action_reset_default)
                    click(Res.string.cancel)
                    assertEquals(original, state.canvasMenu.actions)
                    click(Res.string.canvas_edit_customize)
                    click(Res.string.quick_action_reset_default)
                    click(Res.string.canvas_edit_save)
                    assertEquals(CanvasEditAction.defaults, state.canvasMenu.actions)
                    assertTrue(state.workspaceMenuOpen)
                }
                val pan = Res.string.settings_pen_mode_single_finger_pan_title
                revealGesture(pan)
                assertTrue(state.penModeSingleFingerPanEnabled)
                clickText(runBlocking { getString(pan) }, descriptionOnly = true)
                assertFalse(state.penModeSingleFingerPanEnabled)
                assertTrue(state.penOnlyMode)
                revealGesture(Res.string.settings_back_key_open_settings)
                click(Res.string.settings_back_key_open_settings)
                assertEquals(BackKeyAction.OPEN_SETTINGS, state.backKeyAction)
                // The page's back arrow and this option both say "Back".
                clickText(runBlocking { getString(Res.string.settings_back_key_exit) }, radio = true)
                assertEquals(BackKeyAction.EXIT, state.backKeyAction)
                click(Res.string.settings_back_key_none)
                assertEquals(BackKeyAction.NONE, state.backKeyAction)
                revealGesture(Res.string.settings_wheel_sensitivity)
                adjust(Res.string.settings_wheel_sensitivity, 67f)
                adjust(Res.string.settings_canvas_rotation_snap, 0f)
                click(Res.string.settings_canvas_rotation)
                assertEquals(CanvasGestureOptions(67, false, 0f), state.appearance.gestures)
                click(Res.string.common_back)
                click(Res.string.settings_view_display)
                click(Res.string.settings_canvas_rotation)
                adjust(Res.string.settings_canvas_rotation_snap, 12f)
                assertEquals(CanvasGestureOptions(67, true, 12f), state.appearance.gestures)
                click(Res.string.common_back)
                click(Res.string.settings_gestures)
                revealGesture(Res.string.gesture_reset_defaults)
                click(Res.string.gesture_reset_defaults)
                assertEquals(CanvasGestureOptions(), state.appearance.gestures)
                assertTrue(state.penOnlyMode)
                assertFalse(state.penModeSingleFingerPanEnabled)
                click(Res.string.common_back)
                click(Res.string.settings_stylus)
                assertEquals(listOf(SettingsSubPage.STYLUS), settings)
                state.backKeyAction = BackKeyAction.OPEN_SETTINGS
                state.tool = StudioTool.Brush
                assertTrue(studioKey(state, KeyEvent(Key.Escape, KeyEventType.KeyDown), false, {}, commands::add))
                studioKey(state, KeyEvent(Key.Escape, KeyEventType.KeyUp), false, {}, commands::add)
                render()
                assertTrue(state.workspaceMenuOpen)
                click(Res.string.plugin_more_actions)
                assertTrue(state.workspaceMenuOpen)
                click(Res.string.file_menu)
                click(Command.Properties.title)
                assertFalse(state.workspaceMenuOpen)
                assertEquals(listOf(Command.Properties), commands)
                click(Res.string.layout_menu)
                click(Res.string.panel_tab_settings)
                click(Res.string.settings_replay_onboarding)
                assertEquals(0, state.onboarding.step)
                assertFalse(state.studio)
                state.onboarding.finish()
                assertEquals(mode == WorkspaceMode.STUDIO, state.studio)
            } finally {
                scene.close()
            }
        }
    }
}
