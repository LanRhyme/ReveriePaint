// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.dialog

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.DeviceUtils
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.keepWorkspaceSetup
import com.reverie.paint.model.AppScaleConfig
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.HomeShaderPerfPolicy
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.TopBarActions
import com.reverie.paint.model.WorkspaceSetupStage
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.painting.FloatingLayoutConfigDialog
import com.reverie.paint.ui.theme.PaintCornerShape
import kotlin.math.roundToInt
import top.reverienook.revo.ui.*

private val floatingDraftSaver = listSaver<FloatingUiConfig, Any>(
    save = {
        listOf(
            it.enabled, it.topBarPosition.edge, it.topBarPosition.alignment,
            it.toolRailPosition.edge, it.toolRailPosition.alignment,
            it.sliderRailPosition.edge, it.sliderRailPosition.alignment,
            it.marginDp, it.scale, it.topBarActionIds.joinToString(","), it.panelOrder.joinToString(","),
        )
    },
    restore = {
        FloatingUiConfig(
            enabled = it[0] as Boolean,
            topBarPosition = PanelPosition(it[1] as PanelEdge, it[2] as PanelAlignment),
            toolRailPosition = PanelPosition(it[3] as PanelEdge, it[4] as PanelAlignment),
            sliderRailPosition = PanelPosition(it[5] as PanelEdge, it[6] as PanelAlignment),
            marginDp = it[7] as Int, scale = it[8] as Float,
            topBarActionIds = TopBarActions.restore(it[9] as String),
            panelOrder = (it[10] as String).split(","),
        )
    },
)

