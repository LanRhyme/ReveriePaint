// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTextButton
import kotlin.math.roundToInt

internal fun StudioPreset?.editorTabs(stamp: StampPreset? = null) = buildList {
    add(StudioTab.GENERAL)
    add(StudioTab.TIP)
    add(StudioTab.STROKE)
    val config = this@editorTabs?.dynamics
    if (config == null && stamp == null) return@buildList
    add(StudioTab.DYNAMICS) // Input pressure is filtered even when the paintop exposes no editable curves.
    if (config == null) {
        if (stamp?.curveBrush == null) add(StudioTab.COLOR)
        return@buildList
    }
    val hasColor = config.smudgeActive || config[PresetField.ColorSource] != null
    if (hasColor || colorDynamicsKeys.any { it in config.options }) {
        add(StudioTab.COLOR)
    }
    if (config[PresetField.Texture] != null) add(StudioTab.TEXTURE)
    if (config.masking != null) add(StudioTab.MASKING)
    add(StudioTab.PRESET)
}

/** Hosts can present the same editor as a page while embedded consumers retain back navigation. */
val LocalBrushWorkbench = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Non-brush tools still edit the regular brush. Only a dedicated tool owns a separate workbench. */
internal val StudioState.brushEditorTool: StudioTool
    get() = if (eraserActive || smudgeActive) tool else StudioTool.Brush

@Composable
fun StudioBrushPanel(state: StudioState) {
    val launch = LocalBrushWorkbench.current
    val tool = state.brushEditorTool
    val raster = state.presets.raster.available
    val hasLibrary = state.presets.names.isNotEmpty() && (!raster || tool == StudioTool.Brush)
    var editing by remember(hasLibrary, tool) { mutableStateOf(false) }
    val preset = state.activePreset
    val details = preset?.let { tool to it.filename }
    val openStudio = launch ?: { editing = true }
    when {
        !hasLibrary -> Column(Modifier.fillMaxSize()) {
            if (launch != null) {
                RevoTextButton(launch, Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.brush_studio_workbench))
                }
            }
            StudioBrushEditor(state)
        }
        editing -> StudioBrushWorkbench(state, onBack = { editing = false })
        preset != null && state.presets.detailPreset == details -> {
            StudioBrushProperties(state, preset, { state.presets.detailPreset = null }, openStudio)
        }
        else -> StudioPresetBrowser(state, openStudio) {
            if (raster) openStudio() else state.presets.detailPreset = details
        }
    }
}

@Composable
fun StudioBrushWorkbench(
    state: StudioState, onBack: () -> Unit,
    scratchpad: (@Composable (Boolean, Modifier) -> Unit)? = null,
    scratchpadVisible: Boolean = true,
    toggleScratchpad: (() -> Unit)? = null,
    registerBack: ((() -> Unit)?) -> Unit = {},
) {
    val overlays = remember { mutableListOf<() -> Unit>() }
    val back by rememberUpdatedState(onBack)
    val bind by rememberUpdatedState(registerBack)
    DisposableEffect(Unit) {
        bind { (overlays.lastOrNull() ?: back).invoke() }
        onDispose { bind(null) }
    }
    CompositionLocalProvider(LocalPageDismiss provides overlays) {
        BrushWorkbenchContent(state, onBack, scratchpad, scratchpadVisible, toggleScratchpad)
    }
}

