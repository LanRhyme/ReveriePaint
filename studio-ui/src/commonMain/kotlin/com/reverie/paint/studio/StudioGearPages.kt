// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.canExportInfiniteRevp
import com.reverie.paint.document.canWriteKra
import com.reverie.paint.studio.home.SettingsSubPage
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme

internal enum class StudioExportFormat(
    override val format: String,
    val extension: String,
    val title: StringResource,
    val description: StringResource,
    val tag: StringResource,
    override val isLayered: Boolean = false,
) : PaintingExportFormat {
    Png("PNG", "png", Res.string.export_format_png_name, Res.string.export_format_png_desc,
        Res.string.export_format_png_tag),
    Jpeg("JPEG", "jpg", Res.string.export_format_jpeg_name, Res.string.export_format_jpeg_desc,
        Res.string.export_format_jpeg_tag),
    Webp("WEBP", "webp", Res.string.export_format_webp_name, Res.string.export_format_webp_desc,
        Res.string.export_format_webp_tag),
    Psd("PSD", "psd", Res.string.export_format_psd_name, Res.string.gear_psd_layers,
        Res.string.export_format_psd_tag, true),
    Kra("KRA", "kra", Res.string.export_format_kra_name, Res.string.export_format_kra_desc,
        Res.string.export_format_kra_tag, true),
    Tiff("TIFF", "tiff", Res.string.export_format_tiff_name, Res.string.export_format_tiff_desc,
        Res.string.export_format_tiff_tag),
    Infinite("REVP", "revp", Res.string.export_infinite_name, Res.string.export_infinite_desc,
        Res.string.export_infinite_tag, true),
}

fun StudioDocument.canExportPsd(hasSavedSelections: Boolean) =
    !hasSavedSelections && layers.any { it.node.paint } && layers.all {
        !it.isReference && it.blend.canWritePsd(it.node, it.colorLabel, it.opacity)
    }

/** The gear and the system file picker must agree on which layered copies are safe. */
fun StudioDocument.canExportLayered(extension: String, selections: List<PaintingSavedSelection>): Boolean = when (extension) {
    StudioExportFormat.Psd.extension -> canExportPsd(selections.isNotEmpty())
    StudioExportFormat.Infinite.extension -> selections.none { it.hostId != null } &&
        layers.any { !it.isBackground && (it.node.paint || it.node.fill || it.node.vector) } &&
        layers.all { !it.isReference && it.node.canExportInfiniteRevp }
    StudioExportFormat.Kra.extension -> selections.all { item ->
        item.hostId != null && layers.any { it.id == item.hostId && it.node.canHostKraSelection && !it.isBackground }
    } && layers.any { it.node.paint } &&
        layers.all { !it.isReference && it.blend.canWriteKra(it.node) }
    else -> false
}

internal fun StudioDocument.gearExportFormats(selections: List<PaintingSavedSelection> = emptyList()) =
    StudioExportFormat.entries.filter { !it.isLayered || canExportLayered(it.extension, selections) }

@Composable
internal fun StudioExportPage(
    state: StudioState, execute: (Command) -> Unit, dismiss: () -> Unit = {}, export: (String) -> Unit,
) {
    val colors = RevoTheme.colors
    val doc = state.document
    val selections = state.savedSelections.items
    val animated = state.animation.timeline != null
    val formats = remember(doc.layers, selections, animated) {
        doc.gearExportFormats(selections).filterNot { animated && it.isLayered }
    }
    var choice by remember(formats) { mutableStateOf(formats.first()) }
    var animation by remember { mutableStateOf(false) }
    PaintingExportPage(animation, state.available(Command.Animation), { animation = it }) { frames ->
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (frames) {
                val timeline = state.animation.timeline
                SettingsCard {
                    if (timeline == null) {
                        Text(stringResource(Res.string.flipbook_help), color = colors.text, fontSize = 13.sp)
                        Text(stringResource(Res.string.flipbook_format), color = colors.subText, fontSize = 11.sp)
                    } else {
                        val tracks = remember(timeline) { timeline.animatedLayerCount() }
                        Text(stringResource(Res.string.timeline_project, tracks), color = colors.text)
                        Text(
                            stringResource(Res.string.timeline_preview_export),
                            color = colors.subText, fontSize = 11.sp,
                        )
                    }
                }
                ExportSecondaryButton(
                    painterResource(Res.drawable.ic_export),
                    stringResource(if (timeline == null) Res.string.flipbook_open else Res.string.timeline_preview),
                    state.available(Command.Animation), false, Modifier.fillMaxWidth(), emphasize = true,
                ) { execute(Command.Animation) }
            } else {
                ExportFormatGrid(formats, choice.format) { id -> choice = formats.first { it.format == id } }
                PaintingExportCard(
                    stringResource(choice.tag), stringResource(choice.title),
                    stringResource(choice.description), choice.isLayered,
                ) {
                    Column {
                        Text(stringResource(Res.string.export_select_format), color = colors.subText, fontSize = 11.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(Res.string.export_pixel_dimension, doc.width, doc.height),
                            color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        )
                    }
                }
                ExportFileButton(choice.format, state.busy, restricted = false) {
                    if (state.available(Command.Export) && choice in formats) export(choice.extension)
                }
                HorizontalDivider(color = colors.hairline, thickness = 0.8.dp)
                if (!animated) PaintingTemplateCard(false) { execute(Command.SaveTemplate) }
            }
            TimelapseExportEntry(state, dismiss)
        }
    }
}