/** Keep the entire first-run draft local until the user confirms, including across configuration changes. */
@Composable
fun WorkspaceSetupDialog(
    vm: PaintViewModel,
    onComplete: (Boolean, Boolean, Float, Float, WorkspaceMode, FloatingUiConfig) -> Unit,
) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    val upgrade = vm.workspaceSetupStage == WorkspaceSetupStage.UPGRADE
    var layout by rememberSaveable { mutableStateOf(vm.workspaceMode) }
    var floating by rememberSaveable(stateSaver = floatingDraftSaver) { mutableStateOf(vm.floatingUiConfig) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var home by rememberSaveable { mutableStateOf(vm.studioHomeVisible) }
    var shader by rememberSaveable {
        mutableStateOf(vm.homeShaderEnabled && (upgrade || vm.homeShaderPrecheckRecommended))
    }
    var userTouchedShader by rememberSaveable { mutableStateOf(false) }
    var perfSuggestedOff by rememberSaveable { mutableStateOf(!upgrade && !vm.homeShaderPrecheckRecommended) }
    var ui by rememberSaveable { mutableFloatStateOf(vm.appUiScale) }
    var font by rememberSaveable { mutableFloatStateOf(vm.appFontScale) }

    val expectedFrameMs = remember(context) { 1000f / DeviceUtils.displayRefreshRateHz(context) }
    LaunchedEffect(upgrade, vm.homeShaderPrecheckRecommended) {
        // Upgrades must not reinterpret the user's saved shader choice based on startup frames.
        if (upgrade) return@LaunchedEffect
        if (vm.homeShaderPrecheckRecommended) {
            var last = withFrameNanos { it }
            val samples = ArrayList<Float>(14)
            repeat(14) {
                val now = withFrameNanos { it }
                samples.add((now - last) / 1_000_000f)
                last = now
            }
            if (HomeShaderPerfPolicy.evaluatePrecheckSamples(samples, expectedFrameMs)) return@LaunchedEffect
        }
        perfSuggestedOff = true
        if (!userTouchedShader) shader = false
    }

    val scroll = rememberScrollState()
    PaintInputDialog(onDismissRequest = {}, maxWidth = 812.dp, containerColor = colors.panel, dismissible = false) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 600.dp && maxWidth.value / LocalDensity.current.fontScale >= 490f
            val showHeading = !wide || maxHeight >= 360.dp
            Column {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false)
                        .verticalFeatherEdge(scroll).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Leave the three choices visible together in a short landscape window.
                    if (showHeading) SetupHeading(upgrade)
                    val adjust: @Composable (Dp) -> Unit = { gap ->
                        AnimatedVisibility(
                            visible = layout == WorkspaceMode.FLOATING,
                            enter = RevoTheme.motion.expandEnter(),
                            exit = RevoTheme.motion.collapseExit(),
                        ) {
                            RevoSettingNavigation(
                                title = stringResource(R.string.panel_dock_dialog_title),
                                onClick = { if (layout == WorkspaceMode.FLOATING) editing = true },
                                modifier = Modifier.padding(top = gap).clip(PaintCornerShape(RevoTheme.corners.card))
                                    .background(colors.panelHi),
                            )
                        }
                    }
                    // 把入口和它前面的间距一起收起，避免最后一帧少一整段间距。
                    Column {
                        LayoutChoices(wide, layout, floating, vm.leftHandMode) { layout = it }
                        if (!wide) adjust(16.dp)
                    }
                    if (!wide) {
                        SetupHint(showGuide = !upgrade && layout == WorkspaceMode.STUDIO)
                    }
                    val startup: @Composable () -> Unit = {
                        StartupOptions(
                            home, { home = it }, shader, perfSuggestedOff,
                            onShader = {
                                userTouchedShader = true
                                shader = it
                            },
                        )
                    }
                    val display: @Composable () -> Unit = {
                        DisplayOptions(vm, ui, font, { ui = it }, { font = it })
                    }
                    val group = Modifier.fillMaxWidth().padding(top = 6.dp)
                    if (wide) {
                        Row(group, horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                            Column(Modifier.weight(1f)) {
                                startup()
                                adjust(18.dp)
                            }
                            Box(Modifier.weight(1f)) { display() }
                        }
                    } else {
                        Column(group, verticalArrangement = Arrangement.spacedBy(22.dp)) {
                            startup()
                            display()
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (wide) SetupHint(!upgrade && layout == WorkspaceMode.STUDIO, Modifier.weight(1f))
                    val action = if (wide) Modifier.widthIn(min = 144.dp) else Modifier.weight(1f)
                    if (upgrade) {
                        RevoButton(onClick = vm::keepWorkspaceSetup, modifier = action, primary = false) {
                            Text(stringResource(R.string.workspace_setup_keep))
                        }
                    }
                    RevoButton(
                        onClick = { onComplete(home, shader, ui, font, layout, floating) },
                        primary = true,
                        modifier = action,
                    ) {
                        val label = if (upgrade) R.string.workspace_setup_apply else R.string.workspace_setup_confirm
                        Text(stringResource(label), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    if (editing) {
        FloatingLayoutConfigDialog(
            vm = vm,
            initial = floating,
            onConfirm = { floating = it },
            onDismiss = { editing = false },
        )
    }
}

@Composable
private fun SetupHeading(upgrade: Boolean) {
    val colors = RevoTheme.colors
    val title = if (upgrade) R.string.workspace_setup_upgrade_title else R.string.workspace_setup_title
    val subtitle = if (upgrade) R.string.workspace_setup_upgrade_desc else R.string.workspace_setup_subtitle
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(title), fontSize = 22.sp, lineHeight = 28.sp,
            fontWeight = FontWeight.Bold, color = colors.text,
        )
        Text(
            stringResource(subtitle), color = colors.subText,
            fontSize = 14.sp, lineHeight = 19.sp,
        )
    }
}

@Composable
private fun SetupHint(showGuide: Boolean, modifier: Modifier = Modifier) {
    val hint = if (showGuide) R.string.workspace_setup_studio_guide
    else R.string.workspace_setup_footer_hint
    RevoSwap(hint, modifier = modifier, distance = 5.dp) { label ->
        Text(stringResource(label), fontSize = 12.sp, lineHeight = 17.sp, color = RevoTheme.colors.subText)
    }
}

@Composable
private fun LayoutChoices(
    wide: Boolean,
    selected: WorkspaceMode,
    floating: FloatingUiConfig,
    leftHand: Boolean,
    onSelect: (WorkspaceMode) -> Unit,
) {
    val colors = RevoTheme.colors
    RevoSelectionTrack(
        selectedKey = selected,
        color = lerp(colors.panel, colors.accent, .17f),
        itemColor = colors.panelHi,
        cornerRadius = RevoTheme.corners.card,
        durationMillis = 285,
    ) {
        val choice: @Composable (WorkspaceMode, Modifier) -> Unit = { mode, modifier ->
            LayoutChoice(
                mode, selected == mode, wide, modifier.selectionTarget(mode), { onSelect(mode) },
            ) { size ->
                WorkspaceStylePreview(mode, floating, leftHand, size.aspectRatio(1.5f))
            }
        }
        val group = Modifier.fillMaxWidth().selectableGroup()
        if (wide) {
            Row(group.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WorkspaceMode.entries.forEach { mode ->
                    choice(mode, Modifier.weight(1f).fillMaxHeight())
                }
            }
        } else {
            Column(group, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkspaceMode.entries.forEach { mode ->
                    choice(mode, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun LayoutChoice(
    mode: WorkspaceMode,
    selected: Boolean,
    wide: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    preview: @Composable (Modifier) -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = PaintCornerShape(RevoTheme.corners.card)
    val source = remember { MutableInteractionSource() }
    val heading by animateColorAsState(
        if (selected) colors.accent else colors.text, RevoTheme.motion.effects(), label = "workspaceTitle",
    )
    val card = modifier.pressScale(source, .98f).clip(shape).revoHover(shape = shape)
        .selectable(selected, source, indication = null, role = Role.RadioButton, onClick = onClick)
        .padding(10.dp)
    val title = stringResource(
        when (mode) {
            WorkspaceMode.ATTACHED -> R.string.theme_layout_docked
            WorkspaceMode.FLOATING -> R.string.theme_layout_floating
            WorkspaceMode.STUDIO -> R.string.theme_layout_studio
        },
    )
    val hint = stringResource(
        when (mode) {
            WorkspaceMode.ATTACHED -> R.string.workspace_setup_docked_hint
            WorkspaceMode.FLOATING -> R.string.workspace_setup_floating_hint
            WorkspaceMode.STUDIO -> R.string.workspace_setup_studio_hint
        },
    )
    val copy: @Composable (Modifier) -> Unit = { contentModifier ->
        Column(contentModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, Modifier.weight(1f).padding(end = 6.dp), fontWeight = FontWeight.SemiBold,
                    color = heading, fontSize = 14.sp, lineHeight = 19.sp,
                )
                RevoRadioButton(selected, onClick = null)
            }
            Text(hint, color = colors.subText, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
    if (wide) {
        Column(card, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            preview(Modifier.fillMaxWidth())
            copy(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp))
        }
    } else {
        Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            preview(Modifier.fillMaxWidth(.36f))
            copy(Modifier.weight(1f))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = RevoTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
}

@Composable
private fun StartupOptions(
    home: Boolean,
    onHome: (Boolean) -> Unit,
    shader: Boolean,
    perfSuggestedOff: Boolean,
    onShader: (Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.workspace_setup_home_title))
        RevoSegmentedBar(
            count = 2, selectedIndex = if (home) 0 else 1, onSelect = { onHome(it == 0) },
            modifier = Modifier.fillMaxWidth().height(40.dp),
            trackColor = colors.panelHi, pillColor = colors.accent,
        ) { index, active ->
            Text(
                stringResource(
                    if (index == 0) R.string.workspace_setup_home_enable else R.string.workspace_setup_home_hide,
                ),
                color = if (active) colors.onAccent else colors.text, fontSize = 13.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        RevoSwap(home, distance = 5.dp) { enabled ->
            val hint = if (enabled) R.string.workspace_setup_home_desc_on else R.string.workspace_setup_home_desc_off
            Text(stringResource(hint), fontSize = 12.sp, lineHeight = 17.sp, color = colors.subText)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.workspace_setup_shader_title),
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text,
                )
                val hint = if (perfSuggestedOff) R.string.workspace_setup_shader_desc_perf_off
                else R.string.workspace_setup_shader_desc
                Text(stringResource(hint), fontSize = 12.sp, lineHeight = 17.sp, color = colors.subText)
            }
            RevoSwitch(checked = shader, onCheckedChange = onShader)
        }
    }
}

@Composable
private fun DisplayOptions(
    vm: PaintViewModel,
    ui: Float,
    font: Float,
    onUi: (Float) -> Unit,
    onFont: (Float) -> Unit,
) {
    val colors = RevoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var uiTracking by remember { mutableStateOf(false) }
        var fontTracking by remember { mutableStateOf(false) }
        SectionTitle(stringResource(R.string.workspace_setup_size))
        ScaleControl(
            stringResource(R.string.workspace_setup_ui_scale), ui, AppScaleConfig.UI_MIN..AppScaleConfig.UI_MAX,
            onTracking = { uiTracking = it },
        ) { onUi(AppScaleConfig.sanitizeUiScale(it)) }
        ScaleControl(
            stringResource(R.string.layout_app_font_scale_title), font,
            AppScaleConfig.FONT_MIN..AppScaleConfig.FONT_MAX,
            onTracking = { fontTracking = it },
        ) { onFont(AppScaleConfig.sanitizeFontScale(it)) }
        // Only this sample receives the new density. The controls stay under the user's finger.
        val density = LocalDensity.current
        val uiRatio by rememberRevoPosition(ui / vm.appUiScale, uiTracking, label = "previewUi")
        val fontRatio by rememberRevoPosition(font / vm.appFontScale, fontTracking, label = "previewFont")
        val sample = Density(density.density * uiRatio, density.fontScale * fontRatio)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp)
                .background(colors.panelHi, PaintCornerShape(RevoTheme.corners.md))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CompositionLocalProvider(LocalDensity provides sample) {
                Box(
                    Modifier.size(34.dp).background(
                        colors.accent.copy(alpha = .15f), PaintCornerShape(RevoTheme.corners.sm),
                    ),
                    contentAlignment = Alignment.Center,
                ) { Text("Aa", color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.workspace_setup_preview_title), color = colors.text,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp,
                    )
                    Text(
                        stringResource(R.string.workspace_setup_preview_body), color = colors.subText,
                        fontSize = 11.sp, lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ScaleControl(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onTracking: (Boolean) -> Unit,
    change: (Float) -> Unit,
) {
    val colors = RevoTheme.colors
    Column {
        val minHeight = with(LocalDensity.current) { 16.sp.toDp() } + 20.dp
        Row(
            Modifier.fillMaxWidth().heightIn(min = minHeight),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), fontSize = 13.sp, color = colors.text)
            AnimatedVisibility(
                visible = value != 1f,
                enter = RevoTheme.motion.popupEnterTransition(),
                exit = RevoTheme.motion.popupExitTransition(),
            ) {
                RevoTextButton(onClick = {
                    onTracking(false)
                    change(1f)
                }) {
                    Text(stringResource(R.string.workspace_setup_reset_scale), fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
            Text(
                "${(value * 100).roundToInt()}%", color = colors.accent,
                fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
            )
        }
        RevoSlider(
            value = value,
            onValueChange = {
                onTracking(true)
                change(it)
            },
            onValueChangeFinished = { onTracking(false) },
            valueRange = range,
            modifier = Modifier.fillMaxWidth().height(28.dp),
        )
    }
}
