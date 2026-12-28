// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.*
import com.reverie.paint.studio.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTheme

private enum class AssistCenterTab { GUIDES, QUICK_SHAPE }

@Composable
fun PaintingGuideContent(
    guide: DrawingGuideConfig,
    width: Int,
    height: Int,
    linesVisible: Boolean,
    onGuide: (DrawingGuideConfig) -> Unit,
    onToggleLines: () -> Unit,
    onDismiss: () -> Unit,
    space3d: Boolean = false,
    curveCount: ((Int) -> Int)? = null,
    quickShape: @Composable () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableStateOf(AssistCenterTab.GUIDES) }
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
                    painter = painterResource(Res.drawable.ic_grid),
                    contentDescription = null,
                    tint = RevoTheme.colors.accent,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(Res.string.guide_title),
                    color = RevoTheme.colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(RevoTheme.colors.panelHi.copy(alpha = 0.6f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text("✕", color = RevoTheme.colors.subText, fontSize = 12.sp)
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
                        onGuide(guide.copy(mode = GuideMode.OFF, assistedDrawing = false))
                    } else {
                        val pts = if (guide.perspectiveVanishingPoints.isEmpty()) {
                            listOf(Point2D(width * 0.5f, height * 0.35f))
                        } else guide.perspectiveVanishingPoints
                        val keepAssist = if (targetMode == GuideMode.PERSPECTIVE && guide.perspective3d) {
                            false
                        } else {
                            guide.assistedDrawing
                        }
                        onGuide(guide.copy(
                            mode = targetMode,
                            assistedDrawing = keepAssist,
                            perspectiveVanishingPoints = pts,
                        ))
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
                        iconRes = if (linesVisible) Res.drawable.ic_eye else Res.drawable.ic_eye_off,
                        label = stringResource(
                            if (linesVisible) Res.string.guide_pill_lines_visible
                            else Res.string.guide_pill_lines_hidden,
                        ),
                        active = linesVisible,
                        onClick = { onToggleLines() },
                        modifier = Modifier.weight(1f),
                    )
                    GuideQuickPill(
                        iconRes = Res.drawable.ic_check,
                        label = stringResource(
                            if (canAssist && guide.assistedDrawing) Res.string.guide_pill_assisted_on
                            else Res.string.guide_pill_assisted_off,
                        ),
                        active = canAssist && guide.assistedDrawing,
                        enabled = canAssist,
                        onClick = {
                            if (canAssist) {
                                onGuide(guide.copy(assistedDrawing = !guide.assistedDrawing))
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                when (guide.mode) {
                    GuideMode.PERSPECTIVE ->
                        PerspectiveGuideControls(guide, onGuide, width, height, space3d, curveCount)
                    GuideMode.SYMMETRY -> SymmetryGuideControls(guide, onGuide)
                    GuideMode.GRID_2D, GuideMode.ISOMETRIC -> GridGuideControls(guide, onGuide)
                    GuideMode.OFF -> Unit
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(RevoTheme.corners.md))
                        .background(RevoTheme.colors.panelHi.copy(alpha = 0.55f))
                        .padding(vertical = 12.dp, horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.guide_inactive_hint),
                        color = RevoTheme.colors.subText,
                        fontSize = 11.5.sp,
                    )
                }
            }
        } else {
            quickShape()
        }
    }
}

