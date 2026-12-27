/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.projectDir
import com.reverie.paint.model.Project
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.*
import com.reverie.paint.ui.painting.collab.CollabStatusButton
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import java.io.File
import top.reverienook.revo.ui.pressScale

internal fun AppColors.isDarkTheme() = homePalette().isDarkTheme()

internal fun studioHairlineBrush(colors: AppColors) =
    com.reverie.paint.studio.home.studioHairlineBrush(colors.homePalette())

internal fun artboardHairlineBrush(colors: AppColors) =
    com.reverie.paint.studio.home.artboardHairlineBrush(colors.homePalette())

@Composable
internal fun Modifier.studioDialogSurface(
    colors: AppColors,
    shape: Shape = PaintCornerShape(Theme.corners.dialog),
): Modifier {
    val isDark = colors.isDarkTheme()
    val enter = remember {
        Animatable(if (Motion.currentSpeed == UiAnimationSpeed.OFF) 1f else 0f)
    }
    LaunchedEffect(Unit) {
        if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
            enter.snapTo(1f)
        } else {
            enter.animateTo(1f, Motion.enterSpring())
        }
    }
    return this
        .graphicsLayer {
            val p = enter.value
            val s = 0.94f + 0.06f * p
            scaleX = s
            scaleY = s
            alpha = p.coerceIn(0f, 1f)
        }
        .shadow(
            elevation = if (isDark) 24.dp else 18.dp,
            shape = shape,
            spotColor = Color.Black.copy(alpha = if (isDark) 0.48f else 0.16f),
            ambientColor = Color.Black.copy(alpha = 0.10f),
            clip = false,
        )
        .clip(shape)
        .background(colors.panel)
        .border(width = 0.75.dp, brush = studioHairlineBrush(colors), shape = shape)
}