@Composable
private fun BrushWorkbenchContent(
    state: StudioState, onBack: () -> Unit,
    scratchpad: (@Composable (Boolean, Modifier) -> Unit)?,
    scratchpadVisible: Boolean,
    toggleScratchpad: (() -> Unit)?,
) {
    val tool = state.brushEditorTool
    val stamp = if (tool == StudioTool.Brush) state.stamps.current else null
    val tip = if (tool == StudioTool.Brush) state.tip else null
    val initial = remember(tool, state.activePreset?.filename, tip, stamp?.id) {
        BrushWorkbenchSnapshot(state)
    }
    var revert by remember(initial) { mutableStateOf(false) }
    if (revert) {
        PaintingBrushRevertDialog(false, dismiss = { revert = false }) {
            initial.revert(state)
            revert = false
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(RevoTheme.colors.bg)) {
        val wide = maxWidth >= 600.dp
        Column(Modifier.fillMaxSize()) {
            PaintingBrushHeading(
                title = stringResource(Res.string.brush_studio_workbench),
                name = stamp?.name
                    ?: state.activePreset?.let { state.presets.catalog.displayName(it.filename) }
                    ?: stringResource(
                        if (tool == StudioTool.Brush) Res.string.brush_studio_custom_brush else tool.title,
                    ),
                back = stringResource(Res.string.preset_library),
                onBack = onBack,
            ) {
                PaintingBrushRevertButton(initial.changed(state)) { revert = true }
                if (!wide && scratchpad != null && toggleScratchpad != null) {
                    PaintingScratchpadToggle(scratchpadVisible, toggleScratchpad)
                }
                key(tool) { StudioBrushWorkbenchActions(state) }
            }
            StudioBrushEditor(state, scratchpad)
        }
    }
}

@Composable
private fun StudioBrushEditor(
    state: StudioState, scratchpad: (@Composable (Boolean, Modifier) -> Unit)? = null,
) {
    val preset = state.activePreset
    val raster = state.canEditRasterSurface
    val builtinSmudge = state.smudgeActive && preset == null
    val tool = state.brushEditorTool
    val stamp = state.stamps.current?.takeIf { tool == StudioTool.Brush && preset == null && it.preset != null }
    val fromLibrary = stamp != null && state.presets.raster.current != null
    val tabs = remember(
        preset?.filename, preset?.dynamics?.options?.keys, preset?.dynamics?.engine, raster, builtinSmudge, stamp != null,
        fromLibrary, stamp?.preset?.curveBrush != null,
    ) {
        if (builtinSmudge) return@remember listOf(StudioTab.GENERAL, StudioTab.STROKE)
        val tabs = preset.editorTabs(stamp?.preset)
        if (!raster) return@remember tabs
        tabs + listOfNotNull(StudioTab.TEXTURE, StudioTab.MASKING, StudioTab.PRESET.takeIf { fromLibrary })
    }
    // Duplicating a preset selects its copy while keeping the current workbench tab.
    var selected by remember(tool) { mutableStateOf(StudioTab.GENERAL) }
    val current = selected.takeIf { it in tabs } ?: StudioTab.GENERAL
    BoxWithConstraints(Modifier.fillMaxSize().background(RevoTheme.colors.bg)) {
        key(tool, preset?.filename, stamp?.id) {
            PaintingBrushEditorLayout(
                tabs, current, { selected = it }, maxWidth >= 600.dp, Modifier.fillMaxSize(),
                scratchpad = scratchpad,
            ) { tab ->
                when (tab) {
                    StudioTab.GENERAL -> {
                        PaintingBrushBasics(
                            state.diameter.toDouble(), state.opacity.toDouble(), state.brushFlow.toDouble(),
                            state.brushLimits.minimum, state.brushMaximum(),
                            { state.diameter = it.toFloat() },
                            { state.opacity = it.toFloat() },
                            { state.brushFlow = it.toFloat() },
                        ) { label, value, min, max, percent, change ->
                            BrushParameter(
                                state, label, value.toFloat(), min.toFloat()..max.toFloat(),
                                if (percent) "%" else " px",
                            ) { change(it.toDouble()) }
                        }
                        if (preset != null) StudioPresetGeneral(state, preset)
                        if (stamp != null) StudioStampGeneral(state, stamp)
                    }
                    StudioTab.TIP -> if (preset != null && preset.dynamics[PresetField.Tip] != null) {
                        PresetDynamicsEditor(state, preset, tab)
                    } else {
                        if (preset != null && preset.spacing > 0f) {
                            TipGeometry(
                                state, 1f, 0, preset.angle, preset.spacing,
                                { state.activePreset = preset.copy(angle = it) },
                                { state.activePreset = preset.copy(spacing = it) },
                            )
                        } else if (stamp?.preset?.sketch != null) {
                            StampSketchSettings(state, stamp, tab)
                        } else if (tool == StudioTool.Brush && state.stamps.current != null) {
                            if (stamp?.preset?.curveBrush == null) StampGeometry(state)
                        } else if (tool == StudioTool.Brush && state.kritaAvailable && preset == null) {
                            KritaGeometry(state)
                        }
                        if (!state.smudgeActive) {
                            BrushChoices(
                                state, showKrita = state.eraserActive || state.stamps.current != null || preset != null,
                            )
                        }
                    }
                    StudioTab.STROKE -> {
                        if (preset != null && preset.spacing > 0f && preset.dynamics[PresetField.StrokeAuto] != null) {
                            PresetDynamicsEditor(state, preset, tab)
                        } else {
                            when {
                                stamp?.preset?.curveBrush != null -> key(stamp.id) {
                                    StampCurveBrushSettings(state, stamp.id, stamp.preset.curveBrush)
                                }
                                stamp?.preset?.sketch != null -> StampSketchSettings(state, stamp, tab)
                                stamp?.preset?.hatching != null -> key(stamp.id) {
                                    StampHatchSettings(state, stamp.id, stamp.preset.hatching)
                                }
                                tool == StudioTool.Brush && preset == null -> StampScatter(state)
                            }
                            StudioGroupCard(stringResource(Res.string.brush_studio_tab_stroke)) {
                                StudioSmoothing(state)
                            }
                        }
                    }
                    else -> when {
                        preset != null -> PresetDynamicsEditor(state, preset, tab)
                        tab == StudioTab.DYNAMICS && stamp != null -> key(stamp.id) { StampDynamics(state, stamp) }
                        tab == StudioTab.COLOR && stamp != null -> key(stamp.id) { StampColorDynamics(state, stamp) }
                        tab == StudioTab.PRESET && fromLibrary -> StudioBrushPresetPage(state) {}
                        raster -> StudioRasterSurface(state, tab)
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetDynamicsEditor(state: StudioState, preset: StudioPreset, tab: StudioTab) {
    val config = preset.dynamics
    val tool = state.brushEditorTool
    fun update(change: (PresetDynamics) -> PresetDynamics) {
        // Asset pickers can finish after changing tools, even when both use the same preset.
        if (state.brushEditorTool != tool) return
        val active = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
        state.activePreset = active.copy(dynamics = change(active.dynamics))
    }
    fun updateOption(option: DynamicOptionConfig) = update { it.editCurve(option) }

    val curve: @Composable (String, String) -> Unit = { key, label ->
        val option = config.options.getValue(key)
        PaintingDynamicCurveEditor(
            config = option,
            title = label,
            sensors = presetSensors,
            onConfigChange = ::updateOption,
        ) { value, change ->
            var input by remember { mutableStateOf(false) }
            val number = (value * 100).roundToInt().toString()
            Text("$number%", modifier = Modifier.clickable { input = true }, color = RevoTheme.colors.accent)
            if (input) {
                NameDialog(
                    state, "$label (5–100%)", number, { input = false },
                    { it.toFloatOrNull()?.let { percent -> percent in 5f..100f } == true },
                ) {
                    change(it.toFloat() / 100f)
                    input = false
                }
            }
        }
    }
    when (tab) {
        StudioTab.DYNAMICS -> {
            val pressure = preset.pressure ?: BrushPressure.Default
            fun changePressure(change: (BrushPressure) -> BrushPressure) {
                val active = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
                val updated = change(active.pressure ?: BrushPressure.Default)
                val initial = state.activeDefaults?.preset?.takeIf { it.filename == preset.filename }
                val inherited = initial?.pressure == null && updated == BrushPressure.Default
                state.activePreset = active.copy(pressure = updated.takeUnless { inherited })
            }
            PaintingBrushPressure(
                BrushValue(pressure.enabled) { value -> changePressure { it.copy(enabled = value) } },
                BrushValue(pressure.curve) { value -> changePressure { it.copy(curve = value) } },
            )
            PaintingBrushDynamics(
                supported = config.options::containsKey,
                followDirection = {
                    config.options["Rotation"]?.let { rotation ->
                        val sensor = BrushSensor.DRAWING_ANGLE.id
                        StudioSwitchItem(
                            stringResource(Res.string.brush_studio_geo_auto_rotate),
                            rotation.enabled && rotation.sensorId == sensor,
                        ) { updateOption(rotation.copy(enabled = it, sensorId = sensor)) }
                    }
                },
                render = curve,
            )
        }
        StudioTab.TIP, StudioTab.STROKE, StudioTab.COLOR, StudioTab.MASKING, StudioTab.TEXTURE, StudioTab.PRESET ->
            StudioBrushSurface(state, config, tab, ::update, curve)
        else -> return
    }
    val defaults = state.activeDefaults?.preset?.takeIf { it.filename == preset.filename }
    val spacing = defaults?.spacing?.takeIf { tab == StudioTab.STROKE && it > 0f && it != preset.spacing }
    val resetPressure = tab == StudioTab.DYNAMICS && preset.pressure != defaults?.pressure
    val imported = defaults?.dynamics?.takeIf { preset.filename in state.presets.importedDefaults }
    val changed = if (imported == null) config.hasEdits(tab) else remember(config, tab, imported) {
        config.resetImportedTab(tab, imported) != config
    }
    if (changed || spacing != null || resetPressure) {
        RevoTextButton({
            if (state.brushEditorTool != tool) return@RevoTextButton
            val current = state.activePreset?.takeIf { it.filename == preset.filename } ?: return@RevoTextButton
            state.activePreset = current.copy(
                dynamics = if (imported == null) current.dynamics.resetTab(tab)
                else current.dynamics.resetImportedTab(tab, imported),
                spacing = spacing ?: current.spacing,
                pressure = if (resetPressure) defaults?.pressure else current.pressure,
            )
        }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.common_reset))
        }
    }
}

/** Keep the factory-relative encoding. Let resetTab classify fields, curves and masking for both versions. */
internal fun PresetDynamics.resetImportedTab(tab: StudioTab, imported: PresetDynamics): PresetDynamics {
    if (this == imported) return this
    var result = resetTab(tab)
    val withoutTab = imported.resetTab(tab)
    if (withoutTab == imported) return result
    for (field in PresetField.entries) {
        val value = imported[field] ?: continue
        if (value != withoutTab[field]) result = result.withField(field, value)
    }
    for ((key, option) in imported.options) {
        if (option != withoutTab.options[key]) result = result.withOption(option)
    }
    imported.masking?.let { if (it != withoutTab.masking) result = result.withMask(it) }
    return result
}

@Composable
internal fun BrushParameter(
    state: StudioState, title: String, value: Float, range: ClosedFloatingPointRange<Float>,
    suffix: String, property: Boolean = false, decimal: Boolean = false,
    enabled: Boolean = true, change: (Float) -> Unit,
) {
    var input by remember { mutableStateOf(false) }
    val scale = if (suffix == "%") 100f else 1f
    fun format(amount: Float) = when {
        decimal -> (amount * scale).toString()
        suffix == " px" -> brushPixelNumber(amount, range.start, if (enabled) range.endInclusive else amount)
        else -> (amount * scale).roundToInt().toString()
    }
    val number = format(value)
    val display = if (decimal) brushParameterValue(value.toDouble() * scale, "") + suffix else number + suffix
    PaintingBrushParameter(
        title, value.toDouble(), range.start.toDouble(), range.endInclusive.toDouble(), display,
        { input = true }, { change(it.toFloat()) }, enabled = enabled,
        valuePillBg = if (property) RevoTheme.colors.panel else RevoTheme.colors.panelHi,
        labelFontSize = if (property) 12.sp else 13.sp,
    )
    if (input && enabled) {
        val low = format(range.start)
        val high = format(range.endInclusive)
        NameDialog(
            state, "$title ($low–$high$suffix)", number, { input = false },
            { text -> text.toFloatOrNull()?.let { it / scale in range } == true },
        ) {
            change(it.toFloat() / scale)
            input = false
        }
    }
}

@Composable
private fun KritaGeometry(state: StudioState) {
    val tip = state.autoTip
    if (state.tip != BrushTip.Krita) {
        RevoButton(
            { state.chooseQuickBrush(BrushTip.Krita) }, modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(Res.string.tip_krita)) }
        return
    }
    StudioGroupCard(stringResource(Res.string.tip_krita)) {
        RevoSegmentedBar(
            KritaShape.entries.map { stringResource(it.title) }, tip.shape.ordinal,
            { state.autoTip = tip.copy(shape = KritaShape.entries[it]) }, Modifier.fillMaxWidth(),
        )
        BrushParameter(state, stringResource(Res.string.tip_hardness), tip.hardness, .01f..1f, "%") {
            state.autoTip = tip.copy(hardness = it)
        }
        BrushParameter(state, stringResource(Res.string.tip_ratio), tip.ratio, .08f..1f, "%") {
            state.autoTip = tip.copy(ratio = it)
        }
    }
    TipGeometry(
        state, tip.ratio, tip.shape.code, tip.angle, tip.spacing,
        { state.autoTip = tip.copy(angle = it) }, { state.autoTip = tip.copy(spacing = it) },
    )
}

@Composable
private fun StampScatter(state: StudioState) {
    val library = state.stamps
    val stamp = library.current ?: return
    // A shortcut can switch tips while the numeric editor is open.
    key(stamp.id) {
        StudioGroupCard(stringResource(Res.string.brush_studio_dynamics_spacing_scatter)) {
            PaintingBrushScatter(
                BrushValue(stamp.scatter.toDouble()) { library.setScatter(it.toFloat()) },
                BrushValue(stamp.scatterBothAxes) { library.setScatterBothAxes(it) },
                state.surfaceSlider(),
            )
            val variation = stamp.preset?.variation
            if (variation != null) {
                BrushParameter(
                    state, stringResource(Res.string.stamps_scatter_count), variation.scatterCount.toFloat(), 1f..16f, "",
                ) { count ->
                    library.editPreset(stamp.id) {
                        it.copy(variation = it.variation.copy(scatterCount = count.roundToInt()))
                    }
                }
                StudioSwitchItem(stringResource(Res.string.stamps_scatter_pressure), variation.scatterPressure) { enabled ->
                    library.editPreset(stamp.id) { tip ->
                        val channel = StampChannel.Scatter
                        tip.withPressureCurve(channel, tip.pressureOption(channel).copy(enabled = enabled))
                    }
                }
            }
            if (stamp.scatter != 0f || !stamp.scatterBothAxes || (variation?.scatterCount ?: 1) > 1 ||
                variation?.scatterPressure == true || stamp.preset?.curves?.containsKey(StampChannel.Scatter) == true
            ) {
                RevoTextButton({ library.resetScatter() }, Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.common_reset))
                }
            }
        }
    }
}

@Composable
private fun StampGeometry(state: StudioState) {
    val stamp = state.stamps.current ?: return
    val ratio = stamp.height.toFloat() / stamp.width
    key(stamp.id) {
        TipGeometry(state, ratio, 1, stamp.angle, stamp.spacing,
            { state.stamps.setAngle(it) }, { state.stamps.setSpacing(it) })
    }
}

@Composable
private fun TipGeometry(
    state: StudioState, ratio: Float, shape: Int, angle: Float, spacing: Float,
    changeAngle: (Float) -> Unit, changeSpacing: (Float) -> Unit,
) {
    PaintingBrushGeometry(
        angle, ratio, shape, { changeAngle(if (it > 180f) it - 360f else it) },
    ) {
        BrushParameter(
            state, stringResource(Res.string.tip_angle_editor), angle, StudioStamps.ANGLE, "°",
            change = changeAngle,
        )
        BrushParameter(
            state, stringResource(Res.string.tip_spacing_editor), spacing, StudioStamps.SPACING, "%",
            change = changeSpacing,
        )
    }
}
