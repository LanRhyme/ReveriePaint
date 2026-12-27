// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The host supplies the floating shell and its pattern library. A solid fill always uses normal blending. */
@Composable
fun PaintingFillPanel(
    options: FillOptions,
    onChange: (FillOptions) -> Unit,
    hasPattern: Boolean,
    onPatterns: (() -> Unit)?,
    modifier: Modifier = Modifier,
    allowReference: Boolean = true,
    onRelease: () -> Unit = {},
    supportedComposites: Set<String>? = null,
) {
    var propsOpen by remember { mutableStateOf(false) }
    val settings = options.normalized(allowReference)
    // Reserve enough track for the slider in longer translations. Keep the header stable when
    // selecting another source or expanding the drawer.
    val patterns = stringResource(Res.string.pattern_title)
    val expand = stringResource(Res.string.selection_props)
    val collapse = stringResource(Res.string.selection_collapse)
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = LocalTextStyle.current.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold)
    fun buttonWidth(label: String) = with(density) {
        maxOf(44.dp, measure.measure(label, style, maxLines = 1).size.width.toDp() + 20.dp)
    }
    val sourceWidth = maxOf(
        buttonWidth(stringResource(Res.string.fill_sample_current_short)),
        buttonWidth(stringResource(Res.string.fill_sample_all_short)),
        if (allowReference) buttonWidth(stringResource(Res.string.fill_sample_reference_short)) else 0.dp,
    )
    val actions = sourceWidth + 8.dp + maxOf(buttonWidth(expand), buttonWidth(collapse)) +
        if (onPatterns == null) 0.dp else buttonWidth(patterns) + 8.dp
    val label = stringResource(Res.string.fill_tolerance)
    val toleranceStyle = LocalTextStyle.current.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal)
    val labelWidth = with(density) { measure.measure(label, toleranceStyle, maxLines = 1).size.width.toDp() }
    val width = actions + 8.dp + labelWidth + 16.dp + 40.dp + 68.dp
    BoxWithConstraints(modifier.width(width.coerceIn(320.dp, 420.dp))) {
        val split = maxWidth < width
        val compact = maxWidth < actions
        val button = if (compact) Modifier.width(44.dp) else Modifier
        val tolerance: @Composable (Modifier) -> Unit = { item ->
            PaintingToolAmount(
                title = Res.string.fill_tolerance, value = settings.tolerance.toFloat(), range = FillOptions.TOLERANCE,
                onValue = { onChange(settings.copy(tolerance = it.toInt())) }, modifier = item, unit = "",
            )
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onPatterns != null) {
                    PaintingToolActionButton(
                        icon = painterResource(Res.drawable.ic_grid), label = patterns, modifier = button,
                        active = hasPattern, compact = compact, showLabel = !compact, onClick = onPatterns,
                    )
                }
                PaintingSampleLayerMenu(
                    value = settings.sampleLayers, onSelect = { onChange(settings.copy(sampleLayers = it)) },
                    allowReference = allowReference, compact = compact, short = true,
                )
                if (!split) tolerance(Modifier.weight(1f))
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_sliders),
                    label = if (propsOpen) collapse else expand, modifier = button,
                    active = propsOpen, compact = compact, showLabel = !compact, onClick = { propsOpen = !propsOpen },
                )
            }
            if (split) tolerance(Modifier.fillMaxWidth())
            if (propsOpen) {
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PaintingToolAmount(
                        title = if (hasPattern) Res.string.pattern_opacity else Res.string.tool_rail_opacity,
                        value = (settings.opacity * 100).toFloat(), range = 0..100,
                        onValue = { onChange(settings.copy(opacity = it / 100.0)) },
                        labelWidth = 48.dp, onRelease = onRelease, unit = "%", decimals = 4,
                    )
                    if (hasPattern) {
                        FillBlendMenu(settings.composite, supportedComposites) {
                            onChange(settings.copy(composite = it))
                            onRelease()
                        }
                    }
                    PaintingToolAmount(
                        title = Res.string.fill_expand, value = settings.expand.toFloat(), range = FillOptions.EXPAND,
                        onValue = { onChange(settings.copy(expand = it.toInt())) }, labelWidth = 48.dp,
                    )
                    PaintingToolAmount(
                        title = Res.string.fill_feather, value = settings.feather.toFloat(),
                        range = FillOptions.FEATHER,
                        onValue = { onChange(settings.copy(feather = it.toInt())) }, labelWidth = 48.dp,
                    )
                    PaintingToolAmount(
                        title = Res.string.fill_close_gap, value = settings.closeGap.toFloat(), range = FillOptions.GAP,
                        onValue = { onChange(settings.copy(closeGap = it.toInt())) }, labelWidth = 48.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun FillBlendMenu(value: String, supported: Set<String>?, onChange: (String) -> Unit) {
    val available = remember(supported) {
        FillOptions.COMPOSITES.mapNotNull { LayerMode.fromId(it) }.filter {
            supported == null || it.id in supported || it.menuId in supported
        }
    }
    if (available.isEmpty()) return
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) },
        items = available.map { PaintingToolItem(it.menuId, Res.drawable.ic_layers, stringResource(it.title)) },
        selected = value, onSelect = onChange,
    )
}
