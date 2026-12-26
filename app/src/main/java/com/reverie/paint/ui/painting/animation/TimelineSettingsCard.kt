/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import com.reverie.paint.ui.components.SliderReadout
import com.reverie.paint.ui.components.NumberInputSpec
import com.reverie.paint.ui.components.PaintNumberDialog
import com.reverie.paint.ui.components.paintNumberPad
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationApplyOnionSkin
import com.reverie.paint.core.animationClearLayerMarker
import com.reverie.paint.core.animationImportAudio
import com.reverie.paint.core.animationImportImages
import com.reverie.paint.core.animationImportVideo
import com.reverie.paint.core.animationRemoveAudio
import com.reverie.paint.core.animationResetAutoPlaybackRange
import com.reverie.paint.core.animationSetFramerate
import com.reverie.paint.core.animationSetLayerMarker
import com.reverie.paint.core.animationSetPlaybackMode
import com.reverie.paint.core.animationSetPlaybackRange
import com.reverie.paint.core.animationToggleAudioMute
import com.reverie.paint.core.persistCompositionGuides
import com.reverie.paint.core.playbackEndFrame
import com.reverie.paint.core.playbackStartFrame
import com.reverie.paint.core.toggleCompositionGuide
import com.reverie.paint.core.updateCompositionHorizon
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.CompositionGuide
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Morandi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.roundToInt
import com.reverie.paint.ui.painting.panels.labelRes
import androidx.compose.ui.res.pluralStringResource
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoSectionTitle
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder
import top.reverienook.revo.ui.liquidHighlight
import top.reverienook.revo.ui.pressScale

/** 动画设置浮窗: 独立卡片悬在时间轴面板上方 (不占面板高度, 不挤压轨道区) */
@Composable
internal fun AnimationSettingsCard(
    vm: PaintViewModel,
    hazeState: HazeState?,
    onClose: () -> Unit,
    maxHeight: Dp = Dp.Infinity,
) {
    val shape = Theme.cornerShape(18.dp)
    val alpha = vm.popupPanelOpacity
    val config = LocalConfiguration.current
    val isPortrait = config.screenWidthDp < config.screenHeightDp || config.screenWidthDp < 600
    val cardWidth = if (isPortrait) (config.screenWidthDp - 44).coerceIn(240, 320).dp else 320.dp
    val maxCardHeight = minOf((config.screenHeightDp - 90).coerceAtLeast(200).dp, maxHeight)

    Column(
        modifier = Modifier
            .reportUiSlot(vm, UiPanelSlot.ANIMATION_SETTINGS_CARD)
            .padding(end = 8.dp, bottom = 8.dp)
            .clip(shape)
            .then(
                if (vm.blurBackground && hazeState != null) {
                    Modifier.hazeEffect(state = hazeState, style = Glass.popupStyle(alpha))
                } else {
                    Modifier.background(Morandi.panel.copy(alpha = alpha))
                },
            )
            .glassBorder(shape)
            .width(cardWidth)
            .heightIn(max = maxCardHeight)
            .padding(bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.anim_settings),
                color = Morandi.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            PaintingIconButton(
                icon = R.drawable.ic_x,
                description = stringResource(R.string.common_close),
                onClick = onClose,
                size = 30.dp,
                iconSize = 15.dp,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .height(1.dp)
                .background(Morandi.hairline),
        )
        TimelineSettings(vm = vm, modifier = Modifier.weight(1f, fill = false))
    }
}

