/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationRequestDeleteTrack
import com.reverie.paint.core.animationAddBlankKeyframeAt
import com.reverie.paint.core.animationClearKeyframe
import com.reverie.paint.core.animationClearLayerMarker
import com.reverie.paint.core.animationCopyCurrentFrameTo
import com.reverie.paint.core.animationCopyKeyframeToClipboard
import com.reverie.paint.core.animationCutKeyframeToClipboard
import com.reverie.paint.core.animationFramesToLayers
import com.reverie.paint.core.animationGenerateInbetween
import com.reverie.paint.core.animationPasteKeyframeFromClipboard
import com.reverie.paint.core.animationPropagateColorFrom
import com.reverie.paint.core.animationRemoveKeyframe
import com.reverie.paint.core.animationRippleDeleteKeyframe
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetKeyframeTag
import com.reverie.paint.core.animationSetLayerMarker
import com.reverie.paint.core.clearLayer
import com.reverie.paint.core.copyLayer
import com.reverie.paint.core.frameThumbKey
import com.reverie.paint.core.playbackEndFrame
import com.reverie.paint.core.playbackStartFrame
import com.reverie.paint.core.setCurrentLayer
import com.reverie.paint.core.showActionToast
import com.reverie.paint.ui.painting.AnchorPopupState
import com.reverie.paint.ui.painting.FlClashPopupCard
import com.reverie.paint.ui.painting.PaintingPopupShadowPadH
import com.reverie.paint.ui.painting.PaintingPopupShadowPadV
import com.reverie.paint.ui.painting.computeAnchoredCardLayout
import com.reverie.paint.ui.painting.rememberAnchorPopupState
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt

/** 长按菜单命中态: 命中的图层索引 + 块起始帧 (空白格则该格帧号) + 弹出锚点 (Canvas 局部 px) */
internal class FrameMenuState(
    val layer: Int,
    val time: Int,
    val anchorX: Float,
    val anchorY: Float,
    // true = 长按命中已有帧块 (全量菜单+可拖拽); false = 长按空白格 (仅新建帧/粘贴)
    val onBlock: Boolean,
)

/** 轨道头长按菜单态: 图层索引 + 图层名称 + 锚点坐标 */
internal class TrackMenuState(
    val layerIndex: Int,
    val layerName: String,
    val anchorX: Float,
    val anchorY: Float,
)

