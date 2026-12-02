/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import com.reverie.paint.model.AdjustmentConfigCodec
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.reverie.paint.ui.theme.glassBorder
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.util.lerp
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.theme.Morandi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun LayerDetailPage(
    vm: PaintViewModel,
    index: Int,
    onBack: () -> Unit,
    onOpenBlendModes: () -> Unit,
    onOpenFilters: () -> Unit,
    onOpenFilterAdjust: (Int, String) -> Unit = { _, _ -> onOpenFilters() },
    onRename: (String) -> Unit,
) {
    val context = LocalContext.current
    val layer = vm.layers.firstOrNull { it.index == index }
    val isBg = layer?.isBackground == true
    val name = layer?.name ?: ""
    val is3DLayer = layer != null && vm.active3DLayers.containsKey(layer.id)
    if (is3DLayer) {
        Layer3DDetailPage(
            vm = vm,
            layer = layer!!,
            index = index,
            onBack = onBack,
            onRename = onRename,
        )
        return
    }
    if (layer?.isBackground == true) {
    Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .noRippleClickable(onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_chevron),
                        contentDescription = stringResource(R.string.common_back),
                        tint = Morandi.icon,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    stringResource(R.string.layer_bg_settings_title),
                    color = Morandi.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(Morandi.border))

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                var currentColor by remember { mutableIntStateOf(0xFFFFFFFF.toInt()) }
                var showBgColorPicker by remember { mutableStateOf(false) }

                val canEditBg = vm.canEditBackgroundInCollab()
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Morandi.panelHi)
                            .noRippleClickable {
                                if (vm.ensureCollabHostForBackground()) {
                                    showBgColorPicker = true
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(currentColor)),
                        )
                        Column {
                            Text(stringResource(R.string.layer_bg_color), color = Morandi.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(String.format("#%06X", 0xFFFFFF and currentColor), color = Morandi.subText, fontSize = 11.sp)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            stringResource(R.string.layer_bg_pick_color),
                            color = if (canEditBg) Morandi.accent else Morandi.subText.copy(alpha = 0.5f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            painterResource(R.drawable.ic_chevron),
                            contentDescription = null,
                            tint = if (canEditBg) Morandi.accent else Morandi.subText.copy(alpha = 0.5f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                if (showBgColorPicker) {
                    CompactColorPickerPopup(
                        title = stringResource(R.string.layer_bg_set_dialog_title),
                        initialColor = Color(currentColor),
                        onColorSelected = { col ->
                            val cInt =
                                android.graphics.Color.argb(
                                    255,
                                    (col.red * 255).toInt(),
                                    (col.green * 255).toInt(),
                                    (col.blue * 255).toInt(),
                                )
                            currentColor = cInt
                            vm.setBackgroundColor(cInt, commit = true)
                        },
                        onDismiss = { showBgColorPicker = false },
                        vm = vm,
                    )
                }
            }
        }
        return
    }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
    ) {
        // Header: < 图层设置
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .noRippleClickable(onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = stringResource(R.string.common_back),
                    tint = Morandi.icon,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                stringResource(R.string.layer_settings_title),
                color = Morandi.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Box(Modifier.fillMaxWidth().height(1.dp).background(Morandi.border))

        val isFillLayer = (layer?.nodeType == 2)
        val isFilterLayer = (layer?.nodeType == 3)
        val isStrokeLayer = (layer?.isStrokeLayer == true) || (layer?.nodeType == 6)
        val isMaskLayer = com.reverie.paint.model.LayerNodeType.isMask(layer?.nodeType ?: 0)
        val isTextLayer = layer != null && vm.activeTextLayers.containsKey(layer.id)
        val canModifyProps = !vm.collab.isActive || vm.canModifyLayerPropsInCollab(layer)
        val canToggleLock = !vm.collab.isActive || vm.canToggleLayerLockInCollab(layer)
        val canDelete = !vm.collab.isActive || vm.canDeleteLayerInCollab(layer)
        val canCopyInCollab = !vm.collab.isActive || vm.isLayerTypeSupportedInCollab(layer)

        if (isTextLayer) {
            val items = vm.activeTextLayers[layer!!.id] ?: emptyList()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (item in items) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Morandi.panelHi)
                            .noRippleClickable {
                                vm.startEditingTextLayer(layer.id, item.id)
                                onBack()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Morandi.accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_text),
                                    contentDescription = null,
                                    tint = Morandi.accent,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.text.ifBlank { stringResource(R.string.typography_edit_text) },
                                    color = Morandi.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${item.fontSize.roundToInt()}sp · ${if (item.isVertical) stringResource(R.string.typography_vertical) else stringResource(R.string.typography_horizontal)}",
                                    color = Morandi.subText,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (items.size > 1) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .noRippleClickable {
                                            vm.deleteTextItem(layer.id, item.id)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_trash),
                                        contentDescription = null,
                                        tint = Morandi.subText,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            Icon(
                                painterResource(R.drawable.ic_chevron),
                                contentDescription = null,
                                tint = Morandi.accent,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }

                // 添加文字按钮
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Morandi.panelHi.copy(alpha = 0.6f))
                        .noRippleClickable {
                            val centerX = vm.docWidth / 2f
                            val centerY = vm.docHeight / 2f
                            vm.startNewTextItem(layer.id, androidx.compose.ui.geometry.Offset(centerX, centerY))
                            vm.typographyInputFocusTrigger++
                            onBack()
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_text),
                        contentDescription = null,
                        tint = Morandi.accent,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.typography_add_text),
                        color = Morandi.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        if (isFillLayer) {
            var showPatterns by remember { mutableStateOf(false) }
            androidx.compose.material3.TextButton(
                onClick = { showPatterns = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            ) {
                Text(stringResource(R.string.pattern_layer_choose), color = Morandi.accent)
            }
            if (showPatterns) com.reverie.paint.ui.painting.panels.PatternPickerDialog(
                onSelect = { vm.setFillLayerPattern(index, it) },
                onDismiss = { showPatterns = false },
            )
            var showFillColorPicker by remember { mutableStateOf(false) }
            val currentFillColor = remember(layer?.fillColor) {
                Color(layer?.fillColor ?: 0xFFFFFFFF.toInt())
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Morandi.panelHi)
                        .noRippleClickable {
                            if (vm.ensureCollabLayerEditable(index)) {
                                showFillColorPicker = true
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(currentFillColor)
                                .border(1.dp, Morandi.border, RoundedCornerShape(6.dp)),
                    )
                    Column {
                        Text(stringResource(R.string.layer_fill_color), color = Morandi.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.layer_fill_change), color = Morandi.subText, fontSize = 11.sp)
                    }
                }
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = Morandi.icon,
                    modifier = Modifier.size(14.dp),
                )
            }

            if (showFillColorPicker) {
                CompactColorPickerPopup(
                    title = stringResource(R.string.layer_fill_select_title),
                    initialColor = currentFillColor,
                    onColorSelected = { col ->
                        val argb = android.graphics.Color.argb(
                            (col.alpha * 255).toInt(),
                            (col.red * 255).toInt(),
                            (col.green * 255).toInt(),
                            (col.blue * 255).toInt(),
                        )
                        vm.setFillLayerColor(index, argb)
                    },
                    onDismiss = { showFillColorPicker = false },
                    vm = vm,
                )
            }
        }

        if (isFilterLayer) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Morandi.accent.copy(alpha = 0.15f))
                        .noRippleClickable {
                            val json = vm.snapshotAdjustmentConfig(index)
                            val cfg = AdjustmentConfigCodec.decodeJson(json)
                            if (cfg != null) {
                                onOpenFilterAdjust(cfg.type, filterNameOf(cfg.type, context))
                            } else {
                                onOpenFilters()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_image_adjust),
                        contentDescription = null,
                        tint = Morandi.icon,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(stringResource(R.string.layer_filter_adjust_title), color = Morandi.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.layer_filter_adjust_desc), color = Morandi.subText, fontSize = 11.sp)
                    }
                }
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = Morandi.icon,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        if (isStrokeLayer) {
            var showStrokeColorPicker by remember { mutableStateOf(false) }
            var showRasterizeConfirm by remember { mutableStateOf(false) }
            val currentStrokeSize = layer?.strokeSize ?: 6
            val currentStrokeColor = layer?.strokeColor ?: 0xFF000000.toInt()
            val currentStrokePos = layer?.strokePosition ?: 0
            val currentStrokeOpacity = layer?.strokeOpacity ?: 100

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Morandi.panelHi)
                        .glassBorder(RoundedCornerShape(12.dp))
                        .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_shape_stroke),
                            contentDescription = null,
                            tint = Morandi.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            stringResource(R.string.layer_stroke_properties),
                            color = Morandi.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Stroke live state
                var localStrokeSizeFraction by remember(index, currentStrokeSize) {
                    mutableFloatStateOf(((currentStrokeSize - 1) / 99f).coerceIn(0f, 1f))
                }
                var lastStrokeSizeNs by remember(index) { mutableLongStateOf(0L) }
                val displayedSize = (1 + localStrokeSizeFraction * 99f).roundToInt()

                var localStrokeOpacityFraction by remember(index, currentStrokeOpacity) {
                    mutableFloatStateOf((currentStrokeOpacity / 100f).coerceIn(0f, 1f))
                }
                var lastStrokeOpacityNs by remember(index) { mutableLongStateOf(0L) }
                val displayedOpacity = (localStrokeOpacityFraction * 100f).roundToInt()

                val effectiveSize = (1 + localStrokeSizeFraction * 99f).roundToInt().coerceIn(1, 100)
                val effectiveOpacity = (localStrokeOpacityFraction * 100f).roundToInt().coerceIn(0, 100)

                // 1. Stroke Size Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.layer_stroke_size),
                            color = Morandi.subText,
                            fontSize = 12.sp,
                        )
                        Text(
                            "${displayedSize} px",
                            color = Morandi.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    ReSlider(
                        value = localStrokeSizeFraction,
                        onValue = {
                            localStrokeSizeFraction = it
                            val now = System.nanoTime()
                            if (now - lastStrokeSizeNs > 50_000_000L) {
                                lastStrokeSizeNs = now
                                val sz = (1 + it * 99f).roundToInt().coerceIn(1, 100)
                                vm.updateLayerStrokeParams(
                                    index,
                                    sz,
                                    currentStrokeColor,
                                    currentStrokePos,
                                    effectiveOpacity,
                                    preview = true,
                                )
                            }
                        },
                        onRelease = {
                            val sz = (1 + localStrokeSizeFraction * 99f).roundToInt().coerceIn(1, 100)
                            vm.updateLayerStrokeParams(
                                index,
                                sz,
                                currentStrokeColor,
                                currentStrokePos,
                                effectiveOpacity,
                                preview = false,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // 2. Stroke Color Picker
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Morandi.panel)
                            .noRippleClickable { showStrokeColorPicker = true }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(22.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(currentStrokeColor))
                                    .border(1.dp, Morandi.border, RoundedCornerShape(5.dp)),
                        )
                        Text(
                            stringResource(R.string.layer_stroke_color),
                            color = Morandi.text,
                            fontSize = 12.sp,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            String.format("#%06X", 0xFFFFFF and currentStrokeColor),
                            color = Morandi.subText,
                            fontSize = 11.sp,
                        )
                        Icon(
                            painterResource(R.drawable.ic_chevron),
                            contentDescription = null,
                            tint = Morandi.subText,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }

                if (showStrokeColorPicker) {
                    CompactColorPickerPopup(
                        title = stringResource(R.string.layer_stroke_color_dialog_title),
                        initialColor = Color(currentStrokeColor),
                        onColorSelected = { col ->
                            val cInt =
                                android.graphics.Color.argb(
                                    255,
                                    (col.red * 255).toInt(),
                                    (col.green * 255).toInt(),
                                    (col.blue * 255).toInt(),
                                )
                            vm.updateLayerStrokeParams(
                                index,
                                effectiveSize,
                                cInt,
                                currentStrokePos,
                                effectiveOpacity,
                            )
                        },
                        onDismiss = { showStrokeColorPicker = false },
                        vm = vm,
                    )
                }

                // 3. Stroke Position (Outside / Inside / Center)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.layer_stroke_position),
                        color = Morandi.subText,
                        fontSize = 12.sp,
                    )
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Morandi.panel)
                                .padding(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val positions = listOf(
                            0 to stringResource(R.string.layer_stroke_pos_outside),
                            1 to stringResource(R.string.layer_stroke_pos_inside),
                            2 to stringResource(R.string.layer_stroke_pos_center),
                        )
                        positions.forEach { (pos, label) ->
                            val isSelected = currentStrokePos == pos
                            Box(
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isSelected) Morandi.accent else Color.Transparent)
                                        .noRippleClickable {
                                            if (!isSelected) {
                                                vm.updateLayerStrokeParams(
                                                    index,
                                                    effectiveSize,
                                                    currentStrokeColor,
                                                    pos,
                                                    effectiveOpacity,
                                                )
                                            }
                                        }
                                        .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    color = if (isSelected) Morandi.onAccent else Morandi.text,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }

                // 4. Stroke Opacity Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.layer_stroke_opacity),
                            color = Morandi.subText,
                            fontSize = 12.sp,
                        )
                        Text(
                            "${displayedOpacity}%",
                            color = Morandi.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    ReSlider(
                        value = localStrokeOpacityFraction,
                        onValue = {
                            localStrokeOpacityFraction = it
                            val now = System.nanoTime()
                            if (now - lastStrokeOpacityNs > 50_000_000L) {
                                lastStrokeOpacityNs = now
                                val op = (it * 100f).roundToInt().coerceIn(0, 100)
                                vm.updateLayerStrokeParams(
                                    index,
                                    effectiveSize,
                                    currentStrokeColor,
                                    currentStrokePos,
                                    op,
                                    preview = true,
                                )
                            }
                        },
                        onRelease = {
                            val op = (localStrokeOpacityFraction * 100f).roundToInt().coerceIn(0, 100)
                            vm.updateLayerStrokeParams(
                                index,
                                effectiveSize,
                                currentStrokeColor,
                                currentStrokePos,
                                op,
                                preview = false,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // 5. Rasterize Stroke Button
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Morandi.panel)
                            .noRippleClickable { showRasterizeConfirm = true }
                            .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.layer_stroke_rasterize),
                        color = Morandi.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (showRasterizeConfirm) {
                    Dialog(onDismissRequest = { showRasterizeConfirm = false }) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(0.9f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Morandi.panel)
                                    .glassBorder(RoundedCornerShape(14.dp))
                                    .padding(18.dp),
                        ) {
                            Column {
                                Text(
                                    stringResource(R.string.layer_stroke_rasterize),
                                    color = Morandi.text,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.layer_stroke_rasterize_desc),
                                    color = Morandi.subText,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                )
                                Spacer(Modifier.height(18.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Morandi.panelHi)
                                                .clickable { showRasterizeConfirm = false }
                                                .padding(horizontal = 14.dp, vertical = 7.dp),
                                    ) {
                                        Text(stringResource(R.string.common_cancel), color = Morandi.text, fontSize = 13.sp)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Box(
                                        modifier =
                                            Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Morandi.accent)
                                                .clickable {
                                                    showRasterizeConfirm = false
                                                    vm.rasterizeCurrentLayerStroke(index)
                                                }
                                                .padding(horizontal = 14.dp, vertical = 7.dp),
                                    ) {
                                        Text(
                                            stringResource(R.string.layer_rasterize_confirm),
                                            color = Morandi.onAccent,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Blend mode row button (蒙版图层隐藏)
        if (!isMaskLayer) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .noRippleClickable {
                            if (vm.ensureCollabLayerPropsEditable(index)) {
                                onOpenBlendModes()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_layerstack),
                    contentDescription = null,
                    tint = if (canModifyProps) Morandi.icon else Morandi.subText.copy(alpha = 0.45f),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    stringResource(R.string.layer_blend_mode),
                    color = if (canModifyProps) Morandi.text else Morandi.subText.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                val curBlendName = stringResource(blendModeResId(layer?.blendMode ?: "normal"))
                Text(
                    curBlendName,
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = Morandi.subText, modifier = Modifier.size(16.dp))
            }
        }

        // 滤镜与颜色调整 (非滤镜图层且非蒙版图层时显示)
        if (layer?.isGroup != true && !isFilterLayer && !isMaskLayer) {
            val canApplyFilters = !vm.collab.isActive || vm.canEditLayerInCollab(layer)
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .noRippleClickable {
                            if (vm.ensureCollabLayerEditable(index)) {
                                onOpenFilters()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_sliders),
                    contentDescription = null,
                    tint = if (canApplyFilters) Morandi.icon else Morandi.subText.copy(alpha = 0.45f),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    stringResource(R.string.layer_filters_and_color),
                    color = if (canApplyFilters) Morandi.text else Morandi.subText.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = Morandi.subText,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (!isMaskLayer) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .height(1.dp)
                    .background(Morandi.border.copy(alpha = 0.5f)),
            )
        }

        // Opacity slider
        var localOpacity by remember(index) { mutableFloatStateOf((layer?.opacity ?: 1.0).toFloat()) }
        var startOpacity by remember(index) { mutableFloatStateOf((layer?.opacity ?: 1.0).toFloat()) }
        var isDraggingOpacity by remember(index) { mutableStateOf(false) }
        var lastOpacityNs by remember(index) { mutableLongStateOf(0L) }
        LaunchedEffect(layer?.opacity) {
            if (!isDraggingOpacity) {
                localOpacity = (layer?.opacity ?: 1.0).toFloat()
                startOpacity = localOpacity
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val opacityTitle = if (isMaskLayer) stringResource(R.string.layer_mask_opacity) else stringResource(R.string.layer_opacity)
            Text(opacityTitle, color = Morandi.text, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("${(localOpacity * 100).roundToInt()}%", color = Morandi.subText, fontSize = 13.sp)
        }
        ReSlider(
            value = localOpacity,
            onValue = {
                if (!canModifyProps) return@ReSlider
                if (!isDraggingOpacity) {
                    isDraggingOpacity = true
                    startOpacity = localOpacity
                }
                localOpacity = it
                val now = System.nanoTime()
                if (now - lastOpacityNs > 50_000_000L) {
                    lastOpacityNs = now
                    // Drag preview: no undo step, no thumbnail refresh, no
                    // immediate frame - just the throttled render
                    vm.setLayerOpacity(index, it.toDouble(), preview = true)
                }
            },
            onRelease = {
                if (!canModifyProps) {
                    vm.ensureCollabLayerPropsEditable(index)
                    return@ReSlider
                }
                isDraggingOpacity = false
                vm.commitLayerOpacityScrub(index, from = startOpacity.toDouble(), to = localOpacity.toDouble())
            },
            modifier = Modifier.padding(horizontal = 14.dp),
        )

        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .height(1.dp)
                .background(Morandi.border),
        )

        // Krita 8-color label picker (蒙版图层隐藏)
        if (!isMaskLayer) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val currentLabel = layer?.colorLabel ?: 0
                for (label in 0..8) {
                    val color = layerLabelColor(label)
                    val isSelected = currentLabel == label
                    Box(
                        modifier =
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (label == 0) Morandi.panelHi else color)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(2.dp, Morandi.accent, CircleShape)
                                    } else Modifier
                                ).clickable(enabled = canModifyProps) { vm.setLayerColorLabel(index, label) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (label == 0) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(Morandi.subText.copy(alpha = 0.5f)))
                        } else if (isSelected) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                        }
                    }
                }
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .height(1.dp)
                .background(Morandi.border),
        )

        var showGroupPicker by remember { mutableStateOf(false) }
        var showRasterizeConfirm by remember { mutableStateOf(false) }
        var showSelectionModeDialog by remember { mutableStateOf(false) }
        val triggerSelectFromLayer = {
            if (vm.hasSelection) {
                showSelectionModeDialog = true
            } else {
                vm.selectionFromLayer(index, 0)
                onBack()
                if (!vm.isLayerPanelPinned) {
                    vm.layerPanelOpen = false
                }
            }
        }
        val availableGroups =
            remember(vm.layers, vm.collab.isActive, vm.collab.selfPeerId, vm.collab.role) {
                vm.layers.filter {
                    it.isGroup && it.index != index && (!vm.collab.isActive || vm.canInsertIntoGroupInCollab(it))
                }
            }

        if (showRasterizeConfirm) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { showRasterizeConfirm = false }) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth(0.9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Morandi.panel)
                            .glassBorder(RoundedCornerShape(14.dp))
                            .padding(18.dp),
                ) {
                    Column {
                        Text(stringResource(R.string.layer_rasterize_dialog_title), color = Morandi.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.layer_rasterize_dialog_desc),
                            color = Morandi.subText,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(18.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Morandi.panelHi)
                                        .clickable { showRasterizeConfirm = false }
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text(stringResource(R.string.common_cancel), color = Morandi.text, fontSize = 13.sp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Morandi.accent)
                                        .clickable {
                                            showRasterizeConfirm = false
                                            vm.rasterizeLayer(index)
                                            onBack()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text(stringResource(R.string.layer_rasterize_confirm), color = Morandi.onAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        if (showGroupPicker) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { showGroupPicker = false }) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth(0.9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Morandi.panel)
                            .glassBorder(RoundedCornerShape(14.dp))
                            .padding(18.dp),
                ) {
                    Column {
                        Text(stringResource(R.string.layer_move_into_group_title), color = Morandi.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            if (availableGroups.isEmpty()) {
                                Text(stringResource(R.string.layer_no_other_groups), color = Morandi.subText, fontSize = 13.sp)
                            } else {
                                availableGroups.forEach { grp ->
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .noRippleClickable {
                                                    vm.moveLayerToGroup(index, grp.index)
                                                    showGroupPicker = false
                                                }.padding(vertical = 10.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.ic_folder),
                                            null,
                                            tint = Morandi.icon,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(layerDisplayName(grp.name), color = Morandi.text, fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Morandi.panelHi)
                                        .clickable { showGroupPicker = false }
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text(stringResource(R.string.common_cancel), color = Morandi.text, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        if (showSelectionModeDialog) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { showSelectionModeDialog = false }) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth(0.9f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Morandi.panel)
                            .glassBorder(RoundedCornerShape(14.dp))
                            .padding(18.dp),
                ) {
                    Column {
                        Text(
                            stringResource(if (layer?.isGroup == true) R.string.layer_op_select_from_group else R.string.layer_op_select_from_layer),
                            color = Morandi.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.selection_combine_mode_desc),
                            color = Morandi.subText,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(14.dp))

                        val modes = listOf(
                            Triple(0, R.drawable.ic_sel_mode_new, R.string.selection_mode_replace),
                            Triple(1, R.drawable.ic_sel_mode_add, R.string.selection_op_add),
                            Triple(2, R.drawable.ic_sel_mode_sub, R.string.selection_op_subtract),
                            Triple(3, R.drawable.ic_sel_mode_intersect, R.string.selection_op_intersect),
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            modes.forEach { (mode, icon, textRes) ->
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Morandi.panelHi)
                                            .clickable {
                                                showSelectionModeDialog = false
                                                vm.selectionFromLayer(index, mode)
                                                onBack()
                                                if (!vm.isLayerPanelPinned) {
                                                    vm.layerPanelOpen = false
                                                }
                                            }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painter = painterResource(icon),
                                        contentDescription = null,
                                        tint = Morandi.text,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        stringResource(textRes),
                                        color = Morandi.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Morandi.panelHi)
                                        .clickable { showSelectionModeDialog = false }
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text(stringResource(R.string.common_cancel), color = Morandi.text, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        val attachedMaskIdx = remember(vm.layers, vm.panels, index, layer) {
            if (layer == null || isMaskLayer || isBg || isFilterLayer) {
                null
            } else {
                vm.layers.getOrNull(index + 1)?.takeIf {
                    it.nodeType == com.reverie.paint.model.LayerNodeType.TRANSPARENCY_MASK &&
                        it.depth == layer.depth + 1 &&
                        vm.panelCropStateFor(it.index) == null
                }?.index
            }
        }

        if (layer?.isGroup == true) {
            // Group-specific page
            Column {
                OpItem(R.drawable.ic_rename, stringResource(R.string.layer_op_rename), enabled = canModifyProps) { onRename(name) }
                if (!isBg) {
                    if (attachedMaskIdx == null) {
                        OpItem(R.drawable.ic_crop, stringResource(R.string.layer_op_add_mask), enabled = canModifyProps) {
                            vm.addMaskToLayer(index, com.reverie.paint.model.LayerMaskType.TRANSPARENCY)
                            onBack()
                        }
                    } else {
                        OpItem(R.drawable.ic_crop, stringResource(R.string.layer_op_edit_mask), enabled = canModifyProps) {
                            vm.setCurrentLayer(attachedMaskIdx)
                            onBack()
                        }
                    }
                }
                OpItem(R.drawable.ic_trash, stringResource(R.string.layer_op_delete_group), enabled = !isBg && layer?.locked != true && canDelete) {
                    vm.removeLayer(index)
                    onBack()
                }
                OpItem(R.drawable.ic_merge_down, stringResource(R.string.layer_op_merge_group), enabled = !isBg && canDelete && canCopyInCollab) {
                    vm.flattenGroup(index)
                    onBack()
                }
                OpItem(R.drawable.ic_select, stringResource(R.string.layer_op_select_from_group)) {
                    triggerSelectFromLayer()
                }
                OpToggle(R.drawable.ic_lock, stringResource(R.string.layer_op_lock_group), layer?.locked == true || isBg, enabled = !isBg && canToggleLock) {
                    vm.setLayerLocked(index, !(layer?.locked == true))
                }
                OpToggle(R.drawable.ic_clip, stringResource(R.string.layer_op_clip), layer?.clipped == true, enabled = !isBg && canModifyProps) {
                    vm.setLayerClipped(index, !(layer?.clipped == true))
                }
                OpToggle(R.drawable.ic_alpha_inherit, stringResource(R.string.layer_op_alpha_inherit), layer?.alphaInherited == true, enabled = !isBg && canModifyProps) {
                    vm.setLayerAlphaInherited(index, !(layer?.alphaInherited == true))
                }
                OpToggle(R.drawable.ic_sliders, stringResource(R.string.layer_op_pass_through), layer?.passThrough == true, enabled = canModifyProps) {
                    vm.setGroupPassThrough(index, layer?.passThrough != true)
                }
            }
        } else if (isMaskLayer) {
            // Mask operations list
            // Toast 文案在组合期解析 (Lint: LocalContextGetResourceValueCall, 回调内禁用 context.getString)
            val invertedMsg = stringResource(R.string.layer_mask_toast_inverted)
            val appliedMsg = stringResource(R.string.layer_mask_toast_applied)
            val clearedMsg = stringResource(R.string.layer_mask_toast_cleared)
            val selectionActivatedMsg = stringResource(R.string.layer_mask_toast_selection_activated)
            val removedMsg = stringResource(R.string.layer_mask_toast_removed)
            val canEditMask = !vm.collab.isActive || vm.canEditLayerInCollab(layer)
            Column {
                OpToggle(R.drawable.ic_eye, stringResource(R.string.layer_op_mask_enabled), layer?.visible == true, enabled = canModifyProps) {
                    vm.toggleLayerVisible(index)
                }
                OpItem(R.drawable.ic_rename, stringResource(R.string.layer_op_rename), enabled = canModifyProps) { onRename(name) }
                OpItem(R.drawable.ic_image_adjust, stringResource(R.string.layer_op_invert_mask), enabled = canEditMask) {
                    if (vm.ensureCollabLayerEditable(index)) {
                        vm.invertMask(index)
                        android.widget.Toast.makeText(context, invertedMsg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                OpItem(R.drawable.ic_fill, stringResource(R.string.layer_op_apply_mask), enabled = canEditMask) {
                    if (vm.ensureCollabLayerEditable(index)) {
                        vm.applyMask(index)
                        android.widget.Toast.makeText(context, appliedMsg, android.widget.Toast.LENGTH_SHORT).show()
                        onBack()
                    }
                }
                OpItem(R.drawable.ic_erase, stringResource(R.string.layer_op_clear_mask), enabled = canEditMask) {
                    vm.clearLayer(index)
                }
                val isSelectionMask = layer?.nodeType == com.reverie.paint.model.LayerNodeType.SELECTION_MASK
                if (isSelectionMask) {
                    OpItem(R.drawable.ic_select, stringResource(R.string.layer_op_activate_selection_mask)) {
                        triggerSelectFromLayer()
                        android.widget.Toast.makeText(context, selectionActivatedMsg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                } else {
                    OpItem(R.drawable.ic_select, stringResource(R.string.layer_op_select_from_layer)) {
                        triggerSelectFromLayer()
                    }
                }
                OpItem(R.drawable.ic_trash, stringResource(R.string.layer_op_remove_mask), enabled = canModifyProps) {
                    if (vm.ensureCollabLayerPropsEditable(index)) {
                        vm.removeMask(index)
                        android.widget.Toast.makeText(context, removedMsg, android.widget.Toast.LENGTH_SHORT).show()
                        onBack()
                    }
                }
                OpToggle(R.drawable.ic_lock, stringResource(R.string.layer_op_lock_layer), layer?.locked == true, enabled = canToggleLock) {
                    vm.setLayerLocked(index, !(layer?.locked == true))
                }
            }
        } else {
            // Vertical operation list
            Column {
                OpItem(R.drawable.ic_copy, stringResource(R.string.layer_op_duplicate), enabled = canCopyInCollab) { vm.copyLayer(index) }
                OpItem(R.drawable.ic_rename, stringResource(R.string.layer_op_rename), enabled = canModifyProps) { onRename(name) }
                if (!isBg && !isFilterLayer) {
                    if (attachedMaskIdx == null) {
                        OpItem(R.drawable.ic_crop, stringResource(R.string.layer_op_add_mask), enabled = canModifyProps) {
                            vm.addMaskToLayer(index, com.reverie.paint.model.LayerMaskType.TRANSPARENCY)
                            onBack()
                        }
                    } else {
                        OpItem(R.drawable.ic_crop, stringResource(R.string.layer_op_edit_mask), enabled = canModifyProps) {
                            vm.setCurrentLayer(attachedMaskIdx)
                            onBack()
                        }
                    }
                }
                OpItem(
                    R.drawable.ic_erase,
                    stringResource(R.string.layer_clear),
                    enabled = !isBg && layer?.locked != true && !isFilterLayer && layer?.isGroup != true && canModifyProps,
                ) {
                    vm.clearLayer(index)
                }
                OpItem(R.drawable.ic_trash, stringResource(R.string.layer_op_delete_layer), enabled = !isBg && layer?.locked != true && canDelete) {
                    vm.removeLayer(index)
                    onBack()
                }
                if ((layer?.depth ?: 0) > 0) {
                    OpItem(R.drawable.ic_folder, stringResource(R.string.layer_op_move_out_group), enabled = canModifyProps) { vm.moveLayerOut(index) }
                }
                if (availableGroups.isNotEmpty()) {
                    OpItem(R.drawable.ic_folder, stringResource(R.string.layer_op_move_into_group), enabled = canModifyProps) { showGroupPicker = true }
                }
                OpItem(R.drawable.ic_flip_h, stringResource(R.string.layer_op_flip_h), enabled = !isFilterLayer && canModifyProps) { vm.flipLayerHorizontal(index) }
                OpItem(R.drawable.ic_flip_v, stringResource(R.string.layer_op_flip_v), enabled = !isFilterLayer && canModifyProps) { vm.flipLayerVertical(index) }
                OpItem(R.drawable.ic_merge_down, stringResource(R.string.layer_op_merge_down), enabled = !isBg && index > 1 && !isFilterLayer && layer?.locked != true && canDelete) {
                    vm.mergeDown(index)
                    onBack()
                }
                OpItem(R.drawable.ic_select, stringResource(R.string.layer_op_select_from_layer), enabled = !isFilterLayer) {
                    triggerSelectFromLayer()
                }
                OpToggle(R.drawable.ic_lock, stringResource(R.string.layer_op_lock_layer), layer?.locked == true || isBg, enabled = !isBg && canToggleLock) {
                    vm.setLayerLocked(index, !(layer?.locked == true))
                }
                OpToggle(R.drawable.ic_grid, stringResource(R.string.layer_op_alpha_lock), layer?.alphaLocked == true, enabled = !isBg && !isFilterLayer && canModifyProps) {
                    vm.setLayerAlphaLocked(index, !(layer?.alphaLocked == true))
                }
                OpToggle(R.drawable.ic_clip, stringResource(R.string.layer_op_clip), layer?.clipped == true, enabled = !isBg && canModifyProps) {
                    vm.setLayerClipped(index, !(layer?.clipped == true))
                }
                OpToggle(R.drawable.ic_alpha_inherit, stringResource(R.string.layer_op_alpha_inherit), layer?.alphaInherited == true, enabled = !isBg && canModifyProps) {
                    vm.setLayerAlphaInherited(index, !(layer?.alphaInherited == true))
                }
                if (isTextLayer) {
                    val firstItem = vm.activeTextLayers[layer!!.id]?.firstOrNull()
                    if (firstItem != null) {
                        OpItem(R.drawable.ic_text, stringResource(R.string.typography_edit_text)) {
                            vm.startEditingTextLayer(layer.id, firstItem.id)
                            onBack()
                        }
                    }
                    OpItem(R.drawable.ic_fill, stringResource(R.string.layer_op_rasterize), enabled = canDelete && canCopyInCollab) {
                        vm.rasterizeTextLayer(layer.id)
                        onBack()
                    }
                }
                val canRasterize = !isTextLayer && (isFilterLayer || isFillLayer || (layer != null && layer.nodeType != 0 && !layer.isGroup))
                if (canRasterize) {
                    OpItem(R.drawable.ic_fill, stringResource(R.string.layer_op_rasterize), enabled = canDelete && canCopyInCollab) {
                        if (isFilterLayer) {
                            showRasterizeConfirm = true
                        } else {
                            vm.rasterizeLayer(index)
                            onBack()
                        }
                    }
                }
            }
        }
        if (vm.collab.isActive && !isBg && layer != null) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                com.reverie.paint.ui.painting.collab.CollabLayerPermissionCard(
                    vm = vm,
                    index = index,
                    layer = layer,
                )
            }
        }
    }
}

@Composable
private fun OpItem(
    resId: Int,
    text: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .noRippleClickable { if (enabled) onClick() }
                .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(resId),
            contentDescription = null,
            tint = if (enabled) Morandi.icon else Morandi.subText.copy(alpha = 0.35f),
            modifier = Modifier.size(17.dp),
        )
        Text(
            text,
            color = if (enabled) Morandi.text else Morandi.subText.copy(alpha = 0.45f),
            fontSize = 13.sp,
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun OpToggle(
    resId: Int,
    text: String,
    on: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .noRippleClickable { if (enabled) onClick() }
                .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(resId),
            contentDescription = null,
            tint =
                if (enabled && on) {
                    Morandi.accent
                } else if (enabled) {
                    Morandi.icon
                } else {
                    Morandi.subText.copy(alpha = 0.4f)
                },
            modifier = Modifier.size(17.dp),
        )
        Text(
            text,
            color = if (enabled) Morandi.text else Morandi.subText.copy(alpha = 0.5f),
            fontSize = 13.sp,
        )
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .width(34.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (on && enabled) Morandi.accent else Morandi.panel),
        ) {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (on && enabled) Morandi.onAccent else Morandi.subText)
                    .align(if (on) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(2.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Blend modes sub page
// ---------------------------------------------------------------------------

private data class BlendModeCategory(
    val titleRes: Int,
    val opIds: List<String>,
)

private val blendModeCategories = listOf(
    BlendModeCategory(
        R.string.blend_category_basic,
        listOf("normal", "erase"),
    ),
    BlendModeCategory(
        R.string.blend_category_darken,
        listOf("darken", "multiply", "burn", "linear_burn"),
    ),
    BlendModeCategory(
        R.string.blend_category_lighten,
        listOf("lighten", "screen", "dodge", "linear_dodge", "add", "luminosity_sai", "glow"),
    ),
    BlendModeCategory(
        R.string.blend_category_contrast,
        listOf("overlay", "soft_light", "hard_light", "vivid_light", "pin_light", "linear light"),
    ),
    BlendModeCategory(
        R.string.blend_category_inversion,
        listOf("difference", "exclusion", "subtract", "divide"),
    ),
    BlendModeCategory(
        R.string.blend_category_component,
        listOf("hue", "saturation", "color", "value"),
    ),
)

@Composable
internal fun BlendModesPage(
    vm: PaintViewModel,
    index: Int,
    onBack: () -> Unit,
) {
    val current = vm.layers.firstOrNull { it.index == index }?.blendMode
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val listHeight = 320.dp
    val modeIcons = mapOf(
        "normal" to R.drawable.ic_blend_normal,
        "multiply" to R.drawable.ic_blend_multiply,
        "screen" to R.drawable.ic_blend_screen,
        "overlay" to R.drawable.ic_blend_hardlight,
        "darken" to R.drawable.ic_blend_darken,
        "lighten" to R.drawable.ic_blend_lighten,
        "dodge" to R.drawable.ic_blend_dodge,
        "burn" to R.drawable.ic_blend_burn,
        "linear_burn" to R.drawable.ic_blend_darken,
        "linear_dodge" to R.drawable.ic_blend_add,
        "difference" to R.drawable.ic_blend_difference,
        "add" to R.drawable.ic_blend_add,
        "subtract" to R.drawable.ic_blend_subtract,
        "divide" to R.drawable.ic_blend_divide,
        "hard_light" to R.drawable.ic_blend_hardlight,
        "soft_light" to R.drawable.ic_blend_softlight,
        "vivid_light" to R.drawable.ic_blend_dodge,
        "pin_light" to R.drawable.ic_blend_burn,
        "linear light" to R.drawable.ic_blend_softlight,
        "exclusion" to R.drawable.ic_blend_difference,
        "hue" to R.drawable.ic_blend_hue,
        "saturation" to R.drawable.ic_blend_saturation,
        "color" to R.drawable.ic_blend_color,
        "value" to R.drawable.ic_blend_value,
        "luminosity_sai" to R.drawable.ic_blend_dodge,
        "glow" to R.drawable.ic_blend_add,
    )
    fun iconFor(opId: String) = modeIcons[opId] ?: R.drawable.ic_blend_normal

    fun applyMode(opId: String) {
        if (opId != vm.layers.firstOrNull { it.index == index }?.blendMode) {
            vm.setLayerBlendMode(index, opId)
        }
    }

    val haptic = LocalHapticFeedback.current

    // 打开时把当前模式滚动到可见区域
    LaunchedEffect(Unit) {
        var targetIndex = 0
        var found = false
        for ((catIdx, cat) in blendModeCategories.withIndex()) {
            if (catIdx > 0) targetIndex++ // 分隔线
            targetIndex++ // 标题
            val idx = cat.opIds.indexOf(current)
            if (idx != -1) {
                targetIndex += idx
                found = true
                break
            }
            targetIndex += cat.opIds.size
        }
        if (found && targetIndex > 2) {
            listState.scrollToItem(maxOf(0, targetIndex - 2))
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .noRippleClickable(onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = stringResource(R.string.common_back),
                    tint = Morandi.icon,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(stringResource(R.string.layer_blend_mode), color = Morandi.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Morandi.border))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(listHeight)
                .clip(RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.lazy.LazyColumn(
                state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                blendModeCategories.forEachIndexed { catIdx, cat ->
                    if (catIdx > 0) {
                        item(key = "div_${cat.titleRes}") {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                                    .height(0.8.dp)
                                    .background(Morandi.border.copy(alpha = 0.5f))
                            )
                        }
                    }
                    item(key = "head_${cat.titleRes}") {
                        Text(
                            text = stringResource(cat.titleRes),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Morandi.subText.copy(alpha = 0.65f),
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    items(cat.opIds, key = { it }) { opId ->
                        val name = stringResource(blendModeResId(opId))
                        val isSelected = opId == current || (opId == "difference" && current == "diff")
                        val rowSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 1.5.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) Morandi.accent.copy(alpha = 0.16f) else Color.Transparent)
                                .pressScale(rowSource, pressedScale = 0.98f)
                                .clickable(interactionSource = rowSource, indication = null) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    applyMode(opId)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    painterResource(iconFor(opId)),
                                    contentDescription = null,
                                    tint = if (isSelected) Morandi.accent else Morandi.icon,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    name,
                                    color = if (isSelected) Morandi.accent else Morandi.text,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                Spacer(Modifier.weight(1f))
                                if (isSelected) {
                                    Icon(
                                        painterResource(R.drawable.ic_check),
                                        contentDescription = null,
                                        tint = Morandi.accent,
                                        modifier = Modifier.size(16.dp),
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

// ---------------------------------------------------------------------------
// Filters sub page (HuaShijie Pro style list matching user screenshot)
// ---------------------------------------------------------------------------

internal fun blendModeResId(opId: String): Int = when (opId) {
    "normal", "copy" -> R.string.blend_normal
    "multiply" -> R.string.blend_multiply
    "screen" -> R.string.blend_screen
    "overlay" -> R.string.blend_overlay
    "darken" -> R.string.blend_darken
    "lighten" -> R.string.blend_lighten
    "dodge" -> R.string.blend_color_dodge
    "burn" -> R.string.blend_color_burn
    "linear_burn" -> R.string.blend_linear_burn
    "linear_dodge" -> R.string.blend_linear_dodge
    "difference", "diff" -> R.string.blend_difference
    "add" -> R.string.blend_add
    "subtract" -> R.string.blend_subtract
    "divide" -> R.string.blend_divide
    "hard_light" -> R.string.blend_hard_light
    "soft_light" -> R.string.blend_soft_light
    "vivid_light" -> R.string.blend_vivid_light
    "pin_light" -> R.string.blend_pin_light
    "linear light" -> R.string.blend_linear_light
    "exclusion" -> R.string.blend_exclusion
    "hue" -> R.string.blend_hue
    "saturation" -> R.string.blend_saturation
    "color" -> R.string.blend_color
    "value" -> R.string.blend_value
    "erase" -> R.string.blend_erase
    "luminosity_sai" -> R.string.blend_luminosity_sai
    "glow" -> R.string.blend_glow
    else -> R.string.blend_normal
}

@Composable
private fun Layer3DDetailPage(
    vm: PaintViewModel,
    layer: PaintViewModel.LayerUiState,
    index: Int,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
) {
    val state = vm.active3DLayers[layer.id]
    var showRasterizeConfirm by remember { mutableStateOf(false) }
    var showGroupPicker by remember { mutableStateOf(false) }
    val availableGroups = remember(vm.layers) {
        vm.layers.filter { it.isGroup && it.index != index }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        // 1. Header: < 3D 参考图层设置
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .noRippleClickable(onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = stringResource(R.string.common_back),
                    tint = Morandi.icon,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.layer_3d_settings_title),
                    color = Morandi.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    layerDisplayName(layer.name),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Morandi.accent.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    "3D",
                    color = Morandi.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(4.dp))
        }

        Box(Modifier.fillMaxWidth().height(1.dp).background(Morandi.border))

        // 2. 渲染风格切换 (石膏素模 / 光影切面 / 结构线框)
        if (state != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.layer_3d_render_mode_title),
                    color = Morandi.subText,
                    fontSize = 12.sp,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Morandi.panelHi)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val modes = listOf(
                        com.reverie.paint.model.RenderMode3D.CLAY to R.string.layer_3d_style_clay,
                        com.reverie.paint.model.RenderMode3D.SHADING to R.string.layer_3d_style_shading,
                        com.reverie.paint.model.RenderMode3D.WIREFRAME to R.string.layer_3d_style_wireframe,
                    )
                    modes.forEach { (mode, labelRes) ->
                        val isSel = state.renderMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSel) Morandi.accent else Color.Transparent)
                                .noRippleClickable { vm.set3DRenderMode(mode) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(labelRes),
                                color = if (isSel) Morandi.onAccent else Morandi.text,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(Morandi.border.copy(alpha = 0.5f)))
        }

        // 3. 不透明度调节
        var localOpacity by remember(index) { mutableFloatStateOf(layer.opacity.toFloat()) }
        var startOpacity by remember(index) { mutableFloatStateOf(layer.opacity.toFloat()) }
        var isDraggingOpacity by remember(index) { mutableStateOf(false) }
        var lastOpacityNs by remember(index) { mutableLongStateOf(0L) }
        LaunchedEffect(layer.opacity) {
            if (!isDraggingOpacity) {
                localOpacity = layer.opacity.toFloat()
                startOpacity = localOpacity
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.layer_opacity), color = Morandi.text, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("${(localOpacity * 100).roundToInt()}%", color = Morandi.subText, fontSize = 13.sp)
        }
        ReSlider(
            value = localOpacity,
            onValue = {
                if (!isDraggingOpacity) {
                    isDraggingOpacity = true
                    startOpacity = localOpacity
                }
                localOpacity = it
                val now = System.nanoTime()
                if (now - lastOpacityNs > 50_000_000L) {
                    lastOpacityNs = now
                    vm.setLayerOpacity(index, it.toDouble(), preview = true)
                }
            },
            onRelease = {
                isDraggingOpacity = false
                vm.commitLayerOpacityScrub(index, from = startOpacity.toDouble(), to = localOpacity.toDouble())
            },
            modifier = Modifier.padding(horizontal = 14.dp),
        )

        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(Morandi.border))

        // 4. Krita 8 色标签选择器
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val currentLabel = layer.colorLabel
            for (label in 0..8) {
                val color = layerLabelColor(label)
                val isSelected = currentLabel == label
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (label == 0) Morandi.panelHi else color)
                        .then(
                            if (isSelected) Modifier.border(2.dp, Morandi.accent, CircleShape)
                            else Modifier
                        ).clickable { vm.setLayerColorLabel(index, label) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (label == 0) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Morandi.subText.copy(alpha = 0.5f)))
                    } else if (isSelected) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                    }
                }
            }
        }

        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(Morandi.border))

        // 5. 3D 参考可用操作列表 (严格移除混合模式、剪切蒙版、Alpha锁定/继承、翻转、选区等无关项)
        Column {
            OpItem(R.drawable.ic_lasso, stringResource(R.string.layer_3d_extract_outline)) {
                vm.extract3DOutlines(layer.id)
                onBack()
            }
            OpItem(R.drawable.ic_refresh, stringResource(R.string.layer_3d_mode_reset)) {
                vm.reset3DView()
            }
            OpItem(R.drawable.ic_copy, stringResource(R.string.layer_op_duplicate)) {
                vm.copyLayer(index)
            }
            OpItem(R.drawable.ic_rename, stringResource(R.string.layer_op_rename)) {
                onRename(layer.name)
            }
            if (layer.depth > 0) {
                OpItem(R.drawable.ic_folder, stringResource(R.string.layer_op_move_out_group)) {
                    vm.moveLayerOut(index)
                }
            }
            if (availableGroups.isNotEmpty()) {
                OpItem(R.drawable.ic_folder, stringResource(R.string.layer_op_move_into_group)) {
                    showGroupPicker = true
                }
            }
            OpToggle(R.drawable.ic_lock, stringResource(R.string.layer_op_lock_layer), layer.locked) {
                vm.setLayerLocked(index, !layer.locked)
            }
            OpItem(R.drawable.ic_fill, stringResource(R.string.layer_3d_rasterize)) {
                showRasterizeConfirm = true
            }
            OpItem(R.drawable.ic_trash, stringResource(R.string.layer_op_delete_layer)) {
                vm.removeLayer(index)
                onBack()
            }
        }

        if (showRasterizeConfirm) {
            Dialog(onDismissRequest = { showRasterizeConfirm = false }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Morandi.panel)
                        .glassBorder(RoundedCornerShape(14.dp))
                        .padding(18.dp),
                ) {
                    Column {
                        Text(
                            stringResource(R.string.layer_3d_rasterize),
                            color = Morandi.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.layer_3d_rasterize_dialog_desc),
                            color = Morandi.subText,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(18.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Morandi.panelHi)
                                    .clickable { showRasterizeConfirm = false }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text(stringResource(R.string.common_cancel), color = Morandi.text, fontSize = 13.sp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Morandi.accent)
                                    .clickable {
                                        showRasterizeConfirm = false
                                        vm.rasterize3DLayer(layer.id)
                                        onBack()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    stringResource(R.string.layer_rasterize_confirm),
                                    color = Morandi.onAccent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showGroupPicker) {
            Dialog(onDismissRequest = { showGroupPicker = false }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Morandi.panel)
                        .glassBorder(RoundedCornerShape(14.dp))
                        .padding(18.dp),
                ) {
                    Column {
                        Text(stringResource(R.string.layer_move_into_group_title), color = Morandi.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            if (availableGroups.isEmpty()) {
                                Text(stringResource(R.string.layer_no_other_groups), color = Morandi.subText, fontSize = 13.sp)
                            } else {
                                availableGroups.forEach { grp ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .noRippleClickable {
                                                vm.moveLayerToGroup(index, grp.index)
                                                showGroupPicker = false
                                            }.padding(vertical = 10.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.ic_folder),
                                            null,
                                            tint = Morandi.icon,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(layerDisplayName(grp.name), color = Morandi.text, fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Morandi.panelHi)
                                    .clickable { showGroupPicker = false }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text(stringResource(R.string.common_cancel), color = Morandi.text, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