@Composable
internal fun TimelineSettings(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = 4.dp),
    ) {
        var showFpsInput by remember { mutableStateOf(false) }
        var pickingOnionColor by remember { mutableStateOf<OnionColorTarget?>(null) }
        var showCompositionGuides by remember { mutableStateOf(false) }

        val tabLabels = listOf(
            stringResource(R.string.anim_tab_playback),
            stringResource(R.string.anim_tab_onion),
            stringResource(R.string.anim_tab_media),
            stringResource(R.string.anim_tab_camera),
        )
        RevoSegmentedBar(
            count = tabLabels.size,
            selectedIndex = vm.anim.settingsTab.coerceIn(0, 3),
            onSelect = { vm.anim.settingsTab = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .height(34.dp),
            trackColor = Morandi.panelHi.copy(alpha = 0.55f),
            pillColor = Morandi.panel,
            trackCornerRadius = Theme.corners.md,
            pillCornerRadius = Theme.corners.sm,
            trackPadding = 3.dp,
        ) { idx, isActive ->
            Text(
                text = tabLabels[idx],
                color = if (isActive) Morandi.accent else Morandi.subText,
                fontSize = 11.5.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }

        AnimatedContent(
            targetState = vm.anim.settingsTab.coerceIn(0, 3),
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
            label = "animSettingsTab",
        ) { activeTab ->
            Column(modifier = Modifier.fillMaxWidth()) {
                when (activeTab) {
                    0 -> {
        TimelineWorkflowSettings(vm)

        RevoSectionTitle(text = stringResource(R.string.anim_settings_play), modifier = Modifier.padding(start = 12.dp))

        CompactSettingRow(label = stringResource(R.string.anim_fps)) {
            PaintingIconButton(
                icon = R.drawable.ic_minus,
                description = stringResource(R.string.anim_fps_decrease),
                onClick = { vm.animationSetFramerate(vm.anim.framerate - 1) },
                size = 28.dp,
                iconSize = 14.dp,
            )
            Box(
                modifier = Modifier
                    .width(58.dp)
                    .clip(Theme.cornerShape(7.dp))
                    .clickable { showFpsInput = true }
                    .padding(vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${vm.anim.framerate} fps",
                    color = Morandi.text,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }
            PaintingIconButton(
                icon = R.drawable.ic_plus,
                description = stringResource(R.string.anim_fps_increase),
                onClick = { vm.animationSetFramerate(vm.anim.framerate + 1) },
                size = 28.dp,
                iconSize = 14.dp,
            )
        }

        if (showFpsInput) {
            FpsInputDialog(
                initial = vm.anim.framerate,
                onDismiss = { showFpsInput = false },
                onConfirm = {
                    vm.animationSetFramerate(it)
                    showFpsInput = false
                },
            )
        }

        // 播放模式三段选择器 (循环 / 往返 / 单次)
        CompactSettingRow(label = stringResource(R.string.anim_playback_mode)) {
            val modes = listOf(
                AnimationPlaybackMode.LOOP to stringResource(R.string.anim_mode_loop_short),
                AnimationPlaybackMode.PING_PONG to stringResource(R.string.anim_mode_ping_pong_short),
                AnimationPlaybackMode.ONCE to stringResource(R.string.anim_mode_once_short),
            )
            val selIdx = modes.indexOfFirst { it.first == vm.anim.playbackMode }.coerceAtLeast(0)
            RevoSegmentedBar(
                count = modes.size,
                selectedIndex = selIdx,
                onSelect = { idx -> modes.getOrNull(idx)?.let { vm.animationSetPlaybackMode(it.first) } },
                modifier = Modifier.width(148.dp).height(28.dp),
                trackColor = Morandi.panelHi.copy(alpha = 0.65f),
                pillColor = Morandi.panel,
                trackCornerRadius = Theme.corners.sm,
                pillCornerRadius = Theme.corners.xs,
                trackPadding = 2.dp,
            ) { idx, isActive ->
                Text(
                    text = modes[idx].second,
                    color = if (isActive) Morandi.accent else Morandi.subText,
                    fontSize = 11.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }

        // 自动播放范围开关
        val playStart = vm.playbackStartFrame()
        val playEnd = vm.playbackEndFrame()
        CompactSettingRow(label = stringResource(R.string.anim_auto_range)) {
            RevoSwitch(
                checked = !vm.anim.hasCustomPlaybackRange,
                onCheckedChange = { auto ->
                    if (auto) {
                        vm.animationResetAutoPlaybackRange()
                    } else {
                        vm.animationSetPlaybackRange(playStart, playEnd)
                    }
                },
            )
        }

        // 起始帧 / 结束帧微调器 (1-based 显示)
        CompactSettingRow(label = stringResource(R.string.anim_start_frame)) {
            PaintingIconButton(
                icon = R.drawable.ic_minus,
                description = stringResource(R.string.common_decrease),
                onClick = {
                    val nextStart = (playStart - 1).coerceAtLeast(0)
                    vm.animationSetPlaybackRange(nextStart, playEnd)
                },
                size = 26.dp,
                iconSize = 13.dp,
            )
            Text(
                text = "${playStart + 1}",
                color = Morandi.text,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(36.dp),
            )
            PaintingIconButton(
                icon = R.drawable.ic_plus,
                description = stringResource(R.string.common_increase),
                onClick = {
                    val nextStart = (playStart + 1).coerceAtMost(playEnd)
                    vm.animationSetPlaybackRange(nextStart, playEnd)
                },
                size = 26.dp,
                iconSize = 13.dp,
            )
        }

        CompactSettingRow(label = stringResource(R.string.anim_end_frame)) {
            PaintingIconButton(
                icon = R.drawable.ic_minus,
                description = stringResource(R.string.common_decrease),
                onClick = {
                    val nextEnd = (playEnd - 1).coerceAtLeast(playStart)
                    vm.animationSetPlaybackRange(playStart, nextEnd)
                },
                size = 26.dp,
                iconSize = 13.dp,
            )
            Text(
                text = "${playEnd + 1}",
                color = Morandi.text,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(36.dp),
            )
            PaintingIconButton(
                icon = R.drawable.ic_plus,
                description = stringResource(R.string.common_increase),
                onClick = {
                    vm.animationSetPlaybackRange(playStart, playEnd + 1)
                },
                size = 26.dp,
                iconSize = 13.dp,
            )
        }

        RevoSectionTitle(
            text = stringResource(R.string.anim_settings_display),
            modifier = Modifier.padding(start = 12.dp),
        )

        CompactSettingRow(label = stringResource(R.string.anim_settings_thumbnails)) {
            RevoSwitch(
                checked = vm.anim.showThumbnails,
                onCheckedChange = { vm.anim.showThumbnails = it },
            )
        }

        if (vm.anim.audioClips.isNotEmpty()) {
            var removingAudioName by remember { mutableStateOf<String?>(null) }
            CompactSettingRow(label = stringResource(R.string.anim_settings_audio)) {
                Text(
                    text = pluralStringResource(R.plurals.anim_audio_with_playback, vm.anim.audioClips.size, vm.anim.audioClips.size),
                    color = Morandi.subText,
                    fontSize = 12.sp,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                vm.anim.audioClips.forEach { clip ->
                    val shortName = clip.name.substringAfterLast('/').substringBeforeLast('.').ifBlank { clip.name }
                    val muteInteraction = remember(clip.name) { MutableInteractionSource() }
                    val muteShape = Theme.cornerShape(7.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Theme.cornerShape(8.dp))
                            .background(Morandi.panelHi.copy(alpha = 0.55f))
                            .glassBorder(Theme.cornerShape(8.dp))
                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = shortName,
                            color = if (clip.muted) Morandi.subText.copy(alpha = 0.6f) else Morandi.text,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .pressScale(muteInteraction, pressedScale = 0.93f)
                                .clip(muteShape)
                                .liquidHighlight(muteInteraction, color = if (clip.muted) Morandi.accent else Color.Unspecified, radius = 20.dp)
                                .background(if (clip.muted) Morandi.accent.copy(alpha = 0.22f) else Morandi.panel.copy(alpha = 0.65f))
                                .glassBorder(muteShape)
                                .clickable(interactionSource = muteInteraction, indication = null) {
                                    vm.animationToggleAudioMute(clip.name)
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (clip.muted) {
                                    stringResource(R.string.anim_audio_unmute)
                                } else {
                                    stringResource(R.string.anim_audio_mute)
                                },
                                color = if (clip.muted) Morandi.accent else Morandi.text,
                                fontSize = 11.sp,
                                fontWeight = if (clip.muted) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                        PaintingIconButton(
                            icon = R.drawable.ic_trash,
                            description = stringResource(R.string.anim_audio_remove_confirm),
                            onClick = { removingAudioName = clip.name },
                            tint = Morandi.error,
                            size = 28.dp,
                            iconSize = 14.dp,
                        )
                    }
                }
            }
            removingAudioName?.let { targetName ->
                val targetLabel = targetName.substringAfterLast('/').substringBeforeLast('.').ifBlank { targetName }
                val dlgShape = Theme.cornerShape(16.dp)
                Dialog(onDismissRequest = { removingAudioName = null }) {
                    Column(
                        modifier = Modifier
                            .width(300.dp)
                            .clip(dlgShape)
                            .background(Morandi.panel)
                            .glassBorder(dlgShape)
                            .padding(20.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.anim_audio_remove_title),
                            color = Morandi.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.anim_audio_remove_message, targetLabel),
                            color = Morandi.subText,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            RevoTextButton(onClick = { removingAudioName = null }, contentColor = Morandi.subText) {
                                Text(stringResource(R.string.common_cancel))
                            }
                            Spacer(Modifier.width(8.dp))
                            RevoTextButton(
                                onClick = {
                                    removingAudioName = null
                                    vm.animationRemoveAudio(targetName)
                                },
                                containerColor = Morandi.error,
                                contentColor = Color.White,
                            ) {
                                Text(stringResource(R.string.anim_audio_remove_confirm))
                            }
                        }
                    }
                }
            }
        }
                    }
                    1 -> {
        RevoSectionTitle(text = stringResource(R.string.anim_onion_skin), modifier = Modifier.padding(start = 12.dp))

        CompactSettingRow(label = stringResource(R.string.anim_onion_show)) {
            RevoSwitch(
                checked = vm.anim.onionSkin,
                onCheckedChange = {
                    vm.anim.onionSkin = it
                    vm.animationApplyOnionSkin()
                },
            )
        }

        if (vm.anim.onionSkin) {
            CompactSettingRow(label = stringResource(R.string.anim_onion_keyframes_only)) {
                RevoSwitch(
                    checked = vm.anim.onionKeyframesOnly,
                    onCheckedChange = {
                        vm.anim.onionKeyframesOnly = it
                        vm.animationApplyOnionSkin()
                    },
                )
            }

            CompactSettingRow(label = stringResource(R.string.anim_onion_decay)) {
                val modes = listOf(
                    com.reverie.paint.core.OnionDecayMode.LINEAR to stringResource(R.string.anim_onion_decay_linear_short),
                    com.reverie.paint.core.OnionDecayMode.SMOOTH to stringResource(R.string.anim_onion_decay_smooth_short),
                    com.reverie.paint.core.OnionDecayMode.CONSTANT to stringResource(R.string.anim_onion_decay_constant_short),
                )
                val selIdx = modes.indexOfFirst { it.first == vm.anim.onionDecayMode }.coerceAtLeast(0)
                RevoSegmentedBar(
                    count = modes.size,
                    selectedIndex = selIdx,
                    onSelect = { idx ->
                        modes.getOrNull(idx)?.let { (mode, _) ->
                            vm.anim.onionDecayMode = mode
                            vm.animationApplyOnionSkin()
                        }
                    },
                    modifier = Modifier.width(148.dp).height(28.dp),
                    trackColor = Morandi.panelHi.copy(alpha = 0.65f),
                    pillColor = Morandi.panel,
                    trackCornerRadius = Theme.corners.sm,
                    pillCornerRadius = Theme.corners.xs,
                    trackPadding = 2.dp,
                ) { idx, isActive ->
                    Text(
                        text = modes[idx].second,
                        color = if (isActive) Morandi.accent else Morandi.subText,
                        fontSize = 11.sp,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }

            CompactSettingRow(label = stringResource(R.string.anim_onion_frames_prev_next)) {
                OnionFrameStepper(
                    prefix = stringResource(R.string.anim_onion_prefix_prev),
                    value = vm.anim.onionPrev,
                    onChange = {
                        vm.anim.onionPrev = it
                        vm.animationApplyOnionSkin()
                    },
                )
                Spacer(modifier = Modifier.width(12.dp))
                OnionFrameStepper(
                    prefix = stringResource(R.string.anim_onion_prefix_next),
                    value = vm.anim.onionNext,
                    onChange = {
                        vm.anim.onionNext = it
                        vm.animationApplyOnionSkin()
                    },
                )
            }

            CompactSettingRow(label = stringResource(R.string.layer_opacity)) {
                val pct = (vm.anim.onionOpacity * 100 + 127) / 255
                RevoSlider(
                    value = vm.anim.onionOpacity / 255f,
                    onValueChange = { vm.anim.onionOpacity = (it * 255f).roundToInt().coerceIn(0, 255) },
                    onValueChangeFinished = { vm.animationApplyOnionSkin() },
                    modifier = Modifier.width(150.dp).height(18.dp),
                )
                SliderReadout("$pct%", pct.toFloat(), 0f..100f, "%", 0, Modifier.width(44.dp)) {
                    vm.anim.onionOpacity = (it * 255f / 100f).roundToInt()
                    vm.animationApplyOnionSkin()
                }
            }

            CompactSettingRow(label = stringResource(R.string.anim_onion_tint)) {
                RevoSlider(
                    value = vm.anim.onionTint / 100f,
                    onValueChange = { vm.anim.onionTint = (it * 100f).roundToInt().coerceIn(0, 100) },
                    onValueChangeFinished = { vm.animationApplyOnionSkin() },
                    modifier = Modifier.width(150.dp).height(18.dp),
                )
                SliderReadout(
                    vm.anim.onionTint.toString(), vm.anim.onionTint.toFloat(), 0f..100f,
                    decimals = 0, modifier = Modifier.width(44.dp),
                ) {
                    vm.anim.onionTint = it.toInt()
                    vm.animationApplyOnionSkin()
                }
            }

            CompactSettingRow(label = stringResource(R.string.anim_onion_backward_forward)) {
                OnionColorSwatch(
                    color = Color(vm.anim.onionColorBackward),
                    label = stringResource(R.string.anim_onion_backward_short),
                    onPick = { pickingOnionColor = OnionColorTarget.Backward },
                )
                Spacer(modifier = Modifier.width(12.dp))
                OnionColorSwatch(
                    color = Color(vm.anim.onionColorForward),
                    label = stringResource(R.string.anim_onion_forward_short),
                    onPick = { pickingOnionColor = OnionColorTarget.Forward },
                )
            }
        }

        pickingOnionColor?.let { target ->
            val isBackward = target == OnionColorTarget.Backward
            CompactColorPickerPopup(
                title = if (isBackward) stringResource(R.string.anim_onion_backward_tint_title) else stringResource(R.string.anim_onion_forward_tint_title),
                initialColor = Color(
                    if (isBackward) vm.anim.onionColorBackward else vm.anim.onionColorForward,
                ),
                onColorSelected = { c ->
                    val argb = c.toArgb()
                    if (isBackward) {
                        vm.anim.onionColorBackward = argb
                    } else {
                        vm.anim.onionColorForward = argb
                    }
                    vm.animationApplyOnionSkin()
                    pickingOnionColor = null
                },
                onDismiss = { pickingOnionColor = null },
                vm = vm,
            )
        }

        RevoSectionTitle(
            text = stringResource(R.string.anim_guides_section),
            modifier = Modifier.padding(start = 12.dp),
        )

        CompactSettingRow(label = stringResource(R.string.anim_guides_title)) {
            RevoChip(
                text = if (vm.compositionGuides.isEmpty()) {
                    stringResource(R.string.anim_guides_configure)
                } else {
                    stringResource(R.string.anim_guides_count, vm.compositionGuides.size)
                },
                onClick = { showCompositionGuides = true },
                selected = vm.compositionGuides.isNotEmpty(),
            )
        }

        if (showCompositionGuides) {
            CompositionGuidesDialog(vm = vm, onDismiss = { showCompositionGuides = false })
        }
                    }
                    2 -> {
        RevoSectionTitle(
            text = stringResource(R.string.anim_settings_layers),
            modifier = Modifier.padding(start = 12.dp),
        )

        // 前景 / 背景帧: 作用于**当前图层**, 选中态就是"已经是标记层"。
        // 时间轴轨道头长按菜单里也有同样的入口, 但那个位置没人找得到, 所以这里必须有一份看得见的。
        val curLayer = vm.currentLayerIndex
        val isMarkerBg = curLayer >= 0 && vm.anim.backgroundLayerIndex == curLayer
        val isMarkerFg = curLayer >= 0 && vm.anim.foregroundLayerIndex == curLayer
        CompactSettingRow(label = stringResource(R.string.anim_marker_row)) {
            RevoChip(
                text = stringResource(R.string.anim_marker_badge_background),
                onClick = {
                    if (isMarkerBg) {
                        vm.animationClearLayerMarker(toFront = false)
                    } else {
                        vm.animationSetLayerMarker(curLayer, toFront = false)
                    }
                },
                selected = isMarkerBg,
            )
            Spacer(modifier = Modifier.width(6.dp))
            RevoChip(
                text = stringResource(R.string.anim_marker_badge_foreground),
                onClick = {
                    if (isMarkerFg) {
                        vm.animationClearLayerMarker(toFront = true)
                    } else {
                        vm.animationSetLayerMarker(curLayer, toFront = true)
                    }
                },
                selected = isMarkerFg,
            )
        }

        RevoSectionTitle(
            text = stringResource(R.string.anim_settings_import),
            modifier = Modifier.padding(start = 12.dp),
        )
        TimelineImportRow(vm = vm)
        StoryboardImportButton(vm = vm)
        StoryboardPdfExportButton(vm = vm)

        RevoSectionTitle(text = stringResource(R.string.common_export), modifier = Modifier.padding(start = 12.dp))
        RevoTextButton(
            primary = true,
            onClick = {
                vm.targetSettingsTab = "EXPORT"
                vm.targetExportAnimation = true
                vm.settingsPanelOpen = true
            },
            modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Icon(painterResource(R.drawable.ic_export), null, Modifier.size(16.dp))
            Text(stringResource(R.string.anim_export_chip), fontSize = 12.5.sp)
        }
                    }
                    else -> AnimationCameraContent(vm)
                }
            }
        }
    }
}

@Composable
private fun CompositionGuidesDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val shape = Theme.cornerShape(16.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(shape)
                .background(Morandi.panel)
                .glassBorder(shape)
                .padding(20.dp),
        ) {
            Text(
                text = stringResource(R.string.anim_guides_title),
                color = Morandi.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                CompositionGuide.entries.forEach { guide ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Theme.cornerShape(8.dp))
                            .clickable { vm.toggleCompositionGuide(guide) }
                            .padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = guide in vm.compositionGuides,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = Color(guide.colorArgb),
                                checkmarkColor = Color.White,
                                uncheckedColor = Morandi.subText,
                            ),
                        )
                        Text(
                            text = stringResource(guide.labelRes()),
                            color = Morandi.text,
                            fontSize = 14.sp,
                        )
                    }
                }
                if (CompositionGuide.HORIZON in vm.compositionGuides) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.anim_guide_horizon_position),
                            color = Morandi.text,
                            fontSize = 13.sp,
                        )
                        SliderReadout(
                            "${(vm.compositionHorizon * 100f).roundToInt()}%",
                            vm.compositionHorizon, 0f..1f, "%", fontSize = 13.sp,
                        ) {
                            vm.updateCompositionHorizon(it)
                            vm.persistCompositionGuides()
                        }
                    }
                    RevoSlider(
                        value = vm.compositionHorizon,
                        onValueChange = vm::updateCompositionHorizon,
                        onValueChangeFinished = vm::persistCompositionGuides,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(onClick = onDismiss, primary = true) { Text(stringResource(R.string.anim_guides_done)) }
            }
        }
    }
}

