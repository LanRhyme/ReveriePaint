// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import com.reverie.paint.studio.paintingPlural
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.PanelContent
import com.reverie.paint.studio.pageInput
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

internal enum class CreatePane {
    Presets, Inspector, Templates;

    // Saving a custom size can create its first matching card while the inspector is exiting.
    fun linksPaper(wide: Boolean, hasSelectedPaper: Boolean): Boolean = !wide && when (this) {
        Presets -> hasSelectedPaper
        Inspector -> true
        Templates -> false
    }
}

// Keep the same flight even when saving the preview generates a new card ID.
private object PreviewPaper

@Composable
private fun Modifier.paperAt(
    flights: RevoFlightScope,
    enabled: Boolean,
    slot: CreatePane,
    target: CreatePane,
): Modifier {
    if (!enabled) return this
    if (slot != target) return drawWithContent { }
    return with(flights) {
        this@paperAt.flightItem(PreviewPaper, slot, durationMillis = 325, arcHeight = 9.dp)
    }
}

/** Keep the wide inspector mounted across tab changes and the actions outside its scrollable area. */
@Composable
fun ColumnScope.CanvasCreationBody(
    wide: Boolean,
    current: CreateSection,
    presetSection: CreateSection,
    inspectorScroll: ScrollState,
    hasSelectedPaper: Boolean,
    templates: @Composable (Modifier) -> Unit,
    presets: @Composable (CreateSection, Modifier) -> Unit,
    inspector: @Composable ColumnScope.(Modifier) -> Unit,
    actions: @Composable () -> Unit,
    compactActions: @Composable ColumnScope.() -> Unit,
) = key(wide) {
    val target = when (current) {
        CreateSection.Templates -> CreatePane.Templates
        CreateSection.Custom -> CreatePane.Inspector
        else -> CreatePane.Presets
    }
    val transfer = RevoTheme.motion != RevoMotion.Off && target.linksPaper(wide, hasSelectedPaper)
    RevoFlightHost(Modifier.fillMaxWidth().weight(1f)) {
        val flights = this
        PanelContent(target, "createPage", Modifier.fillMaxSize(), depth = { it.ordinal }, resize = false) { page ->
            Column(
                Modifier.fillMaxSize().pageInput(page == target),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (page == CreatePane.Templates) {
                    templates(Modifier.fillMaxSize())
                    return@Column
                }
                val editing = wide || page == CreatePane.Inspector
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (page == CreatePane.Presets) {
                        PanelContent(
                            targetState = presetSection,
                            label = "createPresets",
                            modifier = Modifier.weight(.92f),
                            depth = { it.ordinal },
                            resize = false,
                        ) { tab ->
                            Box(Modifier.fillMaxSize().pageInput(tab == presetSection)) {
                                val link = transfer && tab == presetSection
                                presets(tab, Modifier.paperAt(flights, link, CreatePane.Presets, target))
                            }
                        }
                    }
                    if (editing) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                Column(
                                    Modifier.fillMaxSize().verticalScroll(inspectorScroll),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    inspector(Modifier.paperAt(flights, transfer, CreatePane.Inspector, target))
                                }
                                RevoTopRightScrollIndicator(scrollState = inspectorScroll)
                            }
                            actions()
                        }
                    }
                }
                if (!editing) compactActions()
            }
        }
    }
}

@Composable
fun PresetActions(
    width: Int,
    height: Int,
    ppi: Int,
    maxLayers: Int,
    large: Boolean,
    infinite: Boolean,
    onSwap: () -> Unit,
    onCustomize: () -> Unit,
    onCreate: () -> Unit,
    enabled: Boolean = true,
    error: String? = null,
) {
    val colors = RevoTheme.colors
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val separateAction = maxWidth < 380.dp || LocalDensity.current.fontScale > 1.1f
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (width > 0 && height > 0) Text(
                        if (infinite) stringResource(Res.string.infinite_canvas_name) else "$width × $height",
                        color = colors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        when {
                            error != null -> error
                            infinite -> "$width × $height px"
                            else -> paintingPlural(Res.plurals.create_preset_stat_format, maxLayers, ppi, maxLayers)
                        },
                        color = if (error == null) colors.subText else colors.warning,
                        fontSize = 11.sp,
                    )
                    if (large) {
                        Text(
                            stringResource(Res.string.create_large_canvas_tag),
                            color = colors.warning, fontSize = 11.sp,
                        )
                    }
                }
                RevoIconButton(
                    stringResource(Res.string.create_swap_dimensions), onSwap,
                    Modifier.background(colors.panel, CircleShape), size = 40.dp, iconSize = 18.dp, tint = colors.text,
                ) { tint, size ->
                    Icon(painterResource(Res.drawable.ic_flip_horizontal), null, Modifier.size(size), tint)
                }
                RevoTextButton(onClick = onCustomize, contentColor = colors.text) {
                    Text(stringResource(Res.string.create_adjust), fontSize = 13.sp)
                }
                if (!separateAction) CreateButton(onCreate, enabled = enabled)
            }
            if (separateAction) CreateButton(onCreate, Modifier.fillMaxWidth(), enabled)
        }
    }
}