/** 长按上下文菜单里的单行 (支持按下动效与徽标) */
@Composable
internal fun FrameMenuItem(
    text: String,
    textColor: Color = Morandi.text,
    isDestructive: Boolean = false,
    badge: String? = null,
    onTap: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val bgAnim by animateColorAsState(
        targetValue = if (isPressed) {
            if (isDestructive) Morandi.error.copy(alpha = 0.16f)
            else Morandi.accent.copy(alpha = 0.16f)
        } else Color.Transparent,
        animationSpec = Motion.springSpec(stiffness = 600f),
        label = "menuItemBg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 1.dp)
            .clip(Theme.cornerShape(8.dp))
            .background(bgAnim)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (isDestructive) Morandi.error else textColor,
            fontSize = 12.5.sp,
            fontWeight = if (isDestructive || badge != null) FontWeight.SemiBold else FontWeight.Medium,
        )
        if (badge != null) {
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(Theme.cornerShape(4.dp))
                    .background(Morandi.accent.copy(alpha = 0.20f))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
            ) {
                Text(
                    text = badge,
                    color = Morandi.accent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** 关键帧长按上下文菜单 */
@Composable
internal fun FrameMenuPopup(
    menu: FrameMenuState?,
    vm: PaintViewModel,
    @Suppress("UNUSED_PARAMETER") canvasWpx: Float,
    @Suppress("UNUSED_PARAMETER") trackAreaTopInWindow: Float = 0f,
    @Suppress("UNUSED_PARAMETER") rowPx: Float,
    haptics: HapticFeedback,
    onDismiss: () -> Unit,
) {
    var lastMenu by remember { mutableStateOf(menu) }
    if (menu != null) lastMenu = menu
    val expanded = menu != null
    val popupState = rememberAnchorPopupState(expanded = expanded)
    if (!popupState.mounted) return
    val activeMenu = menu ?: lastMenu ?: return

    val menuW = 176.dp
    val canPaste = vm.anim.hasFrameClipboard

    fun nextFreeSlot(layer: Int, from: Int): Int {
        val times = vm.anim.keyframeCache[layer].orEmpty()
        var t = from
        var guard = 0
        while (times.contains(t) && guard < 512) {
            t++
            guard++
        }
        return t
    }

    val strInbetween = androidx.compose.ui.res.stringResource(R.string.timeline_inbetween)
    val strPropagate = androidx.compose.ui.res.stringResource(R.string.anim_autocolor_menu)
    val strNewFrame = androidx.compose.ui.res.stringResource(R.string.timeline_new_frame)
    val strNewFrameHere = androidx.compose.ui.res.stringResource(R.string.timeline_new_frame_here)
    val strDupPrevHere = androidx.compose.ui.res.stringResource(R.string.timeline_dup_prev_here)
    val strDupFrame = androidx.compose.ui.res.stringResource(R.string.timeline_duplicate_frame)
    val strCopy = androidx.compose.ui.res.stringResource(R.string.timeline_copy_frame)
    val strCut = androidx.compose.ui.res.stringResource(R.string.timeline_cut_frame)
    val strPaste = androidx.compose.ui.res.stringResource(R.string.timeline_paste_frame)
    val strClearFrame = androidx.compose.ui.res.stringResource(R.string.anim_clear_frame)
    val strDeleteFrame = androidx.compose.ui.res.stringResource(R.string.timeline_delete_frame)
    val strRippleDelete = androidx.compose.ui.res.stringResource(R.string.anim_ripple_delete_frame)

    val trackTimes = vm.anim.keyframeCache[activeMenu.layer].orEmpty()
    val isSrtPrimaryTrack = activeMenu.layer == vm.anim.storyboard.trackIndex

    val items: List<Pair<String, () -> Unit>> = buildList {
        if (activeMenu.onBlock) {
            val curIdx = trackTimes.indexOf(activeMenu.time)
            val hasNextKey = curIdx in trackTimes.indices && curIdx + 1 < trackTimes.size
            if (hasNextKey) {
                add(strInbetween to {
                    vm.animationGenerateInbetween(activeMenu.layer, activeMenu.time)
                })
            }
            if (curIdx > 0) {
                add(strPropagate to {
                    vm.animationPropagateColorFrom(trackTimes[curIdx - 1], activeMenu.time, activeMenu.layer)
                })
            }
            add(strNewFrame to {
                vm.animationAddBlankKeyframeAt(activeMenu.layer, activeMenu.time + 1)
            })
            add(strDupFrame to {
                val t2 = nextFreeSlot(activeMenu.layer, activeMenu.time + 1)
                vm.animationCopyCurrentFrameTo(
                    t2,
                    activeMenu.layer,
                    share = false,
                    fromTime = activeMenu.time,
                )
                vm.animationSeek(t2)
            })
            add(strCopy to {
                vm.animationCopyKeyframeToClipboard(activeMenu.layer, activeMenu.time)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            })
            add(strCut to {
                vm.animationCutKeyframeToClipboard(activeMenu.layer, activeMenu.time)
            })
            if (canPaste) {
                val target = nextFreeSlot(activeMenu.layer, activeMenu.time + 1)
                add(strPaste to {
                    vm.animationPasteKeyframeFromClipboard(activeMenu.layer, target)
                    vm.animationSeek(target)
                })
            }
            add(strClearFrame to {
                vm.animationClearKeyframe(activeMenu.layer, activeMenu.time)
            })
            add(strDeleteFrame to {
                vm.animationRemoveKeyframe(activeMenu.layer, activeMenu.time)
            })
            if (trackTimes.size > 1 && !isSrtPrimaryTrack) {
                add(strRippleDelete to {
                    vm.animationRippleDeleteKeyframe(activeMenu.layer, activeMenu.time)
                })
            }
        } else {
            // 真正无关键帧的空白格: 保证菜单永不为空
            add(strNewFrameHere to {
                vm.animationAddBlankKeyframeAt(activeMenu.layer, activeMenu.time, exactSlot = true)
                vm.animationSeek(activeMenu.time)
            })
            val prevTime = trackTimes.lastOrNull { it < activeMenu.time }
            if (prevTime != null) {
                add(strDupPrevHere to {
                    vm.animationCopyCurrentFrameTo(
                        activeMenu.time,
                        activeMenu.layer,
                        share = false,
                        fromTime = prevTime,
                    )
                    vm.animationSeek(activeMenu.time)
                })
            }
            if (canPaste) {
                add(strPaste to {
                    vm.animationPasteKeyframeFromClipboard(activeMenu.layer, activeMenu.time)
                    vm.animationSeek(activeMenu.time)
                })
            }
        }
    }

    TimelineContextMenuPopup(
        state = popupState,
        expanded = expanded,
        anchorLocalX = activeMenu.anchorX,
        anchorLocalY = activeMenu.anchorY,
        menuWidth = menuW,
        onDismiss = onDismiss,
    ) {
        if (activeMenu.onBlock) {
            val curKey = frameThumbKey(activeMenu.layer, activeMenu.time)
            val curTag = vm.anim.keyframeTags[curKey] ?: 0
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = androidx.compose.ui.res.stringResource(R.string.timeline_color_tag),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tags = listOf(
                        0 to Morandi.subText.copy(alpha = 0.35f),
                        1 to Color(0xFFE55D42), // 原画 Key (橙红)
                        2 to Color(0xFF3F77B0), // 中割 Breakdown (群青)
                        3 to Color(0xFF4FA06B), // 草稿 Guide (青绿)
                    )
                    tags.forEach { (tagVal, color) ->
                        val isSel = curTag == tagVal
                        val scale by animateFloatAsState(
                            targetValue = if (isSel) 1.15f else 1.0f,
                            animationSpec = Motion.springSnap,
                            label = "tagScale",
                        )
                        Box(
                            modifier = Modifier
                                .size(17.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .clip(CircleShape)
                                .background(color)
                                .clickable {
                                    onDismiss()
                                    vm.setCurrentLayer(activeMenu.layer)
                                    vm.animationSetKeyframeTag(activeMenu.layer, activeMenu.time, tagVal)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSel) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(Color.White),
                                )
                            }
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .padding(bottom = 2.dp)
                    .fillMaxWidth()
                    .height(0.8.dp)
                    .background(Morandi.hairline),
            )
        }
        items.forEach { (label, action) ->
            val isDestructive = label == strDeleteFrame || label == strRippleDelete
            val isAi = label == strInbetween
            FrameMenuItem(
                text = label,
                isDestructive = isDestructive,
                badge = if (isAi) "AI" else null,
            ) {
                onDismiss()
                vm.setCurrentLayer(activeMenu.layer)
                action()
            }
        }
    }
}

/** 轨道头长按上下文菜单 (图层管理) */
@Composable
internal fun TrackMenuPopup(
    menu: TrackMenuState?,
    vm: PaintViewModel,
    @Suppress("UNUSED_PARAMETER") canvasWpx: Float,
    @Suppress("UNUSED_PARAMETER") trackAreaTopInWindow: Float = 0f,
    @Suppress("UNUSED_PARAMETER") rowPx: Float,
    onDismiss: () -> Unit,
) {
    var lastMenu by remember { mutableStateOf(menu) }
    if (menu != null) lastMenu = menu
    val expanded = menu != null
    val popupState = rememberAnchorPopupState(expanded = expanded)
    if (!popupState.mounted) return
    val activeMenu = menu ?: lastMenu ?: return

    val menuW = 146.dp
    val canDelete = vm.layers.size > 1

    val strCopyLayer = androidx.compose.ui.res.stringResource(R.string.layer_op_duplicate)
    val strClearLayer = androidx.compose.ui.res.stringResource(R.string.clear)
    val strDeleteLayer = androidx.compose.ui.res.stringResource(R.string.layer_op_delete_layer)
    val strCannotDelete = androidx.compose.ui.res.stringResource(R.string.timeline_cannot_delete_only_layer)
    val strSetBg = androidx.compose.ui.res.stringResource(R.string.anim_marker_set_background)
    val strSetFg = androidx.compose.ui.res.stringResource(R.string.anim_marker_set_foreground)
    val strClearBg = androidx.compose.ui.res.stringResource(R.string.anim_marker_clear_background)
    val strClearFg = androidx.compose.ui.res.stringResource(R.string.anim_marker_clear_foreground)

    // 背景/前景层在时间轴上不画帧格, 所以菜单里要能一键取消;
    // 已经是标记层时项名切换成"取消…", 避免点两次才反应过来。
    val isBackground = vm.anim.backgroundLayerIndex == activeMenu.layerIndex
    val isForeground = vm.anim.foregroundLayerIndex == activeMenu.layerIndex

    // 组折叠(时间轴): 只有组能折; 折叠状态按组名记
    val isGroupLayer = vm.layers.firstOrNull { it.index == activeMenu.layerIndex }?.isGroup == true
    val isCollapsedGroup = isGroupLayer && activeMenu.layerName in vm.anim.timelineCollapsedGroups
    val strCollapseGroup = androidx.compose.ui.res.stringResource(R.string.tl_collapse_group)
    val strExpandGroup = androidx.compose.ui.res.stringResource(R.string.tl_expand_group)

    // 组折叠项: 不是组就没有这一项(null 会被 listOfNotNull 滤掉)
    val groupCollapseItem: Pair<String, () -> Unit>? = if (isGroupLayer) {
        (if (isCollapsedGroup) strExpandGroup else strCollapseGroup) to {
            vm.anim.timelineCollapsedGroups =
                if (isCollapsedGroup) {
                    vm.anim.timelineCollapsedGroups - activeMenu.layerName
                } else {
                    vm.anim.timelineCollapsedGroups + activeMenu.layerName
                }
        }
    } else {
        null
    }

    val items = listOfNotNull(
        groupCollapseItem,
        (if (isBackground) strClearBg else strSetBg) to {
            if (isBackground) {
                vm.animationClearLayerMarker(toFront = false)
            } else {
                vm.animationSetLayerMarker(activeMenu.layerIndex, toFront = false)
            }
        },
        (if (isForeground) strClearFg else strSetFg) to {
            if (isForeground) {
                vm.animationClearLayerMarker(toFront = true)
            } else {
                vm.animationSetLayerMarker(activeMenu.layerIndex, toFront = true)
            }
        },
        androidx.compose.ui.res.stringResource(R.string.f2l_menu) to {
            val picked =
                if (vm.anim.isMultiSelectMode) vm.anim.selectedFrames.toList()
                else emptyList()
            vm.animationFramesToLayers(activeMenu.layerIndex, picked)
        },
        androidx.compose.ui.res.stringResource(R.string.anim_cycle_menu) to {
            val sel = vm.anim.selectedFrames
            vm.anim.cycleDialogRange =
                if (vm.anim.isMultiSelectMode && sel.isNotEmpty()) {
                    intArrayOf(sel.min(), sel.max())
                } else {
                    intArrayOf(vm.playbackStartFrame(), vm.playbackEndFrame())
                }
        },
        strCopyLayer to { vm.copyLayer(activeMenu.layerIndex) },
        strClearLayer to { vm.clearLayer(activeMenu.layerIndex) },
        strDeleteLayer to {
            if (canDelete) {
                vm.animationRequestDeleteTrack(activeMenu.layerIndex)
            } else {
                vm.showActionToast(strCannotDelete, R.drawable.ic_x)
            }
        },
    )

    TimelineContextMenuPopup(
        state = popupState,
        expanded = expanded,
        anchorLocalX = activeMenu.anchorX,
        anchorLocalY = activeMenu.anchorY,
        menuWidth = menuW,
        onDismiss = onDismiss,
    ) {
        items.forEach { (label, action) ->
            val isDelete = label == strDeleteLayer
            FrameMenuItem(
                text = label,
                isDestructive = isDelete,
            ) {
                onDismiss()
                action()
            }
        }
    }
}

@Composable
private fun TimelineContextMenuPopup(
    state: AnchorPopupState,
    expanded: Boolean,
    anchorLocalX: Float,
    anchorLocalY: Float,
    menuWidth: Dp,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val marginPx = with(density) { 8.dp.roundToPx() }
    val gapPx = with(density) { 8.dp.roundToPx() }
    val shadowPadHPx = with(density) { PaintingPopupShadowPadH.roundToPx() }
    val shadowPadVPx = with(density) { PaintingPopupShadowPadV.roundToPx() }

    val positionProvider = remember(
        anchorLocalX,
        anchorLocalY,
        marginPx,
        gapPx,
        shadowPadHPx,
        shadowPadVPx,
    ) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val anchorWinX = anchorBounds.left + anchorLocalX.roundToInt()
                val anchorWinY = anchorBounds.top + anchorLocalY.roundToInt()
                val (offset, origin, openBelow) = computeAnchoredCardLayout(
                    anchorWinX = anchorWinX,
                    anchorWinY = anchorWinY,
                    preferBelow = false,
                    gapPx = gapPx,
                    marginPx = marginPx,
                    shadowPadHPx = shadowPadHPx,
                    shadowPadVPx = shadowPadVPx,
                    windowSize = windowSize,
                    popupContentSize = popupContentSize,
                    centerHorizontallyOnAnchor = true,
                )
                state.markPositioned(origin, openBelow)
                return offset
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = true),
    ) {
        FlClashPopupCard(
            state = state,
            expanded = expanded,
            targetCornerBase = 14.dp,
            startCornerBase = 8.dp,
            backgroundColor = Morandi.panelHi.copy(alpha = 0.96f),
            modifier = Modifier.width(menuWidth),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 5.dp),
                content = content,
            )
        }
    }
}