private enum class GearDetail { View, Color, Gestures }

@Composable
internal fun StudioGearSettings(
    state: StudioState, execute: (Command) -> Unit, replay: () -> Unit, settings: (SettingsSubPage) -> Unit,
) {
    // Keep the list position after its outgoing content has left composition.
    val mainScroll = rememberScrollState()
    var detail by remember { mutableStateOf<GearDetail?>(null) }
    val back = { detail = null }
    val motion = RevoTheme.motion
    AnimatedContent(
        targetState = detail,
        transitionSpec = {
            if (motion == RevoMotion.Off) {
                (EnterTransition.None togetherWith ExitTransition.None).using(null)
            } else {
                fadeIn(motion.enterSpring()) togetherWith fadeOut(motion.exitTween(100))
            }
        },
        label = "SettingsSubPageTransition",
    ) { page ->
        when (page) {
            GearDetail.View -> StudioGearView(state, back) { settings(SettingsSubPage.LAYOUT) }
            GearDetail.Color -> StudioGearColor(state, back)
            GearDetail.Gestures -> StudioGestureSettings(state, back)
            null -> StudioGearSettingsList(state, mainScroll, execute, settings, replay) { detail = it }
        }
    }
}

@Composable
private fun StudioGearSettingsList(
    state: StudioState,
    mainScroll: ScrollState,
    execute: (Command) -> Unit,
    settings: (SettingsSubPage) -> Unit,
    replay: () -> Unit,
    openDetail: (GearDetail) -> Unit,
) {
    @Composable
    fun link(title: StringResource, icon: DrawableResource, open: () -> Unit) {
        PaintingSettingNavRow(stringResource(title), painterResource(icon), open)
    }
    PaintingPanelScroll(mainScroll) {
        SettingsGroupCard(stringResource(Res.string.settings_group_touch_stylus)) {
            val penMode = stringResource(Res.string.settings_pen_mode)
            PaintingPanelSettingRow(penMode, painterResource(Res.drawable.ic_pencil)) {
                RevoSwitch(
                    modifier = Modifier.semantics { contentDescription = penMode },
                    checked = state.penOnlyMode, onCheckedChange = { state.penOnlyMode = it },
                )
            }
            SettingsInnerDivider()
            PaintingSpeedPressure(
                state.speedPressure, { state.speedPressure = it }, state.speedPressureInfluence,
                { state.speedPressureInfluence = it },
            ) {
                PaintingSliderReadout(
                    "${(state.speedPressureInfluence * 100).toInt()}%",
                    state.speedPressureInfluence, 0.05f..1f, "%",
                    onConfirm = { state.speedPressureInfluence = it },
                )
            }
            SettingsInnerDivider()
            link(Res.string.settings_gestures, Res.drawable.ic_hand) { openDetail(GearDetail.Gestures) }
            SettingsInnerDivider()
            link(Res.string.settings_stylus, Res.drawable.ic_pencil) { settings(SettingsSubPage.STYLUS) }
        }
        SettingsGroupCard(stringResource(Res.string.settings_group_canvas_display)) {
            StudioSwitchItem(
                label = stringResource(Res.string.pigment_mixing),
                checked = state.pigmentMixing,
                subtitle = stringResource(Res.string.pigment_mixing_hint),
                onCheckedChange = state.updatePigmentMixing,
            )
            SettingsInnerDivider()
            link(Res.string.settings_view_display, Res.drawable.ic_canvas_tab) { openDetail(GearDetail.View) }
            SettingsInnerDivider()
            link(Res.string.settings_color_title, Res.drawable.ic_picker) { openDetail(GearDetail.Color) }
            SettingsInnerDivider()
            link(Res.string.settings_theme, Res.drawable.ic_palette) { settings(SettingsSubPage.THEME) }
        }
        SettingsGroupCard(stringResource(Res.string.settings_group_efficiency)) {
            link(Res.string.settings_shortcuts_title, Res.drawable.ic_grid) { execute(Command.Shortcuts) }
            SettingsInnerDivider()
            val preset = state.activePreset
            PaintingGlobalSmoothing(state.smoothing, preset?.smoothing, { state.smoothing = it }) {
                val active = state.activePreset
                if (active != null && active.filename == preset?.filename) {
                    state.activePreset = active.copy(smoothing = null)
                }
            }
        }
        SettingsGroupCard(stringResource(Res.string.settings_group_advanced)) {
            link(Res.string.settings_replay_onboarding, Res.drawable.ic_help_circle, replay)
            SettingsInnerDivider()
            link(Res.string.plugin_manager_entry, Res.drawable.ic_plugin) { settings(SettingsSubPage.PLUGINS) }
            SettingsInnerDivider()
            link(Res.string.settings_more_settings, Res.drawable.ic_settings) { settings(SettingsSubPage.MAIN) }
        }
    }
}
