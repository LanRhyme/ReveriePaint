/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import com.reverie.paint.ui.components.SliderReadout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.toggleDrawingGuideLines
import com.reverie.paint.model.AssistedDrawingGeometry
import com.reverie.paint.model.FISHEYE_SNAP_CENTER_RAY
import com.reverie.paint.model.FISHEYE_SNAP_CURVES
import com.reverie.paint.model.FisheyeGuideGeometry
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.SYMMETRY_RAY_COUNT_MAX
import com.reverie.paint.model.SYMMETRY_RAY_COUNT_MIN
import com.reverie.paint.model.SymmetryType
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import androidx.compose.ui.res.pluralStringResource
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider

/**
 * 绘图辅助中心 Tab 枚举
 */
enum class AssistCenterTab {
    GUIDES,
    QUICK_SHAPE,
}

/**
 * 绘图辅助与参考线控制面板 (Procreate Drawing Guides & Assist)
 */
@Composable
fun DrawingGuidePanel(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    hazeState: HazeState? = null,
) {
    val guide = vm.drawingGuide
    val panelShape = Theme.cornerShape(16.dp)

    // 状态记忆：最后一次浏览的 Tab
    var selectedTab by rememberSaveable { mutableStateOf(AssistCenterTab.GUIDES) }

    Box(
        modifier = modifier
            .width(328.dp)
            // 前缓冲 setZOrderOnTop: 必须登记槽位, 贴墨时 clipOutUi 挖孔露出本面板, 否则按住会盖住辅助设置窗。
            .reportUiSlot(vm, UiPanelSlot.DRAWING_GUIDE_PANEL)
            .clip(panelShape)
            .evadablePanelSurface(
                vm = vm,
                slot = UiPanelSlot.DRAWING_GUIDE_PANEL,
                shape = panelShape,
                baseOpacity = vm.popupPanelOpacity,
                hazeState = hazeState,
            )
            .evadablePanelContent(vm, UiPanelSlot.DRAWING_GUIDE_PANEL)
            .padding(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header 标题栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_grid),
                        contentDescription = null,
                        tint = Morandi.accent,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.guide_title),
                        color = Morandi.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Morandi.panelHi.copy(alpha = 0.6f))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✕", color = Morandi.subText, fontSize = 12.sp)
                }
            }

            // 双 Tab 导航栏：空间参考线 vs 速创形状
            AssistCenterTabBar(
                currentTab = selectedTab,
                onTabSelected = { selectedTab = it },
            )

            if (selectedTab == AssistCenterTab.GUIDES) {
                // 显式 5 档模式选择器（包含“关闭”，不再依赖隐式反选）
                SegmentedModeSelector(
                    currentMode = guide.mode,
                    onSelectMode = { targetMode ->
                        if (targetMode == guide.mode) return@SegmentedModeSelector
                        if (targetMode == GuideMode.OFF) {
                            vm.drawingGuide = guide.copy(mode = GuideMode.OFF, assistedDrawing = false)
                        } else {
                            val pts = if (guide.perspectiveVanishingPoints.isEmpty()) {
                                listOf(Point2D(vm.docWidth * 0.5f, vm.docHeight * 0.35f))
                            } else guide.perspectiveVanishingPoints
                            val keepAssist = if (targetMode == GuideMode.PERSPECTIVE && guide.perspective3d) {
                                false
                            } else {
                                guide.assistedDrawing
                            }
                            vm.drawingGuide = guide.copy(
                                mode = targetMode,
                                assistedDrawing = keepAssist,
                                perspectiveVanishingPoints = pts,
                            )
                        }
                    },
                )

                if (guide.mode != GuideMode.OFF) {
                    // 双胶囊快捷控制行：显隐参考线 + 辅助吸附（保持双列稳定不跳动）
                    val canAssist = guide.mode != GuideMode.PERSPECTIVE || !guide.perspective3d
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GuideQuickPill(
                            iconRes = if (vm.drawingGuideLinesVisible) R.drawable.ic_eye else R.drawable.ic_eye_off,
                            label = stringResource(
                                if (vm.drawingGuideLinesVisible) R.string.guide_pill_lines_visible
                                else R.string.guide_pill_lines_hidden,
                            ),
                            active = vm.drawingGuideLinesVisible,
                            onClick = { vm.toggleDrawingGuideLines() },
                            modifier = Modifier.weight(1f),
                        )
                        GuideQuickPill(
                            iconRes = R.drawable.ic_check,
                            label = stringResource(
                                if (canAssist && guide.assistedDrawing) R.string.guide_pill_assisted_on
                                else R.string.guide_pill_assisted_off,
                            ),
                            active = canAssist && guide.assistedDrawing,
                            enabled = canAssist,
                            onClick = {
                                if (canAssist) {
                                    vm.drawingGuide = guide.copy(assistedDrawing = !guide.assistedDrawing)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    when (guide.mode) {
                        GuideMode.PERSPECTIVE -> PerspectiveGuideControls(vm)
                        GuideMode.SYMMETRY -> SymmetryGuideControls(vm)
                        GuideMode.GRID_2D, GuideMode.ISOMETRIC -> GridGuideControls(vm)
                        GuideMode.OFF -> Unit
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Theme.cornerShape(10.dp))
                            .background(Morandi.panelHi.copy(alpha = 0.55f))
                            .padding(vertical = 12.dp, horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.guide_inactive_hint),
                            color = Morandi.subText,
                            fontSize = 11.5.sp,
                        )
                    }
                }
            } else {
                QuickShapeTabContent(vm = vm)
            }
        }
    }
}

