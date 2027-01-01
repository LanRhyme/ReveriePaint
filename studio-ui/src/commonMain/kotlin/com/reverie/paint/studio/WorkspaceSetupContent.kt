// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.AppScaleConfig
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

/** Both hosts commit one draft only when the user confirms. No live resize while dragging a slider. */
@Composable
fun WorkspaceSetupContent(
    initialMode: WorkspaceMode,
    initialHome: Boolean,
    uiScale: Float,
    fontScale: Float,
    onComplete: (Boolean, Float, Float, WorkspaceMode) -> Unit,
    onConfigureFloating: () -> Unit,
    preview: @Composable (WorkspaceMode, Modifier) -> Unit,
    homeDescription: String,
    onKeep: (() -> Unit)? = null,
    showStudioGuide: Boolean = false,
    startupExtra: @Composable () -> Unit = {},
) {
    val colors = RevoTheme.colors
    val upgrade = onKeep != null
    var layout by rememberSaveable { mutableStateOf(initialMode) }
    var home by rememberSaveable { mutableStateOf(initialHome) }
    var ui by rememberSaveable { mutableFloatStateOf(AppScaleConfig.sanitizeUiScale(uiScale)) }
    var font by rememberSaveable { mutableFloatStateOf(AppScaleConfig.sanitizeFontScale(fontScale)) }
    val showGuide = showStudioGuide && !upgrade && layout == WorkspaceMode.STUDIO
    val scroll = rememberScrollState()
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
                LayoutChoices(wide, layout, preview) { layout = it }
                val adjust: @Composable () -> Unit = {
                    if (layout == WorkspaceMode.FLOATING) {
                        RevoSettingNavigation(
                            title = stringResource(Res.string.panel_dock_dialog_title),
                            onClick = onConfigureFloating,
                            modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.card))
                                .background(colors.panelHi),
                        )
                    }
                }
                if (!wide) {
                    adjust()
                    SetupHint(showGuide = showGuide)
                }
                val startup: @Composable () -> Unit = {
                    StartupOptions(home, { home = it }, homeDescription, startupExtra)
                }
                val display: @Composable () -> Unit = {
                    DisplayOptions(
                        uiScale, fontScale, ui, font, { ui = it }, { font = it },
                    )
                }
                val group = Modifier.fillMaxWidth().padding(top = 6.dp)
                if (wide) {
                    Row(group, horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            startup()
                            adjust()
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
                if (wide) SetupHint(showGuide, Modifier.weight(1f))
                val action = if (wide) Modifier.widthIn(min = 144.dp) else Modifier.weight(1f)
                if (onKeep != null) {
                    RevoButton(onClick = onKeep, modifier = action, primary = false) {
                        Text(stringResource(Res.string.workspace_setup_keep))
                    }
                }
                RevoButton(
                    onClick = { onComplete(home, ui, font, layout) },
                    primary = true,
                    modifier = action,
                ) {
                    val label = if (upgrade) Res.string.workspace_setup_apply else Res.string.workspace_setup_confirm
                    Text(stringResource(label), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SetupHeading(upgrade: Boolean) {
    val colors = RevoTheme.colors
    val title = if (upgrade) Res.string.workspace_setup_upgrade_title else Res.string.workspace_setup_title
    val subtitle = if (upgrade) Res.string.workspace_setup_upgrade_desc else Res.string.workspace_setup_subtitle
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
    val hint = if (showGuide) Res.string.workspace_setup_studio_guide
    else Res.string.workspace_setup_footer_hint
    RevoSwap(hint, modifier = modifier, distance = 5.dp) { label ->
        Text(stringResource(label), fontSize = 12.sp, lineHeight = 17.sp, color = RevoTheme.colors.subText)
    }
}

@Composable
private fun LayoutChoices(
    wide: Boolean,
    selected: WorkspaceMode,
    preview: @Composable (WorkspaceMode, Modifier) -> Unit,
    onSelect: (WorkspaceMode) -> Unit,
) {
    WorkspaceModeChoices(wide, selected, onSelect, labels = { mode ->
        val title = stringResource(
            when (mode) {
                WorkspaceMode.ATTACHED -> Res.string.theme_layout_docked
                WorkspaceMode.FLOATING -> Res.string.theme_layout_floating
                WorkspaceMode.STUDIO -> Res.string.theme_layout_studio
            },
        )
        val hint = stringResource(
            when (mode) {
                WorkspaceMode.ATTACHED -> Res.string.workspace_setup_docked_hint
                WorkspaceMode.FLOATING -> Res.string.workspace_setup_floating_hint
                WorkspaceMode.STUDIO -> Res.string.workspace_setup_studio_hint
            },
        )
        title to hint
    }, preview = preview)
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = RevoTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
}

@Composable
private fun StartupOptions(
    home: Boolean,
    onHome: (Boolean) -> Unit,
    homeDescription: String,
    extra: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(Res.string.workspace_setup_home_title))
        RevoSegmentedBar(
            count = 2, selectedIndex = if (home) 0 else 1, onSelect = { onHome(it == 0) },
            modifier = Modifier.fillMaxWidth().height(40.dp),
            trackColor = colors.panelHi, pillColor = colors.accent,
        ) { index, active ->
            Text(
                stringResource(
                    if (index == 0) Res.string.workspace_setup_home_enable else Res.string.workspace_setup_home_hide,
                ),
                color = if (active) colors.onAccent else colors.text, fontSize = 13.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        RevoSwap(home, distance = 5.dp) { shown ->
            Text(
                if (shown) homeDescription else stringResource(Res.string.workspace_setup_home_desc_off),
                fontSize = 12.sp, lineHeight = 17.sp, color = colors.subText,
            )
        }
        extra()
    }
}

@Composable
private fun DisplayOptions(
    uiScale: Float,
    fontScale: Float,
    ui: Float,
    font: Float,
    onUi: (Float) -> Unit,
    onFont: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(Res.string.workspace_setup_size))
        val focused = LocalWindowInfo.current.isWindowFocused
        var uiTracking by remember(focused) { mutableStateOf(false) }
        var fontTracking by remember(focused) { mutableStateOf(false) }
        ScaleControl(
            stringResource(Res.string.workspace_setup_ui_scale), ui, AppScaleConfig.UI_MIN..AppScaleConfig.UI_MAX,
            onTracking = { uiTracking = it },
        ) { onUi(AppScaleConfig.sanitizeUiScale(it)) }
        ScaleControl(
            stringResource(Res.string.layout_app_font_scale_title), font,
            AppScaleConfig.FONT_MIN..AppScaleConfig.FONT_MAX,
            onTracking = { fontTracking = it },
        ) { onFont(AppScaleConfig.sanitizeFontScale(it)) }
        // Only this sample receives the new density. The controls stay under the user's finger.
        val density = LocalDensity.current
        val uiRatio by rememberRevoPosition(
            ui / AppScaleConfig.sanitizeUiScale(uiScale), uiTracking, label = "previewUi",
        )
        val fontRatio by rememberRevoPosition(
            font / AppScaleConfig.sanitizeFontScale(fontScale), fontTracking, label = "previewFont",
        )
        ScalePreview(
            sample = Density(density.density * uiRatio, density.fontScale * fontRatio),
            maximum = Density(
                density.density * AppScaleConfig.UI_MAX / AppScaleConfig.sanitizeUiScale(uiScale),
                density.fontScale * AppScaleConfig.FONT_MAX / AppScaleConfig.sanitizeFontScale(fontScale),
            ),
        )
    }
}

/** Reserve the tallest localized sample so a wrap cannot recenter the dialog under the held slider. */
@Composable
private fun ScalePreview(sample: Density, maximum: Density) {
    val colors = RevoTheme.colors
    val title = stringResource(Res.string.workspace_setup_preview_title)
    val body = stringResource(Res.string.workspace_setup_preview_body)
    val titleStyle = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp)
    val bodyStyle = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 15.sp)
    val measurer = rememberTextMeasurer()
    val spacing = 10.dp
    val icon = 34.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(colors.panelHi, RevoSmoothCornerShape(RevoTheme.corners.md))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        val outer = LocalDensity.current
        val side = with(maximum) { icon.roundToPx() }
        val available = (constraints.maxWidth - side - with(outer) { spacing.roundToPx() }).coerceAtLeast(1)
        val reserved = remember(measurer, available, maximum, title, titleStyle, body, bodyStyle) {
            val limits = Constraints(maxWidth = available)
            val heading = measurer.measure(title, titleStyle, constraints = limits, density = maximum)
            val copy = measurer.measure(body, bodyStyle, constraints = limits, density = maximum)
            maxOf(side, heading.size.height + copy.size.height)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = maxOf(48.dp, with(outer) { reserved.toDp() })),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            CompositionLocalProvider(LocalDensity provides sample) {
                Box(
                    Modifier.size(icon).background(
                        colors.accent.copy(alpha = .15f), RevoSmoothCornerShape(RevoTheme.corners.sm),
                    ),
                    contentAlignment = Alignment.Center,
                ) { Text("Aa", color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                Column(Modifier.weight(1f)) {
                    Text(title, color = colors.text, style = titleStyle)
                    Text(body, color = colors.subText, style = bodyStyle)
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
                RevoTextButton(enabled = value != 1f, onClick = {
                    onTracking(false)
                    change(1f)
                }) {
                    Text(stringResource(Res.string.workspace_setup_reset_scale), fontSize = 12.sp, lineHeight = 16.sp)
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
