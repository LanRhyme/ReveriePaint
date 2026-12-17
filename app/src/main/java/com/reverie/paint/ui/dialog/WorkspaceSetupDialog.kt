/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.dialog

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.DeviceUtils
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.AppScaleConfig
import com.reverie.paint.model.HomeShaderPerfPolicy
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.components.LiquidSegmentedBar
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.verticalFeatherEdge
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt

/**
 * 首次进入工作区配置弹窗（涵盖全新安装及尚未完成该配置的升级用户）：
 * - 是否开启画室主页（关闭则仅保留画廊 + 设置）
 * - 是否开启动态背景动画（结合硬件分级与短时帧率预检测给出推荐状态）
 * - 全局 UI 缩放与字体缩放（附带实时隔离预览卡片）
 */
@Composable
fun WorkspaceSetupDialog(
    vm: PaintViewModel,
    onComplete: (enableStudioHome: Boolean, enableShader: Boolean, uiScale: Float, fontScale: Float) -> Unit,
) {
    val colors = Theme.current
    val context = LocalContext.current
    val baseDensity = LocalDensity.current

    var enableStudioHome by remember { mutableStateOf(vm.studioHomeVisible) }
    var enableShader by remember {
        mutableStateOf(vm.homeShaderEnabled && vm.homeShaderPrecheckRecommended)
    }
    var userTouchedShader by remember { mutableStateOf(false) }
    var perfSuggestedOff by remember { mutableStateOf(!vm.homeShaderPrecheckRecommended) }

    var draftUiScale by remember { mutableFloatStateOf(vm.appUiScale) }
    var draftFontScale by remember { mutableFloatStateOf(vm.appFontScale) }

    val expectedFrameMs = remember(context) { 1000f / DeviceUtils.displayRefreshRateHz(context) }

    // 轻量启动帧率预检测：仅在硬件初筛通过且用户尚未手动点过开关时采样十余帧
    LaunchedEffect(vm.homeShaderPrecheckRecommended) {
        if (!vm.homeShaderPrecheckRecommended) {
            perfSuggestedOff = true
            if (!userTouchedShader) enableShader = false
            return@LaunchedEffect
        }
        val samples = ArrayList<Float>(14)
        var lastNanos = 0L
        repeat(15) {
            val now = withFrameNanos { it }
            if (lastNanos != 0L) {
                samples.add((now - lastNanos) / 1_000_000f)
            }
            lastNanos = now
        }
        val smooth = HomeShaderPerfPolicy.evaluatePrecheckSamples(samples, expectedFrameMs)
        if (!smooth) {
            perfSuggestedOff = true
            if (!userTouchedShader) {
                enableShader = false
            }
        }
    }

    val scrollState = rememberScrollState()

    ReDialogSurface(
        onDismissRequest = {},
        dismissOnBackdropTap = false,
        modifier = Modifier.safeDrawingPadding(),
        maxWidth = 460.dp,
        containerColor = colors.panel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Give the confirmation button its space before measuring the scrolling settings.
                .weight(1f, fill = false)
                .heightIn(max = 560.dp)
                .verticalFeatherEdge(scrollState)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.workspace_setup_title),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.workspace_setup_subtitle),
                    color = colors.subText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            // 1. 是否开启画室主页
            SetupSectionCard(
                icon = Icons.Rounded.Home,
                title = stringResource(R.string.workspace_setup_home_title),
                subtitle = stringResource(
                    if (enableStudioHome) R.string.workspace_setup_home_desc_on
                    else R.string.workspace_setup_home_desc_off,
                ),
            ) {
                LiquidSegmentedBar(
                    count = 2,
                    selectedIndex = if (enableStudioHome) 0 else 1,
                    onSelect = { idx -> enableStudioHome = (idx == 0) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp),
                    trackColor = colors.panel,
                    pillColor = colors.accent,
                ) { idx, active ->
                    Text(
                        text = stringResource(
                            if (idx == 0) R.string.workspace_setup_home_enable
                            else R.string.workspace_setup_home_hide,
                        ),
                        color = if (active) colors.onAccent else colors.text,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 2. 是否开启背景动画
            SetupSectionCard(
                icon = Icons.Rounded.AutoAwesome,
                title = stringResource(R.string.workspace_setup_shader_title),
                subtitle = stringResource(
                    if (perfSuggestedOff) R.string.workspace_setup_shader_desc_perf_off
                    else R.string.workspace_setup_shader_desc,
                ),
                trailing = {
                    ReSwitch(
                        checked = enableShader,
                        onChecked = { checked ->
                            userTouchedShader = true
                            enableShader = checked
                        },
                    )
                },
            )

            // 3. 软件整体 UI 大小 & 字体大小
            val uiMin = AppScaleConfig.UI_MIN
            val uiMax = AppScaleConfig.UI_MAX
            val fontMin = AppScaleConfig.FONT_MIN
            val fontMax = AppScaleConfig.FONT_MAX

            SetupSectionCard(
                icon = Icons.Rounded.ZoomOutMap,
                title = stringResource(R.string.layout_app_ui_scale_title),
                subtitle = stringResource(R.string.layout_app_ui_scale_desc),
                trailing = {
                    ScaleBadge(
                        text = "${(draftUiScale * 100).roundToInt()}%",
                        canReset = draftUiScale != 1.0f,
                        onReset = { draftUiScale = 1.0f },
                    )
                },
            ) {
                ReSlider(
                    value = draftUiScale,
                    onValue = { raw -> draftUiScale = AppScaleConfig.sanitizeUiScale(raw) },
                    valueRange = uiMin..uiMax,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SetupSectionCard(
                icon = Icons.Rounded.FormatSize,
                title = stringResource(R.string.layout_app_font_scale_title),
                subtitle = stringResource(R.string.layout_app_font_scale_desc),
                trailing = {
                    ScaleBadge(
                        text = "${(draftFontScale * 100).roundToInt()}%",
                        canReset = draftFontScale != 1.0f,
                        onReset = { draftFontScale = 1.0f },
                    )
                },
            ) {
                ReSlider(
                    value = draftFontScale,
                    onValue = { raw -> draftFontScale = AppScaleConfig.sanitizeFontScale(raw) },
                    valueRange = fontMin..fontMax,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 4. UI / 字体缩放实时隔离预览（不跳动滑块本身）
            val previewScaleSpec = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                snap<Float>()
            } else {
                spring(
                    dampingRatio = 0.90f,
                    stiffness = if (Motion.currentSpeed == UiAnimationSpeed.FAST) 1200f else 420f,
                    visibilityThreshold = 0.0005f,
                )
            }
            val factorUi by animateFloatAsState(
                targetValue = draftUiScale / vm.appUiScale.coerceAtLeast(0.5f),
                animationSpec = previewScaleSpec,
                label = "PreviewUiScaleAnim",
            )
            val factorFont by animateFloatAsState(
                targetValue = draftFontScale / vm.appFontScale.coerceAtLeast(0.5f),
                animationSpec = previewScaleSpec,
                label = "PreviewFontScaleAnim",
            )
            val previewDensity = remember(baseDensity, factorUi, factorFont) {
                Density(
                    density = baseDensity.density * factorUi,
                    fontScale = baseDensity.fontScale * factorFont,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .background(colors.bg.copy(alpha = 0.72f))
                    .border(0.75.dp, colors.hairline, RoundedCornerShape(Theme.corners.md))
                    .padding(12.dp),
            ) {
                CompositionLocalProvider(LocalDensity provides previewDensity) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(Theme.corners.sm))
                                .background(colors.accent.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Aa",
                                color = colors.accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.workspace_setup_preview_title),
                                color = colors.text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.workspace_setup_preview_body),
                                color = colors.subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.workspace_setup_footer_hint),
                color = colors.subText,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        ReTextButton(
            text = stringResource(R.string.workspace_setup_confirm),
            onClick = {
                onComplete(enableStudioHome, enableShader, draftUiScale, draftFontScale)
            },
            primary = true,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        )
    }
}

@Composable
private fun SetupSectionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = Theme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.panel))
            .background(colors.panelHi.copy(alpha = 0.65f))
            .border(0.75.dp, colors.hairline, RoundedCornerShape(Theme.corners.panel))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    color = colors.subText,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        if (content != null) {
            content()
        }
    }
}

@Composable
private fun ScaleBadge(
    text: String,
    canReset: Boolean,
    onReset: () -> Unit,
) {
    val colors = Theme.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (canReset) {
            Text(
                text = stringResource(R.string.workspace_setup_reset_scale),
                color = colors.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(Theme.corners.xs))
                    .clickable(onClick = onReset)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(Theme.corners.xs))
                .background(colors.panel)
                .padding(horizontal = 7.dp, vertical = 3.dp),
        ) {
            Text(
                text = text,
                color = colors.text,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