@Composable
internal fun GalleryMicroBadge(
    text: String,
    @DrawableRes iconRes: Int? = null,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    dense: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(containerColor)
            .border(0.5.dp, borderColor, CircleShape)
            .padding(horizontal = if (dense) 4.5.dp else 6.5.dp, vertical = if (dense) 3.5.dp else 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = if (dense) text else null,
                tint = contentColor,
                modifier = Modifier.size(if (dense) 11.dp else 10.dp),
            )
        }
        // 窄卡片 (手机三列) 只留图标, 文字角标会和相邻角标互相压住
        if (!dense || iconRes == null) {
            Text(
                text = text,
                color = contentColor,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun GalleryFloatingHeader(
    vm: PaintViewModel,
    colors: AppColors,
    hazeState: HazeState?,
    currentFolder: Project?,
    itemCount: Int,
    isSelectMode: Boolean,
    selectedCount: Int,
    allSelected: Boolean,
    isSearchActive: Boolean,
    searchQuery: String,
    isDragging: Boolean,
    isHoveringExitFolder: Boolean,
    isScrolled: Boolean,
    hasCustomBg: Boolean,
    showMoreMenu: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onExitFolder: () -> Unit,
    onFolderHeaderBounds: (Rect) -> Unit,
    onToggleSelectAll: () -> Unit,
    onDoneSelect: () -> Unit,
    onToggleMoreMenu: (Boolean) -> Unit,
    onImportClick: () -> Unit,
    onEnterSelectMode: () -> Unit,
    onNewStackClick: () -> Unit,
    onAutoSaveHistoryClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onOpenBook3d: () -> Unit,
    onSelectSortMode: (String) -> Unit,
    onSelectCardSize: (String) -> Unit,
    onToggleShowCardMeta: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    holiday: HolidayScene? = null,
) {
    GalleryHeader(
        colors = colors.homePalette(),
        isWide = LocalConfiguration.current.screenWidthDp >= 600,
        capsule = { Modifier.homeLiquidGlassSurface(colors, CircleShape, hazeState) },
        cardSize = vm.galleryCardSize,
        showMeta = vm.galleryShowCardMeta,
        sortMode = vm.gallerySortMode,
        itemCount = itemCount,
        isSelectMode = isSelectMode,
        selectedCount = selectedCount,
        allSelected = allSelected,
        isSearchActive = isSearchActive,
        searchQuery = searchQuery,
        isScrolled = isScrolled,
        hasCustomBg = hasCustomBg,
        showMoreMenu = showMoreMenu,
        onSearchQueryChange = onSearchQueryChange,
        onOpenSearch = onOpenSearch,
        onCloseSearch = onCloseSearch,
        onToggleSelectAll = onToggleSelectAll,
        onDoneSelect = onDoneSelect,
        onToggleMoreMenu = onToggleMoreMenu,
        onImportClick = onImportClick,
        onEnterSelectMode = onEnterSelectMode,
        onNewStackClick = onNewStackClick,
        onAutoSaveHistoryClick = onAutoSaveHistoryClick,
        onRefreshClick = onRefreshClick,
        onSelectSortMode = onSelectSortMode,
        onSelectCardSize = onSelectCardSize,
        onToggleShowCardMeta = onToggleShowCardMeta,
        modifier = modifier,
        folderTitle = currentFolder?.let { folder ->
            @Composable {
                FolderBackPill(
                    folderName = remember(folder.filePath) {
                        File(folder.filePath).relativeTo(vm.projectDir()).invariantSeparatorsPath.replace("/", " / ")
                    },
                    itemCount = itemCount,
                    isDragging = isDragging,
                    isExitDrop = isHoveringExitFolder,
                    colors = colors,
                    hazeState = hazeState,
                    onExitFolder = onExitFolder,
                    onBounds = onFolderHeaderBounds,
                )
            }
        },
        logo = holiday?.let { scene -> @Composable { HolidayPalette(vm, colors, scene, HolidayAnchor.GALLERY) } },
        leadingAction = { CollabStatusButton(vm = vm, compact = !vm.collab.isActive) },
        folderAction = if (currentFolder != null) onOpenBook3d else null,
    )
}

@Composable
private fun FolderBackPill(
    folderName: String,
    itemCount: Int,
    isDragging: Boolean,
    isExitDrop: Boolean,
    colors: AppColors,
    hazeState: HazeState?,
    onExitFolder: () -> Unit,
    onBounds: (Rect) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pillScale by animateFloatAsState(
        targetValue = if (isExitDrop) 1.04f else 1f,
        animationSpec = Motion.snapBouncy,
        label = "FolderPillDropScale",
    )
    val dragHintAlpha = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
        0.85f
    } else {
        val pulseTransition = rememberInfiniteTransition(label = "FolderExitHintPulse")
        val animated by pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.92f,
            animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "FolderExitHintAlpha",
        )
        animated
    }

    val pillShape = CircleShape
    val surfaceModifier = if (isExitDrop) {
        Modifier
            .shadow(10.dp, pillShape, spotColor = colors.accent.copy(alpha = 0.40f), clip = false)
            .clip(pillShape)
            .background(colors.accent)
            .border(1.5.dp, colors.onAccent.copy(alpha = 0.55f), pillShape)
    } else {
        Modifier
            .homeLiquidGlassSurface(colors = colors, shape = pillShape, hazeState = hazeState)
            .then(
                if (isDragging) {
                    Modifier.border(1.5.dp, colors.accent.copy(alpha = dragHintAlpha), pillShape)
                } else {
                    Modifier
                },
            )
    }

    val fgColor by animateColorAsState(
        targetValue = if (isExitDrop) colors.onAccent else colors.text,
        animationSpec = Motion.exitTween(150),
        label = "FolderPillFg",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .graphicsLayer {
                scaleX = pillScale
                scaleY = pillScale
            }
            .height(42.dp)
            .pressScale(interaction, pressedScale = 0.95f)
            .then(surfaceModifier)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onExitFolder,
            )
            .padding(horizontal = 12.dp),
    ) {
        Icon(
            painter = painterResource(if (isExitDrop || isDragging) R.drawable.ic_external_link else R.drawable.ic_arrow_left),
            contentDescription = stringResource(R.string.common_back),
            tint = if (isDragging && !isExitDrop) colors.accent else fgColor,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                isExitDrop -> stringResource(R.string.gallery_drag_move_out)
                isDragging -> stringResource(R.string.gallery_drag_exit_hint)
                else -> folderName
            },
            color = if (isDragging && !isExitDrop) colors.accent else fgColor,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
        if (!isExitDrop && !isDragging) {
            Spacer(Modifier.width(7.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.panelHi.copy(alpha = 0.85f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "$itemCount",
                    color = colors.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}