@Composable
private fun PerspectiveGuideControls(
    guide: DrawingGuideConfig, onGuide: (DrawingGuideConfig) -> Unit, width: Int, height: Int,
    space3d: Boolean, curveCount: ((Int) -> Int)?,
) {
    val currentSubMode = when {
        curveCount != null && guide.perspectiveFisheye -> PerspectiveSubMode.FISHEYE
        space3d && guide.perspective3d -> PerspectiveSubMode.SPACE_3D
        else -> PerspectiveSubMode.VANISHING
    }

    if (space3d || curveCount != null) PerspectiveSubModeSelector(
        currentMode = currentSubMode, space3d = space3d, fisheye = curveCount != null,
        onSelect = { selected ->
            when (selected) {
                PerspectiveSubMode.SPACE_3D -> onGuide(guide.copy(
                    perspective3d = true,
                    perspectiveFisheye = false,
                    assistedDrawing = false,
                ))
                PerspectiveSubMode.VANISHING -> onGuide(guide.copy(
                    perspective3d = false,
                    perspectiveFisheye = false,
                ))
                PerspectiveSubMode.FISHEYE -> onGuide(guide.copy(
                    perspective3d = false,
                    perspectiveFisheye = true,
                ))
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
                    label = stringResource(Res.string.guide_perspective_ground),
                    selected = guide.perspectiveShowGround,
                    onClick = { onGuide(guide.copy(perspectiveShowGround = !guide.perspectiveShowGround)) },
                    modifier = Modifier.weight(1f),
                )
                CompactToggleChip(
                    label = stringResource(Res.string.guide_perspective_cube),
                    selected = guide.perspectiveShowCube,
                    onClick = { onGuide(guide.copy(perspectiveShowCube = !guide.perspectiveShowCube)) },
                    modifier = Modifier.weight(1f),
                )
            }

            GuideSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_perspective_pitch),
                        valueText = "${guide.perspectivePitchDeg.roundToInt()}°",
                        range = -85f..85f,
                        value = guide.perspectivePitchDeg,
                        onValue = { onGuide(guide.copy(perspectivePitchDeg = it)) },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_perspective_yaw),
                        valueText = "${guide.perspectiveYawDeg.roundToInt()}°",
                        range = -180f..180f,
                        value = guide.perspectiveYawDeg,
                        onValue = { onGuide(guide.copy(perspectiveYawDeg = it)) },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_perspective_roll),
                        valueText = "${guide.perspectiveRollDeg.roundToInt()}°",
                        range = -90f..90f,
                        value = guide.perspectiveRollDeg,
                        onValue = { onGuide(guide.copy(perspectiveRollDeg = it)) },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_perspective_fov),
                        valueText = "${guide.perspectiveFovDeg.roundToInt()}°",
                        range = 20f..110f,
                        value = guide.perspectiveFovDeg,
                        onValue = { onGuide(guide.copy(perspectiveFovDeg = it)) },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_perspective_grid_div),
                        valueText = "${guide.perspectiveGridDensity}",
                        range = 4f..24f,
                        value = guide.perspectiveGridDensity.toFloat(),
                        onValue = { onGuide(guide.copy(perspectiveGridDensity = it.roundToInt())) },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_line_opacity),
                        valueText = "${(guide.opacity * 100f).roundToInt()}%",
                        range = 0.1f..1f,
                        value = guide.opacity,
                        onValue = { onGuide(guide.copy(opacity = it)) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        PerspectiveSubMode.VANISHING -> {
            SegmentedOptionSelector(
                options = listOf(
                    1 to stringResource(Res.string.guide_perspective_1pt),
                    2 to stringResource(Res.string.guide_perspective_2pt),
                    3 to stringResource(Res.string.guide_perspective_3pt),
                ),
                selectedKey = guide.perspectiveVanishingPoints.size.coerceIn(1, 3),
                onSelect = { cnt ->
                    val pts = when (cnt) {
                        1 -> listOf(Point2D(width * 0.5f, height * 0.35f))
                        2 -> listOf(
                            Point2D(width * 0.1f, height * 0.38f),
                            Point2D(width * 0.9f, height * 0.38f),
                        )
                        else -> listOf(
                            Point2D(width * 0.15f, height * 0.35f),
                            Point2D(width * 0.85f, height * 0.35f),
                            Point2D(width * 0.5f, height * 0.95f),
                        )
                    }
                    onGuide(guide.copy(perspectiveVanishingPoints = pts))
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactSliderItem(
                    label = stringResource(Res.string.guide_perspective_ray_density),
                    valueText = "${guide.perspectiveRayCount}",
                    range = 2f..96f,
                    value = guide.perspectiveRayCount.toFloat(),
                    onValue = { onGuide(guide.copy(perspectiveRayCount = it.roundToInt())) },
                    modifier = Modifier.weight(1f),
                )
                CompactSliderItem(
                    label = stringResource(Res.string.guide_line_opacity),
                    valueText = "${(guide.opacity * 100f).roundToInt()}%",
                    range = 0.1f..1f,
                    value = guide.opacity,
                    onValue = { onGuide(guide.copy(opacity = it)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        PerspectiveSubMode.FISHEYE -> {
            val normalize = curveCount ?: return
            GuideSectionCard(
                headerTitle = stringResource(Res.string.guide_fisheye_hint),
                resetLabel = stringResource(Res.string.guide_fisheye_reset),
                onReset = {
                    onGuide(guide.copy(
                        fisheyeCenterX = 0.5f,
                        fisheyeCenterY = 0.5f,
                        fisheyeRadius = 0.42f,
                    ))
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_fisheye_horizontal_count),
                        valueText = "${guide.fisheyeHorizontalCount.coerceIn(5, 25) or 1}",
                        range = 5f..25f,
                        value = guide.fisheyeHorizontalCount.toFloat(),
                        onValue = {
                            onGuide(guide.copy(
                                fisheyeHorizontalCount = normalize(it.roundToInt()),
                            ))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_fisheye_vertical_count),
                        valueText = "${guide.fisheyeVerticalCount.coerceIn(5, 25) or 1}",
                        range = 5f..25f,
                        value = guide.fisheyeVerticalCount.toFloat(),
                        onValue = {
                            onGuide(guide.copy(
                                fisheyeVerticalCount = normalize(it.roundToInt()),
                            ))
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    stringResource(Res.string.guide_fisheye_snap_target),
                    color = RevoTheme.colors.subText,
                    fontSize = 11.sp,
                )
                SegmentedOptionSelector(
                    options = listOf(
                        FISHEYE_SNAP_CURVES to stringResource(Res.string.guide_fisheye_snap_curves),
                        FISHEYE_SNAP_CENTER_RAY to stringResource(Res.string.guide_fisheye_snap_ray),
                    ),
                    selectedKey = guide.fisheyeSnapTarget.takeIf { it == FISHEYE_SNAP_CENTER_RAY }
                        ?: FISHEYE_SNAP_CURVES,
                    onSelect = { onGuide(guide.copy(fisheyeSnapTarget = it)) },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_fisheye_ray_count),
                        valueText = "${guide.fisheyeRayCount.coerceIn(4, 48)}",
                        range = 4f..48f,
                        value = guide.fisheyeRayCount.toFloat(),
                        onValue = {
                            onGuide(guide.copy(fisheyeRayCount = it.roundToInt().coerceIn(4, 48)))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    CompactSliderItem(
                        label = stringResource(Res.string.guide_line_opacity),
                        valueText = "${(guide.opacity * 100f).roundToInt()}%",
                        range = 0.1f..1f,
                        value = guide.opacity,
                        onValue = { onGuide(guide.copy(opacity = it)) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SymmetryGuideControls(guide: DrawingGuideConfig, onGuide: (DrawingGuideConfig) -> Unit) {

    SegmentedOptionSelector(
        options = listOf(
            SymmetryType.VERTICAL to stringResource(Res.string.guide_symmetry_vertical),
            SymmetryType.HORIZONTAL to stringResource(Res.string.guide_symmetry_horizontal),
            SymmetryType.ROTATIONAL to stringResource(Res.string.guide_symmetry_rotational),
            SymmetryType.KALEIDOSCOPE to stringResource(Res.string.guide_symmetry_kaleidoscope),
        ),
        selectedKey = guide.symmetryType,
        onSelect = { onGuide(guide.copy(symmetryType = it)) },
    )

    if (guide.symmetryType == SymmetryType.ROTATIONAL || guide.symmetryType == SymmetryType.KALEIDOSCOPE) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(RevoTheme.corners.md))
                .background(RevoTheme.colors.panelHi.copy(alpha = 0.65f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.guide_symmetry_rays),
                    color = RevoTheme.colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                val raysText = if (guide.symmetryType == SymmetryType.ROTATIONAL) {
                    stringResource(Res.string.guide_symmetry_rays_rotational_format, guide.symmetryRayCount)
                } else {
                    pluralStringResource(
                        Res.plurals.guide_symmetry_rays_mirrored_format, guide.symmetryRayCount,
                        guide.symmetryRayCount, guide.symmetryRayCount * 2,
                    )
                }
                GuideReadout(
                    raysText, guide.symmetryRayCount.toFloat(),
                    SYMMETRY_RAY_COUNT_MIN.toFloat()..SYMMETRY_RAY_COUNT_MAX.toFloat(), decimals = 0,
                ) { onGuide(guide.copy(symmetryRayCount = it.roundToInt())) }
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
                            .clip(RoundedCornerShape(RevoTheme.corners.xs))
                            .background(
                                if (isSelected) RevoTheme.colors.accent else RevoTheme.colors.panel.copy(alpha = 0.65f),
                            )
                            .clickable {
                                onGuide(guide.copy(symmetryRayCount = presetRays))
                            }
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$presetRays",
                            color = if (isSelected) RevoTheme.colors.onAccent else RevoTheme.colors.text,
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
                        .background(RevoTheme.colors.panel)
                        .clickable {
                            val next = (guide.symmetryRayCount - 1).coerceAtLeast(SYMMETRY_RAY_COUNT_MIN)
                            onGuide(guide.copy(symmetryRayCount = next))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("-", color = RevoTheme.colors.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
                        onGuide(guide.copy(symmetryRayCount = newRays))
                    },
                    modifier = Modifier.weight(1f).height(20.dp),
                )

                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(RevoTheme.colors.panel)
                        .clickable {
                            val next = (guide.symmetryRayCount + 1).coerceAtMost(SYMMETRY_RAY_COUNT_MAX)
                            onGuide(guide.copy(symmetryRayCount = next))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", color = RevoTheme.colors.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    val normSymDeg = ((guide.symmetryRotationDeg % 180f + 180f) % 180f)
    GuideSectionCard(
        headerTitle = stringResource(Res.string.guide_symmetry_center),
        resetLabel = stringResource(Res.string.guide_symmetry_reset_center),
        onReset = {
            onGuide(guide.copy(
                symmetryCenterX = 0.5f,
                symmetryCenterY = 0.5f,
                symmetryRotationDeg = 0f,
            ))
        },
    ) {
        AnglePresetRow(
            presets = listOf(0, 45, 90, 135),
            currentDeg = normSymDeg.roundToInt(),
            onSelect = { onGuide(guide.copy(symmetryRotationDeg = it.toFloat())) },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactSliderItem(
                label = stringResource(Res.string.guide_symmetry_rotation),
                valueText = "${normSymDeg.roundToInt()}°",
                range = 0f..180f,
                value = normSymDeg,
                onValue = { onGuide(guide.copy(symmetryRotationDeg = it)) },
                modifier = Modifier.weight(1f),
            )
            CompactSliderItem(
                label = stringResource(Res.string.guide_line_opacity),
                valueText = "${(guide.opacity * 100f).roundToInt()}%",
                range = 0.1f..1f,
                value = guide.opacity,
                onValue = { onGuide(guide.copy(opacity = it)) },
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactSliderItem(
                label = stringResource(Res.string.guide_symmetry_center_x),
                valueText = "${(guide.symmetryCenterX * 100f).roundToInt()}%",
                range = 0.05f..0.95f,
                value = guide.symmetryCenterX,
                onValue = { onGuide(guide.copy(symmetryCenterX = it)) },
                modifier = Modifier.weight(1f),
            )
            CompactSliderItem(
                label = stringResource(Res.string.guide_symmetry_center_y),
                valueText = "${(guide.symmetryCenterY * 100f).roundToInt()}%",
                range = 0.05f..0.95f,
                value = guide.symmetryCenterY,
                onValue = { onGuide(guide.copy(symmetryCenterY = it)) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun GridGuideControls(guide: DrawingGuideConfig, onGuide: (DrawingGuideConfig) -> Unit) {
    val normRotDeg = AssistedDrawingGeometry.normalizeGridRotationDeg(guide.gridRotationDeg)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompactSliderItem(
            label = stringResource(Res.string.guide_grid_size),
            valueText = "${guide.gridSize.roundToInt()}px",
            range = 16f..240f,
            value = guide.gridSize,
            onValue = { onGuide(guide.copy(gridSize = it)) },
            modifier = Modifier.weight(1f),
        )
        CompactSliderItem(
            label = stringResource(Res.string.guide_line_opacity),
            valueText = "${(guide.opacity * 100f).roundToInt()}%",
            range = 0.1f..1f,
            value = guide.opacity,
            onValue = { onGuide(guide.copy(opacity = it)) },
            modifier = Modifier.weight(1f),
        )
    }

    GuideSectionCard(
        headerTitle = stringResource(Res.string.guide_grid_rotation),
        resetLabel = stringResource(Res.string.guide_grid_reset),
        onReset = {
            onGuide(guide.copy(
                gridOffsetX = 0.5f,
                gridOffsetY = 0.5f,
                gridRotationDeg = 0f,
            ))
        },
    ) {
        AnglePresetRow(
            presets = listOf(0, 30, 45, 60),
            currentDeg = normRotDeg.roundToInt(),
            onSelect = { onGuide(guide.copy(gridRotationDeg = it.toFloat())) },
        )

        CompactSliderItem(
            label = stringResource(Res.string.guide_grid_rotation),
            valueText = "${normRotDeg.roundToInt()}°",
            range = 0f..180f,
            value = normRotDeg,
            onValue = {
                onGuide(guide.copy(
                    gridRotationDeg = AssistedDrawingGeometry.normalizeGridRotationDeg(it),
                ))
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactSliderItem(
                label = stringResource(Res.string.guide_grid_offset_x),
                valueText = "${(guide.gridOffsetX * 100f).roundToInt()}%",
                range = 0f..1f,
                value = guide.gridOffsetX,
                onValue = { onGuide(guide.copy(gridOffsetX = it)) },
                modifier = Modifier.weight(1f),
            )
            CompactSliderItem(
                label = stringResource(Res.string.guide_grid_offset_y),
                valueText = "${(guide.gridOffsetY * 100f).roundToInt()}%",
                range = 0f..1f,
                value = guide.gridOffsetY,
                onValue = { onGuide(guide.copy(gridOffsetY = it)) },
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
            .clip(RoundedCornerShape(RevoTheme.corners.lg))
            .background(RevoTheme.colors.panelHi.copy(alpha = 0.38f))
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
                    color = RevoTheme.colors.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (resetLabel != null && onReset != null) {
                    Text(
                        text = resetLabel,
                        color = RevoTheme.colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(RevoTheme.corners.xs))
                            .background(RevoTheme.colors.accent.copy(alpha = 0.12f))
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
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .background(if (selected) RevoTheme.colors.accent else RevoTheme.colors.panelHi.copy(alpha = 0.65f))
                    .clickable { onSelect(deg) }
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${deg}°",
                    color = if (selected) RevoTheme.colors.onAccent else RevoTheme.colors.text,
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
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(RevoTheme.colors.panelHi.copy(alpha = 0.70f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val tabs = listOf(
            AssistCenterTab.GUIDES to Pair(Res.drawable.ic_grid, Res.string.guide_tab_spatial),
            AssistCenterTab.QUICK_SHAPE to Pair(Res.drawable.ic_shapes, Res.string.guide_tab_quickshape),
        )

        for ((tab, resPair) in tabs) {
            val (iconRes, textRes) = resPair
            val isSelected = currentTab == tab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .background(if (isSelected) RevoTheme.colors.accent else Color.Transparent)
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
                        tint = if (isSelected) RevoTheme.colors.onAccent else RevoTheme.colors.subText,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(textRes),
                        color = if (isSelected) RevoTheme.colors.onAccent else RevoTheme.colors.text,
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
    iconRes: DrawableResource,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.42f)
            .clip(RoundedCornerShape(RevoTheme.corners.sm))
            .background(
                if (active) RevoTheme.colors.accent.copy(alpha = 0.22f)
                else RevoTheme.colors.panelHi.copy(alpha = 0.55f),
            )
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
                tint = if (active) RevoTheme.colors.accent else RevoTheme.colors.subText,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                color = if (active) RevoTheme.colors.accent else RevoTheme.colors.text,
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
    val modes = GuideMode.entries.map { mode ->
        mode to stringResource(when (mode) {
            GuideMode.OFF -> Res.string.guide_mode_off
            GuideMode.GRID_2D -> Res.string.guide_mode_2d_grid
            GuideMode.ISOMETRIC -> Res.string.guide_mode_isometric
            GuideMode.PERSPECTIVE -> Res.string.guide_mode_perspective
            GuideMode.SYMMETRY -> Res.string.guide_mode_symmetry
        })
    }
    val selectedIdx = modes.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = modes.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> modes.getOrNull(idx)?.let { onSelectMode(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp),
        trackColor = RevoTheme.colors.panelHi.copy(alpha = 0.70f),
        pillColor = RevoTheme.colors.accent,
        trackCornerRadius = RevoTheme.corners.md,
        pillCornerRadius = RevoTheme.corners.sm,
        trackPadding = 3.dp,
    ) { idx, isActive ->
        Text(
            text = modes[idx].second,
            color = if (isActive) RevoTheme.colors.onAccent else RevoTheme.colors.text,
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
    space3d: Boolean,
    fisheye: Boolean,
    onSelect: (PerspectiveSubMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOfNotNull(
        if (space3d) PerspectiveSubMode.SPACE_3D to stringResource(Res.string.guide_perspective_mode_3d) else null,
        PerspectiveSubMode.VANISHING to stringResource(Res.string.guide_perspective_mode_vanish),
        if (fisheye) PerspectiveSubMode.FISHEYE to stringResource(Res.string.guide_perspective_fisheye) else null,
    )
    val selectedIdx = options.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = options.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> options.getOrNull(idx)?.let { onSelect(it.first) } },
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp),
        trackColor = RevoTheme.colors.panelHi.copy(alpha = 0.65f),
        pillColor = RevoTheme.colors.accent.copy(alpha = 0.9f),
        trackCornerRadius = RevoTheme.corners.md,
        pillCornerRadius = RevoTheme.corners.sm,
        trackPadding = 3.dp,
    ) { idx, isActive ->
        Text(
            text = options[idx].second,
            color = if (isActive) RevoTheme.colors.onAccent else RevoTheme.colors.text,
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
        trackColor = RevoTheme.colors.panelHi.copy(alpha = 0.65f),
        pillColor = RevoTheme.colors.accent.copy(alpha = 0.9f),
        trackCornerRadius = RevoTheme.corners.md,
        pillCornerRadius = RevoTheme.corners.sm,
        trackPadding = 3.dp,
    ) { idx, isActive ->
        Text(
            text = options[idx].second,
            color = if (isActive) RevoTheme.colors.onAccent else RevoTheme.colors.text,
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
            .clip(RoundedCornerShape(RevoTheme.corners.sm))
            .background(
                if (selected) RevoTheme.colors.accent.copy(alpha = 0.22f)
                else RevoTheme.colors.panelHi.copy(alpha = 0.55f),
            )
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
                    painter = painterResource(Res.drawable.ic_check),
                    contentDescription = null,
                    tint = RevoTheme.colors.accent,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = label,
                color = if (selected) RevoTheme.colors.accent else RevoTheme.colors.text,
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
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(RevoTheme.colors.panelHi.copy(alpha = 0.65f))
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
                color = RevoTheme.colors.subText,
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
            GuideReadout(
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

@Composable
internal fun GuideReadout(
    display: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    decimals: Int = 2,
    fontSize: TextUnit = 12.sp,
    onConfirm: (Float) -> Unit,
) {
    val scale = if (unit == "%") 100.0 else 1.0
    val bounds = range.start.toString().toDouble() * scale..range.endInclusive.toString().toDouble() * scale
    val factor = if (decimals == 0) 1 else 100
    val rounded = (value.coerceIn(range) * scale * factor).roundToInt().toDouble() / factor
    val text = rounded.toString().removeSuffix(".0")
    PaintNumberField(
        NumberInputSpec(text, bounds, decimals, unit), Modifier.heightIn(min = 22.dp), display, fontSize,
    ) { onConfirm((it / scale).toFloat().coerceIn(range)) }
}