@Composable
internal fun CompactSettingRow(
    label: String,
    trailing: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, color = Morandi.text, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
    }
}

@Composable
internal fun FpsInputDialog(
    initial: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    if (paintNumberPad != null) {
        PaintNumberDialog(
            stringResource(R.string.anim_fps),
            NumberInputSpec(initial.toString(), 1.0..240.0, unit = stringResource(R.string.create_fps_label)),
            onDismiss,
            hint = stringResource(R.string.anim_fps_dialog_hint),
        ) { onConfirm(it.toInt()) }
        return
    }
    var text by remember { mutableStateOf(initial.toString()) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val shape = Theme.cornerShape(16.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(shape)
                .background(Morandi.panel)
                .glassBorder(shape)
                .padding(20.dp),
        ) {
            Text(
                text = stringResource(R.string.anim_fps),
                color = Morandi.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { raw ->
                    text = raw.filter { it.isDigit() }.take(3)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors =
                    androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Morandi.accent,
                        unfocusedBorderColor = Morandi.hairline,
                        focusedContainerColor = Morandi.panelHi.copy(alpha = 0.55f),
                        unfocusedContainerColor = Morandi.panelHi.copy(alpha = 0.55f),
                        cursorColor = Morandi.accent,
                        focusedTextColor = Morandi.text,
                        unfocusedTextColor = Morandi.text,
                    ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.anim_fps_dialog_hint),
                color = Morandi.subText,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(onClick = onDismiss, contentColor = Morandi.subText) {
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        val v = text.toIntOrNull() ?: initial
                        onConfirm(v.coerceIn(1, 240))
                    },
                    primary = true,
                ) {
                    Text(stringResource(R.string.common_confirm))
                }
            }
        }
    }
}

