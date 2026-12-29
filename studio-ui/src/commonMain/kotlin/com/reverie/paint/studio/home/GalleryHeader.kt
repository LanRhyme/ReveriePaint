// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun GalleryMenuDivider(colors: HomePalette) {
    val dividerTint = (if (colors.isDarkTheme()) Color.White else Color.Black).copy(alpha = 0.08f)
    HorizontalDivider(
        thickness = 0.5.dp,
        color = dividerTint,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
    )
}

@Composable
internal fun GalleryHeaderIconButton(
    iconRes: DrawableResource,
    contentDescription: String,
    colors: HomePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = colors.icon,
    expanded: Boolean = false,
) {
    val motion = RevoTheme.motion
    val interaction = remember { MutableInteractionSource() }
    val highlightColor = if (colors.isDarkTheme()) Color.White else colors.accent
    val bgColor by animateColorAsState(
        targetValue = if (expanded) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = motion.exitTween(160),
        label = "GalleryHeaderIconBg",
    )
    val effectiveTint by animateColorAsState(
        targetValue = if (expanded) colors.accent else tint,
        animationSpec = motion.exitTween(160),
        label = "GalleryHeaderIconTint",
    )
    Box(
        modifier = modifier
            .size(34.dp)
            .pressScale(interaction, pressedScale = 0.86f)
            .clip(CircleShape)
            .background(bgColor)
            .liquidHighlight(interaction, highlightColor, radius = 20.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = effectiveTint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
fun GalleryHeader(
    isWide: Boolean,
    cardSize: String,
    showMeta: Boolean,
    sortMode: String,
    colors: HomePalette,
    capsule: @Composable () -> Modifier,
    itemCount: Int,
    isSelectMode: Boolean,
    selectedCount: Int,
    allSelected: Boolean,
    isSearchActive: Boolean,
    searchQuery: String,
    isScrolled: Boolean,
    hasCustomBg: Boolean,
    showMoreMenu: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onDoneSelect: () -> Unit,
    onToggleMoreMenu: (Boolean) -> Unit,
    onImportClick: () -> Unit,
    onEnterSelectMode: (() -> Unit)? = null,
    onNewStackClick: (() -> Unit)? = null,
    onAutoSaveHistoryClick: (() -> Unit)? = null,
    onRefreshClick: (() -> Unit)? = null,
    onSelectSortMode: (String) -> Unit,
    onSelectCardSize: (String) -> Unit,
    onToggleShowCardMeta: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    folderTitle: (@Composable () -> Unit)? = null,
    logo: (@Composable () -> Unit)? = null,
    leadingAction: (@Composable () -> Unit)? = null,
    folderAction: (() -> Unit)? = null,
) {
    val motion = RevoTheme.motion
    val horizontalPad = 16.dp
    val scrimTopAlpha by animateFloatAsState(
        targetValue = when {
            hasCustomBg && isScrolled -> 0.24f
            hasCustomBg -> 0f
            isScrolled -> 0.52f
            else -> 0f
        },
        animationSpec = motion.exitTween(220),
        label = "GalleryTopScrimTop",
    )
    val scrimMidAlpha by animateFloatAsState(
        targetValue = when {
            hasCustomBg && isScrolled -> 0.08f
            hasCustomBg -> 0f
            isScrolled -> 0.18f
            else -> 0f
        },
        animationSpec = motion.exitTween(220),
        label = "GalleryTopScrimMid",
    )
    val scrimColor = if (hasCustomBg) Color.Black else colors.bg
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        scrimColor.copy(alpha = scrimTopAlpha),
                        scrimColor.copy(alpha = scrimMidAlpha),
                        Color.Transparent,
                    ),
                ),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = horizontalPad, vertical = 10.dp),
        ) {
            AnimatedContent(
                targetState = isSearchActive && !isSelectMode,
                transitionSpec = {
                    if (motion == RevoMotion.Off) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (fadeIn(motion.exitTween(180)) +
                            scaleIn(motion.enterSpring(), initialScale = 0.92f,
                                transformOrigin = TransformOrigin(0.92f, 0.5f)))
                            .togetherWith(fadeOut(motion.exitTween(110)) +
                                scaleOut(motion.exitTween(130), targetScale = 0.94f,
                                    transformOrigin = TransformOrigin(0.92f, 0.5f)))
                    }
                },
                label = "GalleryHeaderSearchSwitch",
            ) { searching ->
                if (searching) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        GalleryFloatingSearchBar(
                            query = searchQuery,
                            resultCount = itemCount,
                            onQueryChange = onSearchQueryChange,
                            onClose = onCloseSearch,
                            colors = colors,
                            capsule = capsule,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 520.dp),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            AnimatedContent(
                                targetState = when {
                                    isSelectMode -> "SELECT"
                                    folderTitle != null -> "FOLDER"
                                    else -> "GALLERY"
                                },
                                transitionSpec = {
                                    if (motion == RevoMotion.Off) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else if (targetState == "FOLDER") {
                                        (slideInHorizontally(motion.enterSpring()) { it / 3 } +
                                            fadeIn(motion.exitTween(200)))
                                            .togetherWith(
                                                slideOutHorizontally(motion.exitTween(170)) { -it / 3 } +
                                                    fadeOut(motion.exitTween(150)),
                                            )
                                    } else if (initialState == "FOLDER") {
                                        (slideInHorizontally(motion.enterSpring()) { -it / 3 } +
                                            fadeIn(motion.exitTween(200)))
                                            .togetherWith(
                                                slideOutHorizontally(motion.exitTween(170)) { it / 3 } +
                                                    fadeOut(motion.exitTween(150)),
                                            )
                                    } else {
                                        fadeIn(motion.exitTween(180)).togetherWith(fadeOut(motion.exitTween(140)))
                                    }
                                },
                                label = "GalleryHeaderTitleState",
                            ) { state ->
                            when (state) {
                                "FOLDER" -> folderTitle?.invoke()
                                "SELECT" -> {
                                    Row(
                                        modifier = Modifier
                                            .height(42.dp)
                                            .then(capsule())
                                            .padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(colors.accent),
                                        )
                                        AnimatedContent(
                                            targetState = selectedCount,
                                            transitionSpec = {
                                                if (motion == RevoMotion.Off) {
                                                    EnterTransition.None togetherWith ExitTransition.None
                                                } else if (targetState > initialState) {
                                                    (slideInVertically(motion.exitTween(170)) { -it / 2 } +
                                                        fadeIn(motion.exitTween(170)))
                                                        .togetherWith(
                                                            slideOutVertically(motion.exitTween(130)) {
                                                                it / 2
                                                            } + fadeOut(motion.exitTween(130)),
                                                        )
                                                } else {
                                                    (slideInVertically(motion.exitTween(170)) { it / 2 } +
                                                        fadeIn(motion.exitTween(170)))
                                                        .togetherWith(
                                                            slideOutVertically(motion.exitTween(130)) {
                                                                -it / 2
                                                            } + fadeOut(motion.exitTween(130)),
                                                        )
                                                }
                                            },
                                            label = "GallerySelectedCountAnim",
                                        ) { count ->
                                            Text(
                                                text = stringResource(Res.string.gallery_selected_count, count),
                                                color = colors.text,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                style = TextStyle(fontFeatureSettings = "tnum"),
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    Row(
                                        modifier = Modifier
                                            .height(42.dp)
                                            .then(capsule())
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    ) {
                                        if (logo != null) {
                                            logo()
                                        } else {
                                            Icon(
                                                painter = painterResource(Res.drawable.ic_reverie_logo),
                                                contentDescription = null,
                                                tint = colors.accent,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        Text(
                                            text = stringResource(Res.string.gallery_title),
                                            color = colors.text,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = (-0.2).sp,
                                            maxLines = 1,
                                        )
                                        AnimatedContent(
                                            targetState = itemCount,
                                            transitionSpec = {
                                                if (motion == RevoMotion.Off) {
                                                    EnterTransition.None togetherWith ExitTransition.None
                                                } else {
                                                    fadeIn(motion.exitTween(200))
                                                        .togetherWith(fadeOut(motion.exitTween(130)))
                                                }
                                            },
                                            label = "GalleryItemCountAnim",
                                        ) { count ->
                                            // Some desktop fonts give digits a shorter line than the surrounding title.
                                            val lineHeight = with(LocalDensity.current) { 14.sp.toDp() }
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(colors.panelHi.copy(alpha = 0.82f))
                                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                                                    .heightIn(min = lineHeight),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = "$count",
                                                    color = colors.subText,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        }
                        Spacer(Modifier.width(12.dp))
                        AnimatedContent(
                            targetState = isSelectMode,
                            transitionSpec = {
                                if (motion == RevoMotion.Off) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    (fadeIn(motion.exitTween(180)) +
                                        scaleIn(motion.enterSpring(), initialScale = 0.90f,
                                            transformOrigin = TransformOrigin(1f, 0.5f)))
                                        .togetherWith(fadeOut(motion.exitTween(120)) +
                                            scaleOut(motion.exitTween(140), targetScale = 0.92f,
                                                transformOrigin = TransformOrigin(1f, 0.5f)))
                                }
                            },
                            label = "GalleryHeaderRightActionSwitch",
                        ) { selecting ->
                            if (selecting) {
                                SelectModeHeaderCapsule(
                                    colors = colors,
                                    capsule = capsule,
                                    allSelected = allSelected,
                                    onToggleSelectAll = onToggleSelectAll,
                                    onDone = onDoneSelect,
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (isWide && onEnterSelectMode != null) {
                                        val selectPillInteraction = remember { MutableInteractionSource() }
                                        Row(
                                            modifier = Modifier
                                                .height(42.dp)
                                                .pressScale(selectPillInteraction, pressedScale = 0.94f)
                                                .then(capsule())
                                                .liquidHighlight(
                                                    selectPillInteraction,
                                                    if (colors.isDarkTheme()) Color.White else colors.accent,
                                                    radius = 30.dp,
                                                )
                                                .clickable(
                                                    interactionSource = selectPillInteraction,
                                                    indication = null,
                                                    onClick = onEnterSelectMode,
                                                )
                                                .padding(horizontal = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                painter = painterResource(Res.drawable.ic_circle_check),
                                                contentDescription = null,
                                                tint = colors.icon,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = stringResource(Res.string.gallery_select),
                                                color = colors.text,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier
                                            .height(42.dp)
                                            .then(capsule())
                                            .padding(horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        leadingAction?.invoke()
                                        GalleryHeaderIconButton(
                                            iconRes = Res.drawable.ic_search,
                                            contentDescription = stringResource(Res.string.common_search),
                                            colors = colors,
                                            onClick = onOpenSearch,
                                        )
                                        if (folderAction != null) {
                                            GalleryHeaderIconButton(
                                                iconRes = Res.drawable.ic_book_3d,
                                                contentDescription = stringResource(Res.string.book3d_open),
                                                colors = colors,
                                                onClick = folderAction,
                                            )
                                        }
                                        Box {
                                            GalleryHeaderIconButton(
                                                iconRes = Res.drawable.ic_dots_vertical,
                                                contentDescription = stringResource(Res.string.common_more),
                                                colors = colors,
                                                expanded = showMoreMenu,
                                                onClick = { onToggleMoreMenu(true) },
                                            )
                                            RevoDropdownMenu(
                                                expanded = showMoreMenu,
                                                onDismissRequest = { onToggleMoreMenu(false) },
                                            ) {
                                                RevoDropdownMenuItem(
                                                    text = stringResource(Res.string.common_import),
                                                    leadingIcon = { GalleryMenuIcon(Res.drawable.ic_import) },
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onImportClick()
                                                    },
                                                )
                                                if (onEnterSelectMode != null) RevoDropdownMenuItem(
                                                    text = stringResource(Res.string.gallery_select),
                                                    leadingIcon = { GalleryMenuIcon(Res.drawable.ic_circle_check) },
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onEnterSelectMode()
                                                    },
                                                )
                                                if (onNewStackClick != null) RevoDropdownMenuItem(
                                                    text = stringResource(Res.string.gallery_new_stack),
                                                    leadingIcon = { GalleryMenuIcon(Res.drawable.ic_folder_plus) },
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onNewStackClick()
                                                    },
                                                )
                                                GalleryMenuDivider(colors)
                                                Text(
                                                    text = stringResource(Res.string.gallery_card_size_title),
                                                    color = colors.subText,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                                )
                                                GalleryCardSizeSelector(
                                                    selectedSize = cardSize,
                                                    colors = colors,
                                                    onSelectSize = onSelectCardSize,
                                                )
                                                RevoDropdownMenuItem(
                                                    text = stringResource(Res.string.gallery_show_card_meta),
                                                    leadingIcon = { GalleryMenuIcon(Res.drawable.ic_info_circle) },
                                                    selected = showMeta,
                                                    onClick = { onToggleShowCardMeta(!showMeta) },
                                                )
                                                GalleryMenuDivider(colors)
                                                Text(
                                                    text = stringResource(Res.string.gallery_sort_title),
                                                    color = colors.subText,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                                )
                                                SortMenuOption(
                                                    label = stringResource(Res.string.gallery_sort_modified),
                                                    selected = sortMode == "MODIFIED",
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onSelectSortMode("MODIFIED")
                                                    },
                                                )
                                                SortMenuOption(
                                                    label = stringResource(Res.string.gallery_sort_name),
                                                    selected = sortMode == "NAME",
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onSelectSortMode("NAME")
                                                    },
                                                )
                                                SortMenuOption(
                                                    label = stringResource(Res.string.gallery_sort_strokes),
                                                    selected = sortMode == "STROKES",
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onSelectSortMode("STROKES")
                                                    },
                                                )
                                                if (onAutoSaveHistoryClick != null || onRefreshClick != null) {
                                                    GalleryMenuDivider(colors)
                                                }
                                                if (onAutoSaveHistoryClick != null) RevoDropdownMenuItem(
                                                    text = stringResource(Res.string.auto_save_history_title),
                                                    leadingIcon = { GalleryMenuIcon(Res.drawable.ic_clock) },
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onAutoSaveHistoryClick()
                                                    },
                                                )
                                                if (onRefreshClick != null) RevoDropdownMenuItem(
                                                    text = stringResource(Res.string.gallery_refresh),
                                                    leadingIcon = { GalleryMenuIcon(Res.drawable.ic_refresh) },
                                                    onClick = {
                                                        onToggleMoreMenu(false)
                                                        onRefreshClick()
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SortMenuOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    RevoDropdownMenuItem(
        text = label,
        selected = selected,
        onClick = onClick,
    )
}

@Composable
private fun GalleryCardSizeSelector(
    selectedSize: String,
    colors: HomePalette,
    onSelectSize: (String) -> Unit,
) {
    val options = listOf(
        "COMPACT" to stringResource(Res.string.gallery_card_size_compact),
        "STANDARD" to stringResource(Res.string.gallery_card_size_standard),
        "LARGE" to stringResource(Res.string.gallery_card_size_large),
    )
    val selectedIndex = options.indexOfFirst { it.first == selectedSize }.coerceAtLeast(0)
    RevoSegmentedBar(
        count = options.size,
        selectedIndex = selectedIndex,
        onSelect = { index ->
            options.getOrNull(index)?.let { onSelectSize(it.first) }
        },
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(min = 168.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .height(34.dp),
        trackColor = colors.panel.copy(alpha = 0.72f),
        pillColor = colors.accent,
        trackCornerRadius = RevoTheme.corners.md,
        pillCornerRadius = RevoTheme.corners.sm,
        trackPadding = 3.dp,
    ) { index, isActive ->
        Text(
            text = options[index].second,
            color = if (isActive) colors.onAccent else colors.subText,
            fontSize = 11.5.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SelectModeHeaderCapsule(
    colors: HomePalette,
    capsule: @Composable () -> Modifier,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onDone: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val selectAllInteraction = remember { MutableInteractionSource() }
    val doneInteraction = remember { MutableInteractionSource() }
    val dividerColor = (if (colors.isDarkTheme()) Color.White else Color.Black).copy(alpha = 0.10f)
    Row(
        modifier = Modifier
            .height(42.dp)
            .then(capsule())
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .pressScale(selectAllInteraction, pressedScale = 0.94f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = selectAllInteraction,
                    indication = null,
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggleSelectAll()
                }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = stringResource(
                    if (allSelected) Res.string.gallery_deselect_all else Res.string.gallery_select_all,
                ),
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            modifier = Modifier
                .width(0.5.dp)
                .height(16.dp)
                .background(dividerColor),
        )
        Box(
            modifier = Modifier
                .pressScale(doneInteraction, pressedScale = 0.94f)
                .clip(CircleShape)
                .background(colors.accent.copy(alpha = 0.14f))
                .clickable(
                    interactionSource = doneInteraction,
                    indication = null,
                    onClick = onDone,
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = stringResource(Res.string.common_done),
                color = colors.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun GalleryFloatingSearchBar(
    query: String,
    resultCount: Int,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    colors: HomePalette,
    capsule: @Composable () -> Modifier,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    Row(
        modifier = modifier
            .height(44.dp)
            .then(capsule())
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GalleryHeaderIconButton(
            iconRes = Res.drawable.ic_arrow_left,
            contentDescription = stringResource(Res.string.common_back),
            colors = colors,
            tint = colors.text,
            onClick = {
                focusManager.clearFocus()
                onClose()
            },
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(Res.string.gallery_search_hint),
                    color = colors.subText.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                textStyle = TextStyle(
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.panelHi)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = "$resultCount",
                    color = colors.subText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            GalleryHeaderIconButton(
                iconRes = Res.drawable.ic_x,
                contentDescription = stringResource(Res.string.gallery_empty_clear_search),
                colors = colors,
                tint = colors.subText,
                onClick = { onQueryChange("") },
            )
        }
    }
}

@Composable
internal fun GalleryMenuIcon(icon: DrawableResource) {
    Icon(painterResource(icon), null, Modifier.size(18.dp))
}

@Composable
fun GalleryBadge(
    text: String,
    icon: androidx.compose.ui.graphics.painter.Painter? = null,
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
        if (icon != null) {
            Icon(
                painter = icon,
                contentDescription = if (dense) text else null,
                tint = contentColor,
                modifier = Modifier.size(if (dense) 11.dp else 10.dp),
            )
        }
        // 窄卡片 (手机三列) 只留图标, 文字角标会和相邻角标互相压住
        if (!dense || icon == null) {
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
