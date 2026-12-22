/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.Interaction3DMode
import com.reverie.paint.model.RenderMode3D
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.ui.painting.FloatingEdgeAnchorRebaseEffect
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.painting.clampFloatingDragOffset
import com.reverie.paint.ui.painting.computeFloatingRestOrigin
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.glassBorder

/**
 * 手机与平板自适应 3D 参考图层专属视口悬浮微型控制条
 *
 * 采用超紧凑胶囊设计，支持全屏自由拖拽吸附，手势操作 1 触即达，次级功能收纳于菜单中，
 * 彻底消除小屏遮挡与溢出问题。
 */
@Composable
fun Floating3DToolbar(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    var lastState by remember { mutableStateOf(vm.currentLayer3DState) }
    val currentState = vm.currentLayer3DState
    if (currentState != null) {
        lastState = currentState
    }
    val state = currentState ?: lastState ?: return

    val density = LocalDensity.current
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var barW by remember { mutableFloatStateOf(0f) }
    var barH by remember { mutableFloatStateOf(0f) }
    var restX by remember { mutableFloatStateOf(0f) }
    var restY by remember { mutableFloatStateOf(0f) }
    var hasRestOrigin by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var edgeAnchor by remember { mutableStateOf<FloatingEdgeAnchor?>(null) }
    // 拖拽期每帧夹取, 复用一个结果容器, 不产生 Pair
    val clampOut = remember { WindowOrigin() }

    var showStyleMenu by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }

    FloatingEdgeAnchorRebaseEffect(
        enabled = true,
        isDragging = isDragging,
        anchor = edgeAnchor,
        hostW = vm.floatingHostWidthPx,
        hostH = vm.floatingHostHeightPx,
        isLandscape = vm.isLandscapeMode,
        restX = restX,
        restY = restY,
        hasRestOrigin = hasRestOrigin,
        panelW = barW,
        panelH = barH,
        keepInsidePx = 48f * density.density,
        currentOffset = Offset(offsetX, offsetY),
        out = clampOut,
        onApplyOffset = { next ->
            offsetX = next.x
            offsetY = next.y
        },
    )

    Box(
        modifier = modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = {
                        isDragging = false
                        val hostW = vm.floatingHostWidthPx
                        val hostH = vm.floatingHostHeightPx
                        if (hostW > 0f && hostH > 0f && barW > 0f && barH > 0f) {
                            edgeAnchor = captureEdgeAnchor(
                                restX + offsetX,
                                restY + offsetY,
                                barW,
                                barH,
                                hostW,
                                hostH,
                            )
                        }
                    },
                    onDragCancel = {
                        isDragging = false
                        val hostW = vm.floatingHostWidthPx
                        val hostH = vm.floatingHostHeightPx
                        if (hostW > 0f && hostH > 0f && barW > 0f && barH > 0f) {
                            edgeAnchor = captureEdgeAnchor(
                                restX + offsetX,
                                restY + offsetY,
                                barW,
                                barH,
                                hostW,
                                hostH,
                            )
                        }
                    },
                ) { change, dragAmount ->
                    change.consume()
                    val next = clampFloatingDragOffset(
                        restX = restX,
                        restY = restY,
                        currentOffset = Offset(offsetX, offsetY),
                        dragAmount = dragAmount,
                        hostW = vm.floatingHostWidthPx,
                        hostH = vm.floatingHostHeightPx,
                        panelW = barW,
                        panelH = barH,
                        keepInsidePx = 48f * density.density,
                        out = clampOut,
                    )
                    offsetX = next.x
                    offsetY = next.y
                }
            }
            .onSizeChanged {
                barW = it.width.toFloat()
                barH = it.height.toFloat()
            }
            .onGloballyPositioned { coords ->
                val rest = computeFloatingRestOrigin(
                    coords.positionInRoot(),
                    Offset(offsetX, offsetY),
                )
                restX = rest.x
                restY = rest.y
                hasRestOrigin = true
            }
            .clip(Theme.cornerShape(22.dp))
            .background(Morandi.panel.copy(alpha = 0.94f))
            .glassBorder(Theme.cornerShape(22.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // 3D 拖拽手柄与标识
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(Theme.cornerShape(12.dp))
                        .background(Morandi.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "3D",
                        color = Morandi.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    )
                }

                Spacer(modifier = Modifier.width(2.dp))

                // 1. 核心手势模式 (旋转 / 平移 / 打光)
                CompactModeIconButton(
                    icon = R.drawable.ic_rotate_cw,
                    tooltip = stringResource(R.string.layer_3d_mode_rotate),
                    active = vm.active3DInteractionMode == Interaction3DMode.ROTATE,
                    onClick = { vm.active3DInteractionMode = Interaction3DMode.ROTATE },
                )
                CompactModeIconButton(
                    icon = R.drawable.ic_move,
                    tooltip = stringResource(R.string.layer_3d_mode_pan),
                    active = vm.active3DInteractionMode == Interaction3DMode.PAN,
                    onClick = { vm.active3DInteractionMode = Interaction3DMode.PAN },
                )
                CompactModeIconButton(
                    icon = R.drawable.ic_sun,
                    tooltip = stringResource(R.string.layer_3d_mode_light),
                    active = vm.active3DInteractionMode == Interaction3DMode.LIGHT,
                    onClick = { vm.active3DInteractionMode = Interaction3DMode.LIGHT },
                )
                if (state.isRigged()) {
                    CompactModeIconButton(
                        icon = R.drawable.ic_author,
                        tooltip = stringResource(R.string.layer_3d_mode_bone),
                        active = vm.active3DInteractionMode == Interaction3DMode.BONE,
                        onClick = {
                            vm.active3DInteractionMode = if (vm.active3DInteractionMode == Interaction3DMode.BONE) {
                                Interaction3DMode.ROTATE
                            } else {
                                Interaction3DMode.BONE
                            }
                        },
                    )
                }

                // 竖向细微分割线
                Box(
                    modifier = Modifier
                        .height(18.dp)
                        .width(1.dp)
                        .background(Morandi.hairline)
                        .padding(horizontal = 1.dp)
                )

                // 2. 缩放快捷调节微组件
                CompactModeIconButton(
                    icon = R.drawable.ic_minus,
                    tooltip = stringResource(R.string.layer_3d_zoom_out),
                    active = false,
                    onClick = { vm.zoom3DModel(1f / 1.15f) },
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(Theme.cornerShape(6.dp))
                        .clickable { vm.reset3DZoom() }
                        .padding(horizontal = 3.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${(state.zoom * 100).roundToInt()}%",
                        color = Morandi.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                CompactModeIconButton(
                    icon = R.drawable.ic_plus,
                    tooltip = stringResource(R.string.layer_3d_zoom_in),
                    active = false,
                    onClick = { vm.zoom3DModel(1.15f) },
                )

                // 竖向细微分割线
                Box(
                    modifier = Modifier
                        .height(18.dp)
                        .width(1.dp)
                        .background(Morandi.hairline)
                        .padding(horizontal = 1.dp)
                )

                // 3. 着色风格下拉菜单
                Box {
                    val currentStyleIcon = when (state.renderMode) {
                        RenderMode3D.CLAY -> R.drawable.ic_circle
                        RenderMode3D.SHADING -> R.drawable.ic_contrast
                        RenderMode3D.WIREFRAME -> R.drawable.ic_grid
                    }
                    CompactModeIconButton(
                        icon = currentStyleIcon,
                        tooltip = stringResource(R.string.layer_3d_style_clay),
                        active = showStyleMenu,
                        onClick = { showStyleMenu = true },
                    )

                    RevoDropdownMenu(
                        expanded = showStyleMenu,
                        onDismissRequest = { showStyleMenu = false },
                        minWidth = 150.dp,
                    ) {
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.layer_3d_style_clay),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_circle) },
                            selected = state.renderMode == RenderMode3D.CLAY,
                            onClick = {
                                showStyleMenu = false
                                vm.set3DRenderMode(RenderMode3D.CLAY)
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.layer_3d_style_shading),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_contrast) },
                            selected = state.renderMode == RenderMode3D.SHADING,
                            onClick = {
                                showStyleMenu = false
                                vm.set3DRenderMode(RenderMode3D.SHADING)
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.layer_3d_style_wireframe),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_grid) },
                            selected = state.renderMode == RenderMode3D.WIREFRAME,
                            onClick = {
                                showStyleMenu = false
                                vm.set3DRenderMode(RenderMode3D.WIREFRAME)
                            },
                        )
                    }
                }

                // 4. 骨骼与姿态微调面板 (仅支持骨骼的人体与动物模型显示)
                if (state.isRigged()) {
                    CompactModeIconButton(
                        icon = R.drawable.ic_sliders,
                        tooltip = stringResource(R.string.layer_3d_pose_rigging),
                        active = vm.show3DPosePanel,
                        onClick = { vm.show3DPosePanel = !vm.show3DPosePanel },
                    )
                }

                // 5. 更多功能下拉菜单 (复位 / 提取线稿 / 栅格化)
                Box {
                    CompactModeIconButton(
                        icon = R.drawable.ic_dots_vertical,
                        tooltip = stringResource(R.string.common_more),
                        active = showMoreMenu,
                        onClick = { showMoreMenu = true },
                    )

                    RevoDropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                        modifier = Modifier.width(160.dp),
                    ) {
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.layer_3d_mode_reset),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_refresh) },
                            onClick = {
                                showMoreMenu = false
                                vm.reset3DView()
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.layer_3d_extract_outline),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_magicwand) },
                            onClick = {
                                showMoreMenu = false
                                vm.extract3DOutlines(state.layerId)
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.layer_3d_rasterize),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_layers) },
                            onClick = {
                                showMoreMenu = false
                                vm.rasterize3DLayer(state.layerId)
                            },
                        )
                    }
                }
            }
        }
}

@Composable
private fun CompactModeIconButton(
    icon: Int,
    tooltip: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (active) Morandi.accent.copy(alpha = 0.22f) else Color.Transparent
    val tint = if (active) Morandi.accent else Morandi.icon

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = tooltip,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
    }
}