@Composable
internal fun OnionFrameStepper(
    prefix: String,
    value: Int,
    onChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = prefix, color = Morandi.subText, fontSize = 12.sp)
        Spacer(modifier = Modifier.width(2.dp))
        PaintingIconButton(
            icon = R.drawable.ic_minus,
            description = stringResource(R.string.common_decrease),
            onClick = { onChange((value - 1).coerceIn(0, 10)) },
            size = 26.dp,
            iconSize = 13.dp,
        )
        SliderReadout(
            "$value", value.toFloat(), 0f..10f, decimals = 0,
            modifier = Modifier.width(18.dp), fontSize = 13.sp,
        ) { onChange(it.toInt()) }
        PaintingIconButton(
            icon = R.drawable.ic_plus,
            description = stringResource(R.string.common_increase),
            onClick = { onChange((value + 1).coerceIn(0, 10)) },
            size = 26.dp,
            iconSize = 13.dp,
        )
    }
}

internal enum class OnionColorTarget { Backward, Forward }

@Composable
internal fun OnionColorSwatch(
    color: Color,
    label: String,
    onPick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(Theme.cornerShape(7.dp))
            .clickable { onPick() }
            .padding(horizontal = 4.dp, vertical = 3.dp),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(Theme.cornerShape(5.dp))
                .background(color)
                .glassBorder(Theme.cornerShape(5.dp)),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = label, color = Morandi.subText, fontSize = 12.sp)
    }
}

