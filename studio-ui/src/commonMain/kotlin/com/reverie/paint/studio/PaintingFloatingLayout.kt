// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.workspace.FloatingRailSlots
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

/** All changes, including Reset and the nested browser, stay local until Confirm. */
@Composable
fun PaintingFloatingLayout(
    initial: FloatingUiConfig,
    onConfirm: (FloatingUiConfig) -> Unit,
    onDismiss: () -> Unit,
    canvasBackground: Color = RevoTheme.colors.bg,
    actionEditor: @Composable (SnapshotStateList<String>, Modifier) -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    val actions = remember { initial.topBarActionIds.toMutableStateList() }
    var active by remember { mutableStateOf(FloatingPanel.TOPBAR) }
    var tab by remember { mutableIntStateOf(0) }
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(colors.scrim.copy(alpha = .62f)).padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 860.dp).clip(shape).background(colors.panel).glassBorder(shape).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            stringResource(Res.string.panel_dock_dialog_title),
                            color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        )
                        Text(stringResource(Res.string.panel_dock_drag_tip), color = colors.subText, fontSize = 11.5.sp)
                    }
                    RevoButton(
                        primary = false,
                        onClick = {
                            draft = FloatingUiConfig(enabled = initial.enabled)
                            actions.clear()
                            active = FloatingPanel.TOPBAR
                        },
                    ) { Text(stringResource(Res.string.panel_dock_reset)) }
                    PaintingRailIcon(
                        painterResource(Res.drawable.ic_x), stringResource(Res.string.common_close),
                        onDismiss, size = 32.dp, iconSize = 16.dp,
                    )
                }
                FloatingLayoutBody(
                    Modifier.weight(1f, fill = false),
                    preview = { size ->
                        FloatingPreview(draft, canvasBackground, active, { active = it }, { draft = it }, size)
                    },
                ) { size ->
                    Column(size, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FloatingLayoutTabs(tab, actions.size) { tab = it }
                        if (tab == 0) {
                            LayoutControls(draft, Modifier.weight(1f)) { draft = it }
                        } else {
                            actionEditor(actions, Modifier.weight(1f))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    RevoButton(onDismiss, primary = false) { Text(stringResource(Res.string.common_cancel)) }
                    RevoButton({
                        onConfirm(draft.copy(topBarActionIds = actions.toList()))
                        onDismiss()
                    }) { Text(stringResource(Res.string.common_confirm)) }
                }
            }
        }
    }
}

@Composable
private fun FloatingLayoutTabs(tab: Int, count: Int, select: (Int) -> Unit) {
    val colors = RevoTheme.colors
    val corners = RevoTheme.corners
    RevoSegmentedBar(
        count = 2, selectedIndex = tab, onSelect = select,
        modifier = Modifier.fillMaxWidth().height(38.dp).glassBorder(RevoSmoothCornerShape(corners.md)),
        trackColor = if (RevoTheme.current.dark) colors.panelHi.copy(.5f) else colors.panelHi,
        pillColor = colors.accent, trackCornerRadius = corners.md, pillCornerRadius = corners.sm, trackPadding = 3.dp,
    ) { index, selected ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(if (index == 0) Res.string.floating_tab_layout else Res.string.floating_tab_shortcuts),
                color = if (selected) colors.onAccent else colors.text, fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
            if (index == 1 && count > 0) {
                val badge = if (selected) colors.onAccent.copy(.2f) else colors.accent
                Box(Modifier.size(16.dp).background(badge, CircleShape), contentAlignment = Alignment.Center) {
                    Text(count.toString(), color = colors.onAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Keep the footer outside the scroll viewport on short windows and stack narrow previews. */
@Composable
private fun FloatingLayoutBody(
    modifier: Modifier,
    preview: @Composable (Modifier) -> Unit,
    controls: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val scroll = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        if (maxWidth < 600.dp) {
            Column(scroll, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                preview(Modifier.fillMaxWidth().height(278.dp))
                controls(Modifier.fillMaxWidth().height(320.dp))
            }
        } else {
            Row(scroll.height(395.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                preview(Modifier.weight(1.22f).fillMaxHeight())
                controls(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun LayoutControls(config: FloatingUiConfig, modifier: Modifier, update: (FloatingUiConfig) -> Unit) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LayoutSlider(
            stringResource(Res.string.panel_dock_margin_title), stringResource(Res.string.panel_dock_margin_desc),
            config.marginDp.toFloat(), 8..48, "dp",
        ) { update(config.copy(marginDp = it.roundToInt())) }
        LayoutSlider(
            stringResource(Res.string.panel_dock_scale_title), stringResource(Res.string.panel_dock_scale_desc),
            config.scale * 100f, 70..140, "%",
        ) { update(config.copy(scale = it / 100f)) }
        val slots = remember(config) { FloatingRailSlots(config) }
        for (group in slots.positions.keys.groupBy(slots.positions::getValue).values) {
            if (group.size < 2) continue
            val ordered = group.sortedBy(slots::layer)
            LayoutCard(
                stringResource(Res.string.floating_shared_slot_title),
                stringResource(Res.string.floating_shared_slot_desc),
            ) {
                // Expose both adjacent swaps when all three capsules occupy the same slot.
                for ((outer, inner) in ordered.zipWithNext()) {
                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            val outerName = stringResource(FloatingPanel.valueOf(outer).title)
                            val innerName = stringResource(FloatingPanel.valueOf(inner).title)
                            Text(
                                stringResource(Res.string.floating_shared_slot_outer) + " · " + outerName,
                                color = RevoTheme.colors.text, fontSize = 11.5.sp,
                            )
                            Text(
                                stringResource(Res.string.floating_shared_slot_inner) + " · " + innerName,
                                color = RevoTheme.colors.subText, fontSize = 11.5.sp,
                            )
                        }
                        RevoTextButton({
                            val order = config.panelOrder.map {
                                when (it) {
                                    outer -> inner
                                    inner -> outer
                                    else -> it
                                }
                            }
                            update(config.copy(panelOrder = order))
                        }) { Text(stringResource(Res.string.floating_shared_slot_swap)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LayoutCard(
    title: String,
    description: String,
    readout: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.card)
    val background = if (RevoTheme.current.dark) colors.panelHi.copy(.38f) else colors.panelHi
    Column(
        Modifier.fillMaxWidth().clip(shape).background(background).glassBorder(shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            readout()
        }
        Text(description, color = colors.subText, fontSize = 10.5.sp)
        content()
    }
}

@Composable
private fun LayoutSlider(
    title: String, description: String, value: Float, range: IntRange, unit: String, change: (Float) -> Unit,
) {
    val text = value.roundToInt().toString()
    val limits = range.first.toFloat()..range.last.toFloat()
    LayoutCard(title, description, readout = {
        PaintNumberField(
            NumberInputSpec(text, range.first.toDouble()..range.last.toDouble(), unit = unit),
            modifier = Modifier.heightIn(min = 22.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                .background(RevoTheme.colors.accent.copy(.15f)).padding(horizontal = 7.dp, vertical = 2.dp),
            display = if (unit == "%") text + unit else "$text $unit", fontSize = 11.5.sp,
        ) { change(it.toFloat().coerceIn(limits)) }
    }) {
        RevoSlider(
            value, change, valueRange = limits, modifier = Modifier.fillMaxWidth().height(20.dp),
        )
    }
}
