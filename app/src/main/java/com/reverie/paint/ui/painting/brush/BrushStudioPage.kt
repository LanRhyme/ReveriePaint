/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

enum class StudioTab(val titleRes: Int, val iconRes: Int) {
    GENERAL(R.string.brush_studio_tab_general, R.drawable.ic_sliders),
    TIP(R.string.brush_studio_tab_tip, R.drawable.ic_pencil),
    STROKE(R.string.brush_studio_tab_stroke, R.drawable.ic_brush_quick),
    DYNAMICS(R.string.brush_studio_tab_dynamics, R.drawable.ic_line),
    COLOR(R.string.brush_studio_tab_color, R.drawable.ic_palette),
    TEXTURE(R.string.brush_studio_tab_texture, R.drawable.ic_grid),
    MASKING(R.string.brush_studio_tab_masking, R.drawable.ic_layers),
    PRESET(R.string.brush_studio_tab_engine, R.drawable.ic_settings),
}

@Composable
fun BrushStudioPage(
    vm: PaintViewModel,
    presetIndex: Int,
    onBack: () -> Unit,
    hazeState: HazeState? = null,
) = PaintingRevoTheme(vm) {
    val motion = RevoTheme.motion
    val handleClose = {
        vm.flushBrushStudioChanges()
        onBack()
    }
    BackHandler { handleClose() }

    val context = LocalContext.current
    val tipImportedToast = stringResource(R.string.brush_studio_toast_tip_imported)
    val tipImportFailedToast = stringResource(R.string.brush_studio_toast_tip_import_failed)
    val brushCreatedToast = stringResource(R.string.brush_studio_toast_created)
    val revertToast = stringResource(R.string.brush_studio_revert_toast)
    val preset = vm.brushPresets.firstOrNull { it.index == presetIndex }
    var selectedTab by remember { mutableStateOf(StudioTab.GENERAL) }
    var showMenu by remember { mutableStateOf(false) }
    var showNewBrushDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var pendingAction by remember(preset?.id) { mutableStateOf<BrushPresetAction?>(null) }
    val requestReset: () -> Unit = { preset?.let { pendingAction = BrushPresetAction.Reset(it) } }
    val requestDelete: () -> Unit = { preset?.let { pendingAction = BrushPresetAction.Delete(it) } }
    var exportSelection by remember { mutableStateOf<BrushExportSelection?>(null) }
    var showRevertConfirmDialog by remember(preset?.id) { mutableStateOf(false) }
    var reverting by remember(preset?.id) { mutableStateOf(false) }
    val revertFailed = stringResource(R.string.brush_studio_revert_failed)
    var showTipPickerModal by remember { mutableStateOf(false) }
    var showMaskingTipPickerModal by remember { mutableStateOf(false) }
    var showPatternPickerModal by remember { mutableStateOf(false) }

    // 三个导入入口都是"读 URI -> 解码/落地资源"的阻塞 IO, 不能占主线程
    // (线上 ANR 里 CreatePage 的图片导入就是这么卡死的, 这里同类)
    val ioScope = rememberCoroutineScope()

    // 进入工作台时捕获初始参数快照
    LaunchedEffect(preset?.id) {
        vm.captureBrushStudioSnapshot()
    }

    // SAF Import Launcher for brush preset (.kpp, .bundle, .gbr, .png)
    val importBrushLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importBrushFromUri(uri)
        }
    }

    // 区分主笔尖与副笔尖的自定义贴图导入目标
    var importTipForMasking by remember { mutableStateOf(false) }

    var allTipItems by remember { mutableStateOf<List<BrushTipItem>>(emptyList()) }
    LaunchedEffect(context) {
        allTipItems = withContext(Dispatchers.IO) { buildTipItems(context) }
    }

    var allPatternItems by remember { mutableStateOf<List<PatternItem>>(emptyList()) }
    LaunchedEffect(context) {
        allPatternItems = withContext(Dispatchers.IO) { buildPatternItems(context) }
    }

    // SAF Import Launcher for Custom Brush Tip Image (.png, .jpg, .gbr, .gih)
    val importTipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val targetMasking = importTipForMasking
            ioScope.launch {
                val res = withContext(Dispatchers.IO) { vm.importCustomBrushTip(uri, assignToMainTip = false) }
                if (res != null) {
                    if (targetMasking) {
                        vm.updateBrushMaskingTipAsset(res)
                    } else {
                        vm.updateBrushTipAsset(res)
                    }
                    allTipItems = withContext(Dispatchers.IO) { buildTipItems(context) }
                    Toast.makeText(context, tipImportedToast, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, tipImportFailedToast, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // SAF Import Launcher for Custom Texture Pattern (.pat, .png, .jpg)
    val importPatternLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            ioScope.launch {
                val res = withContext(Dispatchers.IO) { vm.importCustomPattern(uri, assignToTexture = false) }
                if (res != null) {
                    vm.updateBrushTexturePattern(res)
                    allPatternItems = withContext(Dispatchers.IO) { buildPatternItems(context) }
                    Toast.makeText(context, context.getString(R.string.brush_studio_pattern_toast_imported, res), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, context.getString(R.string.brush_studio_pattern_toast_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // SAF / Photo Picker Import Launcher for Custom Brush Thumbnail Image (PNG, JPG, WebP, etc.)
    val importThumbnailLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            ioScope.launch {
                val ok = withContext(Dispatchers.IO) { vm.importPresetThumbnail(uri, presetIndex) }
                if (!ok) {
                    Toast.makeText(context, context.getString(R.string.brush_studio_toast_thumbnail_import_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // 手机端折叠状态及试画板跨折叠保留会话
    var scratchpadVisible by remember { mutableStateOf(true) }
    var scratchpadExpanded by remember { mutableStateOf(false) }
    val scratchpadSession = remember { ScratchpadSessionState(vm.brushColor) }



    val colors = RevoTheme.colors
    val pageBg = colors.bg
    val panelBg = colors.panel
    val cardBg = colors.panelHi
    val borderCol = colors.text.copy(alpha = 0.08f)
    val textMain = colors.text
    val textSub = colors.subText

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBg)
            .systemHoverIcon(context),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            val isWideScreen = maxWidth >= 600.dp
            Column(modifier = Modifier.fillMaxSize()) {
                // ---- Top Header Bar ----
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(panelBg)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PaintingIconButton(
                        R.drawable.ic_arrow_left,
                        stringResource(R.string.brush_studio_back_canvas),
                        handleClose,
                        size = 34.dp,
                        tint = textMain,
                    )

                    Text(
                        stringResource(R.string.brush_studio_workbench),
                        color = textMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    Spacer(Modifier.width(8.dp))

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RevoTheme.corners.sm))
                            .background(colors.panelHi)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            preset?.name ?: stringResource(R.string.brush_studio_custom_brush),
                            color = textSub,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    // 还原修改动作
                    val hasChanges = vm.hasBrushStudioChanges()
                    PaintingIconButton(
                        R.drawable.ic_refresh,
                        stringResource(R.string.brush_studio_revert_changes),
                        onClick = {
                            if (hasChanges) {
                                showRevertConfirmDialog = true
                            }
                        },
                        tint = if (hasChanges) colors.accent else textSub.copy(alpha = 0.45f),
                        iconSize = 17.dp,
                    )

                    // 试画台折叠切换 (仅窄屏/手机端显示)
                    if (!isWideScreen) {
                        PaintingIconButton(
                            R.drawable.ic_pencil,
                            stringResource(if (scratchpadVisible) R.string.scratchpad_collapse else R.string.scratchpad_expand),
                            onClick = { scratchpadVisible = !scratchpadVisible },
                            tint = if (scratchpadVisible) colors.accent else textSub,
                            iconSize = 17.dp,
                        )
                    }

                // 新建笔刷
                PaintingIconButton(
                    R.drawable.ic_plus,
                    stringResource(R.string.brush_studio_new_brush),
                    { showNewBrushDialog = true },
                    tint = textSub,
                    iconSize = 17.dp,
                )

                // 复制笔刷
                PaintingIconButton(R.drawable.ic_copy, stringResource(R.string.brush_studio_duplicate_brush), {
                    if (vm.brushPresets.any { it.index == presetIndex }) {
                        vm.duplicateBrushPreset(presetIndex)
                    }
                }, tint = textSub, iconSize = 17.dp)

                // 导入笔刷
                PaintingIconButton(
                    R.drawable.ic_export_tab,
                    stringResource(R.string.brush_studio_import_brush),
                    { importBrushLauncher.launch(arrayOf("*/*")) },
                    tint = textSub,
                    iconSize = 17.dp,
                )

                // 溢出菜单
                Box {
                    PaintingIconButton(
                        R.drawable.ic_dots_vertical,
                        stringResource(R.string.brush_studio_more_ops),
                        { showMenu = true },
                        tint = textSub,
                        iconSize = 17.dp,
                    )

                    RevoDropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                    ) {
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.brush_studio_rename_brush),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_rename) },
                            onClick = {
                                showMenu = false
                                showRenameDialog = true
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.brush_studio_import_thumbnail),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_image) },
                            onClick = {
                                showMenu = false
                                importThumbnailLauncher.launch("image/*")
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.brush_share_action),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_share) },
                            onClick = {
                                showMenu = false
                                preset?.let { vm.shareBrushPreset(context, it.id) }
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.brush_export_group_action),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_export) },
                            onClick = {
                                showMenu = false
                                preset?.let { exportSelection = vm.brushExportSelection(it.group) }
                            },
                        )
                        RevoDropdownMenuItem(
                            text = stringResource(R.string.brush_studio_reset_params),
                            leadingIcon = { PaintingMenuIcon(R.drawable.ic_refresh) },
                            onClick = {
                                showMenu = false
                                requestReset()
                            },
                        )
                        if (preset?.isBuiltIn == false) {
                            RevoDropdownMenuItem(
                                text = stringResource(R.string.brush_studio_delete_brush),
                                leadingIcon = { PaintingMenuIcon(R.drawable.ic_trash) },
                                isDestructive = true,
                                onClick = {
                                    showMenu = false
                                    requestDelete()
                                },
                            )
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth().height(0.8.dp).background(colors.text.copy(alpha = 0.06f)))

            // ---- 参数面板卡片内容 ----
            @Composable
            fun ParameterCards(modifier: Modifier = Modifier) {
                val paramScroll = rememberScrollState()
                Box(modifier = modifier) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(paramScroll)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                    // W-16：迁移时标 migrated_possibly_modified 的导入笔刷，提示原件可能被旧版改写过
                    val possiblyModified = preset?.id?.let { com.reverie.paint.core.brushstore.BrushApplicability.possiblyModified(it) } == true
                    if (possiblyModified) {
                        Text(
                            stringResource(R.string.brush_possibly_modified_hint),
                            color = colors.accent,
                            fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        )
                    }
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = {
                            if (motion == RevoMotion.Off) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                val forward = targetState.ordinal >= initialState.ordinal
                                (fadeIn(motion.enterSpring()) + slideInHorizontally(motion.enterSpring()) {
                                    if (forward) it / 8 else -it / 8
                                }).togetherWith(
                                    fadeOut(motion.exitTween(100)) + slideOutHorizontally(motion.exitTween(110)) {
                                        if (forward) -it / 8 else it / 8
                                    },
                                )
                            }
                        },
                        label = "studioTabAnim",
                    ) { tab ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            when (tab) {
                                StudioTab.GENERAL -> GeneralTabContent(
                                    vm = vm,
                                    textMain = textMain,
                                    textSub = textSub,
                                )
                                StudioTab.TIP -> TipTabContent(
                                    vm = vm,
                                    allTips = allTipItems,
                                    onOpenTipPicker = { showTipPickerModal = true },
                                    cardBg = cardBg,
                                    borderCol = borderCol,
                                    textMain = textMain,
                                    textSub = textSub,
                                )
                                StudioTab.STROKE -> StrokeTabContent(
                                    vm = vm,
                                    textMain = textMain,
                                    textSub = textSub,
                                )
                                StudioTab.DYNAMICS -> DynamicsTabContent(
                                    vm = vm,
                                    cardBg = cardBg,
                                    borderCol = borderCol,
                                    textMain = textMain,
                                    textSub = textSub,
                                )
                                StudioTab.COLOR -> ColorTabContent(
                                    vm = vm,
                                    cardBg = cardBg,
                                    borderCol = borderCol,
                                    textMain = textMain,
                                    textSub = textSub,
                                )
                                StudioTab.TEXTURE -> TextureTabContent(
                                    vm = vm,
                                    allPatterns = allPatternItems,
                                    onOpenPatternPicker = { showPatternPickerModal = true },
                                    textMain = textMain,
                                    textSub = textSub,
                                )
                                StudioTab.MASKING -> MaskingTabContent(
                                    vm = vm,
                                    allTips = allTipItems,
                                    onOpenMaskingTipPicker = { showMaskingTipPickerModal = true },
                                    textMain = textMain,
                                    textSub = textSub,
                                )
                                StudioTab.PRESET -> PresetTabContent(
                                    vm = vm,
                                    presetIndex = presetIndex,
                                    preset = preset,
                                    cardBg = cardBg,
                                    borderCol = borderCol,
                                    textMain = textMain,
                                    textSub = textSub,
                                    onDuplicate = {
                                        if (vm.brushPresets.any { it.index == presetIndex }) {
                                            vm.duplicateBrushPreset(presetIndex)
                                        }
                                    },
                                    onRename = { showRenameDialog = true },
                                    onExportGroup = {
                                        preset?.let { exportSelection = vm.brushExportSelection(it.group) }
                                    },
                                    onReset = requestReset,
                                    onDelete = requestDelete,
                                    onImportThumbnail = { importThumbnailLauncher.launch("image/*") },
                                )
                            }
                        }
                    }
                    }
                    RevoTopRightScrollIndicator(
                        scrollState = paramScroll,
                        topPadding = 8.dp,
                        endPadding = 4.dp,
                        minOverflowRatio = 0.75f,
                        minOverflowDp = 180.dp,
                    )
                }
            }

            // 折叠状态下的快速呼出栏
            @Composable
            fun CollapsedScratchpadBar() {
                val barInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .pressScale(barInteraction)
                        .clip(Theme.cornerShape(10.dp))
                        .background(colors.panel)
                        .clickable(interactionSource = barInteraction, indication = null) { scratchpadVisible = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(painterResource(R.drawable.ic_pencil), contentDescription = null, tint = textSub, modifier = Modifier.size(13.dp))
                        Text(stringResource(R.string.brush_studio_scratchpad_toggle), color = textSub, fontSize = 11.sp)
                    }
                    Text(stringResource(R.string.scratchpad_expand), color = colors.accent, fontSize = 11.sp)
                }
            }

            // ---- 自适应工作区 (宽屏/平板左右分栏，窄屏/手机顶部Tab胶囊) ----
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (isWideScreen) {
                    // 宽屏模式：左侧参数区（内含 148dp 导航导轨 + 参数卡片）+ 右侧全高试画板
                    Row(modifier = Modifier.fillMaxSize()) {
                        Row(modifier = Modifier.weight(1.22f).fillMaxHeight()) {
                            // 148dp 导轨
                            Column(
                                modifier = Modifier
                                    .width(148.dp)
                                    .fillMaxHeight()
                                    .background(panelBg)
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = 10.dp, horizontal = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                StudioTab.entries.forEach { tab ->
                                    val sel = tab == selectedTab
                                    val navInteraction = remember { MutableInteractionSource() }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .pressScale(navInteraction)
                                            .clip(RoundedCornerShape(RevoTheme.corners.md))
                                            .background(
                                                if (sel) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                                            )
                                            .clickable(interactionSource = navInteraction, indication = null) { selectedTab = tab }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            painterResource(tab.iconRes),
                                            contentDescription = null,
                                            tint = if (sel) colors.accent else textSub,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = stringResource(tab.titleRes),
                                            color = if (sel) colors.accent else textMain,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .width(0.8.dp).fillMaxHeight().background(colors.text.copy(alpha = 0.06f)),
                            )

                            ParameterCards(modifier = Modifier.weight(1f).fillMaxHeight().background(pageBg))
                        }

                        Box(
                            modifier = Modifier
                                .width(0.8.dp).fillMaxHeight().background(colors.text.copy(alpha = 0.06f)),
                        )

                        // 右侧独立全高试画板
                        BrushStudioScratchpadPanel(
                            vm = vm,
                            session = scratchpadSession,
                            modifier = Modifier
                                .weight(0.88f)
                                .fillMaxHeight()
                                .padding(8.dp),
                            isCollapsible = false,
                            onImportThumbnail = { importThumbnailLauncher.launch("image/*") },
                        )
                    }
                } else {
                    // 窄屏/手机模式：顶部自适应居中滚动 Tab 胶囊栏 + 折叠式试画卡片 + 参数区
                    val tabListState = rememberLazyListState()
                    LaunchedEffect(selectedTab) {
                        tabListState.animateScrollToItem(selectedTab.ordinal)
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        LazyRow(
                            state = tabListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(panelBg),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            items(StudioTab.entries) { tab ->
                                val sel = tab == selectedTab
                                val tabInteraction = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .pressScale(tabInteraction)
                                        .clip(Theme.cornerShape(10.dp))
                                        .background(if (sel) colors.accent.copy(alpha = 0.16f) else colors.panelHi)
                                        .clickable(interactionSource = tabInteraction, indication = null) { selectedTab = tab }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            painterResource(tab.iconRes),
                                            contentDescription = null,
                                            tint = if (sel) colors.accent else textSub,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            stringResource(tab.titleRes),
                                            color = if (sel) colors.accent else textMain,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }

                        Box(Modifier.fillMaxWidth().height(0.8.dp).background(colors.text.copy(alpha = 0.06f)))

                        if (scratchpadVisible) {
                            // 固定档位切换高度，避免 animateDpAsState 每帧触发 onSizeChanged 导致试画板重建/闪烁风暴
                            val scratchpadHeight = if (scratchpadExpanded) 220.dp else 140.dp
                            BrushStudioScratchpadPanel(
                                vm = vm,
                                session = scratchpadSession,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(scratchpadHeight)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                isCollapsible = true,
                                isExpanded = scratchpadExpanded,
                                onToggleExpanded = { scratchpadExpanded = !scratchpadExpanded },
                                onClose = { scratchpadVisible = false },
                                onImportThumbnail = { importThumbnailLauncher.launch("image/*") },
                            )
                        } else {
                            CollapsedScratchpadBar()
                        }

                        Box(Modifier.fillMaxWidth().height(0.8.dp).background(colors.text.copy(alpha = 0.06f)))
                        ParameterCards(modifier = Modifier.fillMaxWidth().weight(1f))
                    }
                }
            }
            }
        }

        // 浮窗笔尖选择器
        if (showTipPickerModal) {
            BrushTipPickerModal(
                allTips = allTipItems,
                currentAsset = vm.brushTipAsset,
                onSelectTip = { asset ->
                    vm.updateBrushTipAsset(asset)
                    showTipPickerModal = false
                },
                onImportTip = {
                    importTipForMasking = false
                    importTipLauncher.launch(arrayOf("*/*"))
                },
                onDismiss = { showTipPickerModal = false },
                cardBg = cardBg,
                borderCol = borderCol,
                textMain = textMain,
                textSub = textSub,
            )
        }

        if (showMaskingTipPickerModal) {
            BrushTipPickerModal(
                allTips = allTipItems,
                currentAsset = vm.brushMaskingTipAsset,
                onSelectTip = { asset ->
                    vm.updateBrushMaskingTipAsset(asset)
                    showMaskingTipPickerModal = false
                },
                onImportTip = {
                    importTipForMasking = true
                    importTipLauncher.launch(arrayOf("*/*"))
                },
                onDismiss = { showMaskingTipPickerModal = false },
                cardBg = cardBg,
                borderCol = borderCol,
                textMain = textMain,
                textSub = textSub,
            )
        }

        if (showPatternPickerModal) {
            BrushPatternPickerModal(
                allPatterns = allPatternItems,
                currentPattern = vm.brushTexturePattern,
                onSelectPattern = { pat ->
                    vm.updateBrushTexturePattern(pat)
                    showPatternPickerModal = false
                },
                onImportPattern = {
                    importPatternLauncher.launch(arrayOf("*/*"))
                },
                onDismiss = { showPatternPickerModal = false },
                cardBg = cardBg,
                borderCol = borderCol,
                textMain = textMain,
                textSub = textSub,
            )
        }

        // 对话框
        if (showNewBrushDialog) {
            StudioNewBrushDialog(
                onDismiss = { showNewBrushDialog = false },
                onCreate = { name, group ->
                    vm.createNewBrushPreset(name = name, group = group)
                    showNewBrushDialog = false
                    Toast.makeText(context, brushCreatedToast, Toast.LENGTH_SHORT).show()
                },
            )
        }

        if (showRenameDialog && preset != null) {
            TextInputGuard(vm)
            RenameBrushPresetDialog(
                initialName = preset.name,
                onDismiss = { showRenameDialog = false },
                onRename = { newName ->
                    vm.renameBrushPreset(presetIndex, newName)
                    showRenameDialog = false
                },
            )
        }

        // 还原修改确认弹窗
        if (showRevertConfirmDialog) {
            RevoConfirmDialog(
                title = stringResource(R.string.brush_studio_revert_changes),
                message = stringResource(R.string.brush_studio_revert_confirm),
                cancelText = stringResource(R.string.common_cancel),
                confirmText = stringResource(R.string.common_confirm),
                onConfirm = {
                    if (reverting) return@RevoConfirmDialog
                    reverting = true
                    vm.revertBrushStudioSnapshot { ok ->
                        reverting = false
                        showRevertConfirmDialog = false
                        Toast.makeText(context, if (ok) revertToast else revertFailed, Toast.LENGTH_SHORT).show()
                    }
                },
                onDismissRequest = { if (!reverting) showRevertConfirmDialog = false },
            )
        }

        exportSelection?.let { selection ->
            BrushBundleExportDialog(vm, selection, onDismiss = { exportSelection = null })
        }
        pendingAction?.let { action ->
            BrushPresetActionDialog(vm, action, onDismiss = { pendingAction = null })
        }
    }
}