@Composable
internal fun TimelineImportRow(vm: PaintViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var importing by remember { mutableStateOf(false) }

    val imagePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            importing = true
            vm.animationImportImages(uris) {
                importing = false
            }
        }
    }
    val videoPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            importing = true
            vm.animationImportVideo(uri, vm.anim.framerate) {
                importing = false
            }
        }
    }
    val audioPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            val ext = context.contentResolver.getType(uri)
                ?.substringAfter('/')?.takeIf { it.length <= 5 } ?: "bin"
            vm.animationImportAudio(uri, "audio_${System.currentTimeMillis()}.$ext")
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoTextButton(
            contentColor = Morandi.text,
            onClick = { if (!importing) imagePicker.launch(arrayOf("image/*")) },
            enabled = !importing,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.anim_import_images), fontSize = 11.5.sp)
        }
        RevoTextButton(
            contentColor = Morandi.text,
            onClick = { if (!importing) videoPicker.launch("video/*") },
            enabled = !importing,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.anim_import_video), fontSize = 11.5.sp)
        }
        RevoTextButton(
            contentColor = Morandi.text,
            onClick = { if (!importing) audioPicker.launch("audio/*") },
            enabled = !importing,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.anim_import_audio), fontSize = 11.5.sp)
        }
    }
    if (importing) {
        Text(
            text = stringResource(R.string.anim_importing),
            color = Morandi.subText,
            fontSize = 11.5.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
    }
}