@Composable
private fun PerspectiveGuideControls(vm: PaintViewModel) {
    val guide = vm.drawingGuide
    val currentSubMode = when {
        guide.perspectiveFisheye -> PerspectiveSubMode.FISHEYE
        guide.perspective3d -> PerspectiveSubMode.SPACE_3D
        else -> PerspectiveSubMode.VANISHING
    }

    PerspectiveSubModeSelector(
        currentMode = currentSubMode,
        onSelect = { selected ->
            when (selected) {
                PerspectiveSubMode.SPACE_3D -> vm.drawingGuide = guide.copy(
                    perspective3d = true,
                    perspectiveFisheye = false,
                    assistedDrawing = false,
                )
                PerspectiveSubMode.VANISHING -> vm.drawingGuide = guide.copy(
                    perspective3d = false,
                    perspectiveFisheye = false,
                )
                PerspectiveSubMode.FISHEYE -> vm.drawingGuide = guide.copy(
                    perspective3d = false,
                    perspectiveFisheye = true,
                )
            }
        },
    )

    when (currentSubMode) {
        PerspectiveSubMode.SPACE_3D -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactToggleChip(
                    label = stringResource(R.string.guide_perspective_ground),
                    selected = guide.perspectiveShowGround,
                    onClick = { vm.drawingGuide = guide.copy(perspectiveShowGround = !guide.perspectiveShowGround) },
                    modifier = Modifier.weight(1f),
                )
                CompactToggleChip(
                    label = stringResource(R.string.guide_perspective_cube),
                    selected = guide.perspectiveShowCube,
                    onClick = { vm.drawingGuide = guide.copy(perspectiveShowCube = !guide.perspectiveShowCube) },
                    modifier = Modifier.weight(1f),
                )
            }

            GuideSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(R.string.guide_perspective_pitch),
                        valueText = "${guide.perspectivePitchDeg.roundToInt()}°",
                        range = -85f..85f,
                        value = guide.perspectivePitchDeg,
                        onValue = { vm.drawingGuide = guide.copy(perspectivePitchDeg = it) },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(R.string.guide_perspective_yaw),
                        valueText = "${guide.perspectiveYawDeg.roundToInt()}°",
                        range = -180f..180f,
                        value = guide.perspectiveYawDeg,
                        onValue = { vm.drawingGuide = guide.copy(perspectiveYawDeg = it) },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(R.string.guide_perspective_roll),
                        valueText = "${guide.perspectiveRollDeg.roundToInt()}°",
                        range = -90f..90f,
                        value = guide.perspectiveRollDeg,
                        onValue = { vm.drawingGuide = guide.copy(perspectiveRollDeg = it) },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(R.string.guide_perspective_fov),
                        valueText = "${guide.perspectiveFovDeg.roundToInt()}°",
                        range = 20f..110f,
                        value = guide.perspectiveFovDeg,
                        onValue = { vm.drawingGuide = guide.copy(perspectiveFovDeg = it) },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(R.string.guide_perspective_grid_div),
                        valueText = "${guide.perspectiveGridDensity}",
                        range = 4f..24f,
                        value = guide.perspectiveGridDensity.toFloat(),
                        onValue = { vm.drawingGuide = guide.copy(perspectiveGridDensity = it.roundToInt()) },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(R.string.guide_line_opacity),
                        valueText = "${(guide.opacity * 100f).roundToInt()}%",
                        range = 0.1f..1f,
                        value = guide.opacity,
                        onValue = { vm.drawingGuide = guide.copy(opacity = it) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        PerspectiveSubMode.VANISHING -> {
            SegmentedOptionSelector(
                options = listOf(
                    1 to stringResource(R.string.guide_perspective_1pt),
                    2 to stringResource(R.string.guide_perspective_2pt),
                    3 to stringResource(R.string.guide_perspective_3pt),
                ),
                selectedKey = guide.perspectiveVanishingPoints.size.coerceIn(1, 3),
                onSelect = { cnt ->
                    val pts = when (cnt) {
                        1 -> listOf(Point2D(vm.docWidth * 0.5f, vm.docHeight * 0.35f))
                        2 -> listOf(
                            Point2D(vm.docWidth * 0.1f, vm.docHeight * 0.38f),
                            Point2D(vm.docWidth * 0.9f, vm.docHeight * 0.38f),
                        )
                        else -> listOf(
                            Point2D(vm.docWidth * 0.15f, vm.docHeight * 0.35f),
                            Point2D(vm.docWidth * 0.85f, vm.docHeight * 0.35f),
                            Point2D(vm.docWidth * 0.5f, vm.docHeight * 0.95f),
                        )
                    }
                    vm.drawingGuide = guide.copy(perspectiveVanishingPoints = pts)
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactSliderItem(
                    label = stringResource(R.string.guide_perspective_ray_density),
                    valueText = "${guide.perspectiveRayCount}",
                    range = 2f..96f,
                    value = guide.perspectiveRayCount.toFloat(),
                    onValue = { vm.drawingGuide = guide.copy(perspectiveRayCount = it.roundToInt()) },
                    modifier = Modifier.weight(1f),
                )
                CompactSliderItem(
                    label = stringResource(R.string.guide_line_opacity),
                    valueText = "${(guide.opacity * 100f).roundToInt()}%",
                    range = 0.1f..1f,
                    value = guide.opacity,
                    onValue = { vm.drawingGuide = guide.copy(opacity = it) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        PerspectiveSubMode.FISHEYE -> {
            GuideSectionCard(
                headerTitle = stringResource(R.string.guide_fisheye_hint),
                resetLabel = stringResource(R.string.guide_fisheye_reset),
                onReset = {
                    vm.drawingGuide = guide.copy(
                        fisheyeCenterX = 0.5f,
                        fisheyeCenterY = 0.5f,
                        fisheyeRadius = 0.42f,
                    )
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(R.string.guide_fisheye_horizontal_count),
                        valueText = "${guide.fisheyeHorizontalCount.coerceIn(5, 25) or 1}",
                        range = 5f..25f,
                        value = guide.fisheyeHorizontalCount.toFloat(),
                        onValue = {
                            vm.drawingGuide = guide.copy(
                                fisheyeHorizontalCount = FisheyeGuideGeometry.normalizeCurveCount(it.roundToInt()),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(R.string.guide_fisheye_vertical_count),
                        valueText = "${guide.fisheyeVerticalCount.coerceIn(5, 25) or 1}",
                        range = 5f..25f,
                        value = guide.fisheyeVerticalCount.toFloat(),
                        onValue = {
                            vm.drawingGuide = guide.copy(
                                fisheyeVerticalCount = FisheyeGuideGeometry.normalizeCurveCount(it.roundToInt()),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    stringResource(R.string.guide_fisheye_snap_target),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                )
                SegmentedOptionSelector(
                    options = listOf(
                        FISHEYE_SNAP_CURVES to stringResource(R.string.guide_fisheye_snap_curves),
                        FISHEYE_SNAP_CENTER_RAY to stringResource(R.string.guide_fisheye_snap_ray),
                    ),
                    selectedKey = guide.fisheyeSnapTarget.takeIf { it == FISHEYE_SNAP_CENTER_RAY } ?: FISHEYE_SNAP_CURVES,
                    onSelect = { vm.drawingGuide = guide.copy(fisheyeSnapTarget = it) },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(R.string.guide_fisheye_ray_count),
                        valueText = "${guide.fisheyeRayCount.coerceIn(4, 48)}",
                        range = 4f..48f,
                        value = guide.fisheyeRayCount.toFloat(),
                        onValue = {
                            vm.drawingGuide = guide.copy(fisheyeRayCount = it.roundToInt().coerceIn(4, 48))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(R.string.guide_line_opacity),
                        valueText = "${(guide.opacity * 100f).roundToInt()}%",
                        range = 0.1f..1f,
                        value = guide.opacity,
                        onValue = { vm.drawingGuide = guide.copy(opacity = it) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SymmetryGuideControls(vm: PaintViewModel) {
    val guide = vm.drawingGuide

    SegmentedOptionSelector(
        options = listOf(
            SymmetryType.VERTICAL to stringResource(R.string.guide_symmetry_vertical),
            SymmetryType.HORIZONTAL to stringResource(R.string.guide_symmetry_horizontal),
            SymmetryType.ROTATIONAL to stringResource(R.string.guide_symmetry_rotational),
            SymmetryType.KALEIDOSCOPE to stringResource(R.string.guide_symmetry_kaleidoscope),
        ),
        selectedKey = guide.symmetryType,
        onSelect = { vm.drawingGuide = guide.copy(symmetryType = it) },
    )

    if (guide.symmetryType == SymmetryType.ROTATIONAL || guide.symmetryType == SymmetryType.KALEIDOSCOPE) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Theme.cornerShape(10.dp))
                .background(Morandi.panelHi.copy(alpha = 0.65f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.guide_symmetry_rays),
                    color = Morandi.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                val raysText = if (guide.symmetryType == SymmetryType.ROTATIONAL) {
                    stringResource(R.string.guide_symmetry_rays_rotational_format, guide.symmetryRayCount)
                } else {
                    pluralStringResource(R.plurals.guide_symmetry_rays_mirrored_format, guide.symmetryRayCount, guide.symmetryRayCount, guide.symmetryRayCount * 2)
                }
                SliderReadout(
                    raysText, guide.symmetryRayCount.toFloat(),
                    SYMMETRY_RAY_COUNT_MIN.toFloat()..SYMMETRY_RAY_COUNT_MAX.toFloat(), decimals = 0,
                ) { vm.drawingGuide = guide.copy(symmetryRayCount = it.roundToInt()) }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(2, 3, 4, 5, 6, 8, 12, 16).forEach { presetRays ->
                    val isSelected = guide.symmetryRayCount == presetRays
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Theme.cornerShape(6.dp))
                            .background(if (isSelected) Morandi.accent else Morandi.panel.copy(alpha = 0.65f))
                            .clickable {
                                vm.drawingGuide = guide.copy(symmetryRayCount = presetRays)
                            }
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$presetRays",
                            color = if (isSelected) Morandi.onAccent else Morandi.text,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Morandi.panel)
                        .clickable {
                            val next = (guide.symmetryRayCount - 1).coerceAtLeast(SYMMETRY_RAY_COUNT_MIN)
                            vm.drawingGuide = guide.copy(symmetryRayCount = next)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("-", color = Morandi.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                val span = (SYMMETRY_RAY_COUNT_MAX - SYMMETRY_RAY_COUNT_MIN).toFloat()
                val minRays = SYMMETRY_RAY_COUNT_MIN.toFloat()
                RevoSlider(
                    value = ((guide.symmetryRayCount - minRays) / span).coerceIn(0f, 1f),
                    onValueChange = { frac ->
                        val newRays = (minRays + frac * span).roundToInt().coerceIn(
                            SYMMETRY_RAY_COUNT_MIN,
                            SYMMETRY_RAY_COUNT_MAX,
                        )
                        vm.drawingGuide = guide.copy(symmetryRayCount = newRays)
                    },
                    modifier = Modifier.weight(1f).height(20.dp),
                )

                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Morandi.panel)
                        .clickable {
                            val next = (guide.symmetryRayCount + 1).coerceAtMost(SYMMETRY_RAY_COUNT_MAX)
                            vm.drawingGuide = guide.copy(symmetryRayCount = next)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", color = Morandi.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    val normSymDeg = ((guide.symmetryRotationDeg % 180f + 180f) % 180f)
    GuideSectionCard(
        headerTitle = stringResource(R.string.guide_symmetry_center),
        resetLabel = stringResource(R.string.guide_symmetry_reset_center),
        onReset = {
            vm.drawingGuide = guide.copy(
                symmetryCenterX = 0.5f,
                symmetryCenterY = 0.5f,
                symmetryRotationDeg = 0f,
            )
        },
    ) {
        AnglePresetRow(
            presets = listOf(0, 45, 90, 135),
            currentDeg = normSymDeg.roundToInt(),
            onSelect = { vm.drawingGuide = guide.copy(symmetryRotationDeg = it.toFloat()) },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactSliderItem(
                label = stringResource(R.string.guide_symmetry_rotation),
                valueText = "${normSymDeg.roundToInt()}°",
                range = 0f..180f,
                value = normSymDeg,
                onValue = { vm.drawingGuide = guide.copy(symmetryRotationDeg = it) },
                modifier = Modifier.weight(1f),
            )
            CompactSliderItem(
                label = stringResource(R.string.guide_line_opacity),
                valueText = "${(guide.opacity * 100f).roundToInt()}%",
                range = 0.1f..1f,
                value = guide.opacity,
                onValue = { vm.drawingGuide = guide.copy(opacity = it) },
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactSliderItem(
                label = stringResource(R.string.guide_symmetry_center_x),
                valueText = "${(guide.symmetryCenterX * 100f).roundToInt()}%",
                range = 0.05f..0.95f,
                value = guide.symmetryCenterX,
                onValue = { vm.drawingGuide = guide.copy(symmetryCenterX = it) },
                modifier = Modifier.weight(1f),
            )
            CompactSliderItem(
                label = stringResource(R.string.guide_symmetry_center_y),
                valueText = "${(guide.symmetryCenterY * 100f).roundToInt()}%",
                range = 0.05f..0.95f,
                value = guide.symmetryCenterY,
                onValue = { vm.drawingGuide = guide.copy(symmetryCenterY = it) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun GridGuideControls(vm: PaintViewModel) {
    val guide = vm.drawingGuide
    val normRotDeg = AssistedDrawingGeometry.normalizeGridRotationDeg(guide.gridRotationDeg)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompactSliderItem(
            label = stringResource(R.string.guide_grid_size),
            valueText = "${guide.gridSize.roundToInt()}px",
            range = 16f..240f,
            value = guide.gridSize,
            onValue = { vm.drawingGuide = guide.copy(gridSize = it) },
            modifier = Modifier.weight(1f),
        )
        CompactSliderItem(
            label = stringResource(R.string.guide_line_opacity),
            valueText = "${(guide.opacity * 100f).roundToInt()}%",
            range = 0.1f..1f,
            value = guide.opacity,
            onValue = { vm.drawingGuide = guide.copy(opacity = it) },
            modifier = Modifier.weight(1f),
        )
    }

    GuideSectionCard(
        headerTitle = stringResource(R.string.guide_grid_rotation),
        resetLabel = stringResource(R.string.guide_grid_reset),
        onReset = {
            vm.drawingGuide = guide.copy(
                gridOffsetX = 0.5f,
                gridOffsetY = 0.5f,
                gridRotationDeg = 0f,
            )
        },
    ) {
        AnglePresetRow(
            presets = listOf(0, 30, 45, 60),
            currentDeg = normRotDeg.roundToInt(),
            onSelect = { vm.drawingGuide = guide.copy(gridRotationDeg = it.toFloat()) },
        )

        CompactSliderItem(
            label = stringResource(R.string.guide_grid_rotation),
            valueText = "${normRotDeg.roundToInt()}°",
            range = 0f..180f,
            value = normRotDeg,
            onValue = {
                vm.drawingGuide = guide.copy(
                    gridRotationDeg = AssistedDrawingGeometry.normalizeGridRotationDeg(it),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactSliderItem(
                label = stringResource(R.string.guide_grid_offset_x),
                valueText = "${(guide.gridOffsetX * 100f).roundToInt()}%",
                range = 0f..1f,
                value = guide.gridOffsetX,
                onValue = { vm.drawingGuide = guide.copy(gridOffsetX = it) },
                modifier = Modifier.weight(1f),
            )
            CompactSliderItem(
                label = stringResource(R.string.guide_grid_offset_y),
                valueText = "${(guide.gridOffsetY * 100f).roundToInt()}%",
                range = 0f..1f,
                value = guide.gridOffsetY,
                onValue = { vm.drawingGuide = guide.copy(gridOffsetY = it) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 分组卡片容器，可选带标题与右侧统一风格重置按钮
 */
@Composable
private fun GuideSectionCard(
    headerTitle: String? = null,
    resetLabel: String? = null,
    onReset: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(12.dp))
            .background(Morandi.panelHi.copy(alpha = 0.38f))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (headerTitle != null || (resetLabel != null && onReset != null)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = headerTitle.orEmpty(),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (resetLabel != null && onReset != null) {
                    Text(
                        text = resetLabel,
                        color = Morandi.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(Theme.cornerShape(6.dp))
                            .background(Morandi.accent.copy(alpha = 0.12f))
                            .clickable(onClick = onReset)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
        content()
    }
}

/**
 * 角度快捷预设行：仅当当前角度精确命中预设值时高亮，避免滑块拖到任意角度时误高亮 0°
 */
@Composable
private fun AnglePresetRow(
    presets: List<Int>,
    currentDeg: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (deg in presets) {
            val selected = currentDeg == deg
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(Theme.cornerShape(8.dp))
                    .background(if (selected) Morandi.accent else Morandi.panelHi.copy(alpha = 0.65f))
                    .clickable { onSelect(deg) }
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${deg}°",
                    color = if (selected) Morandi.onAccent else Morandi.text,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 绘图辅助中心双 Tab 切换胶囊条
 */
@Composable
private fun AssistCenterTabBar(
    currentTab: AssistCenterTab,
    onTabSelected: (AssistCenterTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(10.dp))
            .background(Morandi.panelHi.copy(alpha = 0.70f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val tabs = listOf(
            AssistCenterTab.GUIDES to Pair(R.drawable.ic_grid, R.string.guide_tab_spatial),
            AssistCenterTab.QUICK_SHAPE to Pair(R.drawable.ic_shapes, R.string.guide_tab_quickshape),
        )

        for ((tab, resPair) in tabs) {
            val (iconRes, textRes) = resPair
            val isSelected = currentTab == tab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(Theme.cornerShape(8.dp))
                    .background(if (isSelected) Morandi.accent else Color.Transparent)
                    .clickable { onTabSelected(tab) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = if (isSelected) Morandi.onAccent else Morandi.subText,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(textRes),
                        color = if (isSelected) Morandi.onAccent else Morandi.text,
                        fontSize = 11.5.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/**
 * 紧凑型胶囊药丸 (显隐 / 吸附等核心状态快速切换)
 */
@Composable
private fun GuideQuickPill(
    iconRes: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.42f)
            .clip(Theme.cornerShape(8.dp))
            .background(if (active) Morandi.accent.copy(alpha = 0.22f) else Morandi.panelHi.copy(alpha = 0.55f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = if (active) Morandi.accent else Morandi.subText,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                color = if (active) Morandi.accent else Morandi.text,
                fontSize = 11.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

/**
 * 显式 5 档模式选择器（关闭 / 2D网格 / 等轴测 / 透视 / 对称）
 */
@Composable
private fun SegmentedModeSelector(
    currentMode: GuideMode,
    onSelectMode: (GuideMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = GuideMode.entries.map { it to stringResource(it.labelRes()) }
    val selectedIdx = modes.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = modes.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> modes.getOrNull(idx)?.let { onSelectMode(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp),
        trackColor = Morandi.panelHi.copy(alpha = 0.70f),
        pillColor = Morandi.accent,
        trackCornerRadius = Theme.corners.md,
        pillCornerRadius = Theme.corners.sm,
        trackPadding = 3.dp,
    ) { idx, isActive ->
        Text(
            text = modes[idx].second,
            color = if (isActive) Morandi.onAccent else Morandi.text,
            fontSize = 10.5.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

private enum class PerspectiveSubMode {
    SPACE_3D,
    VANISHING,
    FISHEYE,
}

/**
 * 透视子模式胶囊分段器 (3D 空间网格 / 传统灭点射线 / 鱼眼透视)
 */
@Composable
private fun PerspectiveSubModeSelector(
    currentMode: PerspectiveSubMode,
    onSelect: (PerspectiveSubMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(
        PerspectiveSubMode.SPACE_3D to stringResource(R.string.guide_perspective_mode_3d),
        PerspectiveSubMode.VANISHING to stringResource(R.string.guide_perspective_mode_vanish),
        PerspectiveSubMode.FISHEYE to stringResource(R.string.guide_perspective_fisheye),
    )
    val selectedIdx = options.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = options.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> options.getOrNull(idx)?.let { onSelect(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp),
        trackColor = Morandi.panelHi.copy(alpha = 0.65f),
        pillColor = Morandi.accent.copy(alpha = 0.9f),
        trackCornerRadius = Theme.corners.md,
        pillCornerRadius = Theme.corners.sm,
        trackPadding = 3.dp,
    ) { idx, isActive ->
        Text(
            text = options[idx].second,
            color = if (isActive) Morandi.onAccent else Morandi.text,
            fontSize = 11.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * 通用分段选择器
 */
@Composable
private fun <T> SegmentedOptionSelector(
    options: List<Pair<T, String>>,
    selectedKey: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedIdx = options.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = options.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> options.getOrNull(idx)?.let { onSelect(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp),
        trackColor = Morandi.panelHi.copy(alpha = 0.65f),
        pillColor = Morandi.accent.copy(alpha = 0.9f),
        trackCornerRadius = Theme.corners.md,
        pillCornerRadius = Theme.corners.sm,
        trackPadding = 3.dp,
    ) { idx, isActive ->
        Text(
            text = options[idx].second,
            color = if (isActive) Morandi.onAccent else Morandi.text,
            fontSize = 11.5.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * 紧凑型开关药丸
 */
@Composable
private fun CompactToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(Theme.cornerShape(8.dp))
            .background(if (selected) Morandi.accent.copy(alpha = 0.22f) else Morandi.panelHi.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = Morandi.accent,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = label,
                color = if (selected) Morandi.accent else Morandi.text,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

/**
 * 紧凑卡片式滑块项 (上排标签+数值，下排滑轨，两列并排布局友好)
 */
@Composable
private fun CompactSliderItem(
    label: String,
    valueText: String,
    range: ClosedFloatingPointRange<Float>,
    value: Float,
    onValue: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val span = maxOf(0.001f, range.endInclusive - range.start)
    Column(
        modifier = modifier
            .clip(Theme.cornerShape(10.dp))
            .background(Morandi.panelHi.copy(alpha = 0.65f))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = Morandi.subText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            val unit = when {
                valueText.endsWith("%") -> "%"
                valueText.endsWith("°") -> "°"
                valueText.endsWith("px") -> "px"
                else -> ""
            }
            SliderReadout(
                valueText, value, range, unit, decimals = if (unit.isEmpty()) 0 else 2,
                fontSize = 11.sp, onConfirm = onValue,
            )
        }
        RevoSlider(
            value = ((value - range.start) / span).coerceIn(0f, 1f),
            onValueChange = { frac -> onValue(range.start + frac * span) },
            modifier = Modifier.fillMaxWidth().height(20.dp),
        )
    }
}
