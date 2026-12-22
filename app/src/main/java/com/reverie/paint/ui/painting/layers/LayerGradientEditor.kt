/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.theme.PaintRevoTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Surface
import com.reverie.paint.ui.theme.glassBorder
import com.reverie.paint.ui.theme.Theme
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.mutableStateListOf
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientGgrCodec
import com.reverie.paint.model.GradientPreset
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.abs
import kotlin.math.roundToInt
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoSectionTitle
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

class CustomGradStop(
    val id: Long,
    initialPos: Float,
    initialColor: Color
) {
    var pos by mutableFloatStateOf(initialPos)
    var color by mutableStateOf(initialColor)
}

private data class GradientPresetDef(
    val nameRes: Int,
    val stops: List<Pair<Float, Color>>,
)

private val GRADIENT_PRESETS = listOf(
    GradientPresetDef(
        R.string.gradient_preset_sunset_gold,
        listOf(
            0.0f to Color(0xFF2C0B38),
            0.35f to Color(0xFFB82E55),
            0.7f to Color(0xFFE88A35),
            1.0f to Color(0xFFFFF6A5),
        ),
    ),
    GradientPresetDef(
        R.string.gradient_preset_cyber_neon,
        listOf(
            0.0f to Color(0xFF0F052A),
            0.4f to Color(0xFF8A148D),
            0.8f to Color(0xFF00E5FF),
            1.0f to Color(0xFFFFFFFF),
        ),
    ),
    GradientPresetDef(
        R.string.gradient_preset_deep_sea_blue,
        listOf(
            0.0f to Color(0xFF061426),
            0.45f to Color(0xFF0A4F6B),
            0.8f to Color(0xFF26A69A),
            1.0f to Color(0xFFE0F7FA),
        ),
    ),
    GradientPresetDef(
        R.string.gradient_preset_vintage,
        listOf(
            0.0f to Color(0xFF2E1C0C),
            0.4f to Color(0xFF704E2E),
            0.75f to Color(0xFFC4A47C),
            1.0f to Color(0xFFFBF4E8),
        ),
    ),
    GradientPresetDef(
        R.string.gradient_preset_lava,
        listOf(
            0.0f to Color(0xFF100000),
            0.3f to Color(0xFF800000),
            0.65f to Color(0xFFFF4500),
            1.0f to Color(0xFFFFFF80),
        ),
    ),
    GradientPresetDef(
        R.string.gradient_preset_dreamy_purple,
        listOf(
            0.0f to Color(0xFF2D1436),
            0.45f to Color(0xFF8B5E83),
            0.8f to Color(0xFFE8B4B8),
            1.0f to Color(0xFFFFF0F5),
        ),
    ),
    GradientPresetDef(
        R.string.gradient_preset_forest_green,
        listOf(
            0.0f to Color(0xFF0A2218),
            0.4f to Color(0xFF1B5E3C),
            0.75f to Color(0xFF7CB342),
            1.0f to Color(0xFFF1F8E9),
        ),
    ),
    GradientPresetDef(
        R.string.gradient_preset_bw_film,
        listOf(
            0.0f to Color(0xFF000000),
            0.5f to Color(0xFF808080),
            1.0f to Color(0xFFFFFFFF),
        ),
    ),
)

private const val MAX_GGR_BYTES = 256 * 1024

/** 渐变导出: SAF 建档合约 (.ggr 没有注册 MIME, 用 octet-stream + 带扩展名的标题)。 */
private class CreateGradientDocument : ActivityResultContract<String, Uri?>() {
    override fun createIntent(context: Context, input: String): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, input)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent.takeIf { resultCode == Activity.RESULT_OK }?.data
}

@Deprecated("Use CompactColorPickerPopup instead", ReplaceWith("CompactColorPickerPopup(title, initialColor, onColorSelected, onDismiss)"))
@Composable
fun CompactColorPickerDialog(
    title: String = stringResource(R.string.gradient_pick_color),
    initialColor: Color,
    onColorSelected: (Color) -> Unit,
    onDismiss: () -> Unit,
) {
    com.reverie.paint.ui.painting.panels.CompactColorPickerPopup(
        title = title,
        initialColor = initialColor,
        onColorSelected = onColorSelected,
        onDismiss = onDismiss,
    )
}

internal fun generateGradientLUTFromStops(stops: List<CustomGradStop>, reverse: Boolean): IntArray {
    val sorted = stops.sortedBy { it.pos }
    val lut = IntArray(256)
    if (sorted.isEmpty()) {
        for (i in 0..255) lut[i] = (0xFF shl 24) or (i shl 16) or (i shl 8) or i
        return lut
    }
    for (i in 0..255) {
        val t = if (reverse) (255 - i) / 255f else i / 255f
        val col = when {
            t <= sorted.first().pos -> sorted.first().color
            t >= sorted.last().pos -> sorted.last().color
            else -> {
                val idx = sorted.indexOfFirst { it.pos >= t }.coerceAtLeast(1)
                val s0 = sorted[idx - 1]
                val s1 = sorted[idx]
                val span = s1.pos - s0.pos
                val factor = if (span > 0f) (t - s0.pos) / span else 0f
                Color(
                    red = s0.color.red + factor * (s1.color.red - s0.color.red),
                    green = s0.color.green + factor * (s1.color.green - s0.color.green),
                    blue = s0.color.blue + factor * (s1.color.blue - s0.color.blue),
                    alpha = s0.color.alpha + factor * (s1.color.alpha - s0.color.alpha),
                )
            }
        }
        val a = (col.alpha * 255).toInt().coerceIn(0, 255)
        val r = (col.red * 255).toInt().coerceIn(0, 255)
        val g = (col.green * 255).toInt().coerceIn(0, 255)
        val b = (col.blue * 255).toInt().coerceIn(0, 255)
        lut[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
    }
    return lut
}

@Composable
internal fun CustomGradientEditor(
    stops: MutableList<CustomGradStop>,
    reverse: Boolean,
    onReverseToggle: () -> Unit,
    onGradientChanged: () -> Unit,
    vm: com.reverie.paint.core.PaintViewModel? = null,
) = PaintRevoTheme {
    var selectedStopId by remember { mutableLongStateOf(stops.firstOrNull()?.id ?: 0L) }
    var showColorPicker by remember { mutableStateOf(false) }
    val currentOnGradientChanged by rememberUpdatedState(onGradientChanged)

    val sortedStops = remember(stops.size, stops.map { it.pos to it.color.value }) {
        stops.sortedBy { it.pos }
    }

    val gradientBrush = remember(sortedStops, reverse) {
        val list = if (reverse) sortedStops.reversed().map { (1f - it.pos) to it.color } else sortedStops.map { it.pos to it.color }
        Brush.horizontalGradient(list.map { it.second })
    }

    val activeStop = stops.find { it.id == selectedStopId } ?: stops.firstOrNull()

    // ---- 渐变映射色卡库 (独立于填充渐变工具的预设): 保存当前 / 导入 / 导出 .ggr ----
    val context = LocalContext.current
    var swatches by remember { mutableStateOf(GradientMapSwatchStore.load(context)) }
    var showSaveSwatchDialog by remember { mutableStateOf(false) }
    var newSwatchName by remember { mutableStateOf("") }
    var lastAppliedSwatchName by remember { mutableStateOf<String?>(null) }

    // Composable 内一律用 stringResource 取文案 (lint: LocalContextGetResourceValueCall),
    // 启动器/按钮回调不是 Composable 作用域, 直接引用这里解析好的值
    val importFailedMsg = stringResource(R.string.gradient_map_swatch_import_failed)
    val importOkMsg = stringResource(R.string.gradient_map_swatch_import_ok)
    val exportOkMsg = stringResource(R.string.gradient_map_swatch_export_ok)
    val exportFailedMsg = stringResource(R.string.gradient_map_swatch_export_failed)
    val exportDefaultName = stringResource(R.string.gradient_map_swatch_export_default)
    val defaultSwatchName = stringResource(R.string.gradient_map_swatch_default_name, swatches.size + 1)

    val currentStops: () -> List<GradientColorStop> = {
        stops.map { GradientColorStop(it.pos, it.color.toArgb()) }.sortedBy { it.position }
    }
    val persistSwatches: (List<GradientPreset>) -> Unit = { next ->
        swatches = next
        GradientMapSwatchStore.save(context, next)
    }
    val applySwatch: (GradientPreset) -> Unit = { swatch ->
        stops.clear()
        swatch.stops.forEachIndexed { i, s ->
            stops.add(CustomGradStop(System.currentTimeMillis() + i, s.position, Color(s.colorArgb)))
        }
        selectedStopId = stops.first().id
        lastAppliedSwatchName = swatch.nameStr
        currentOnGradientChanged()
    }

    val importSwatchLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            ImageImportHelper.openInputStreamWithFallback(context, uri)?.use { stream ->
                val buf = ByteArray(MAX_GGR_BYTES)
                var total = 0
                while (total < buf.size) {
                    val n = stream.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                String(buf, 0, total, Charsets.UTF_8)
            }
        }.getOrNull()
        val decoded = text?.let { GradientGgrCodec.decode(it) }
        if (decoded == null) {
            Toast.makeText(context, importFailedMsg, Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        val fileStem = ImageImportHelper.getFileName(context, uri)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
        val name = decoded.name.ifBlank { fileStem ?: defaultSwatchName }
        persistSwatches(
            swatches + GradientPreset(
                id = "swatch_${System.currentTimeMillis()}",
                nameStr = name,
                stops = decoded.stops,
            ),
        )
        Toast.makeText(context, importOkMsg, Toast.LENGTH_SHORT).show()
    }

    val exportSwatchLauncher = rememberLauncherForActivityResult(CreateGradientDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = lastAppliedSwatchName ?: exportDefaultName
        val payload = currentStops()
        val ok = payload.size >= 2 && runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(GradientGgrCodec.encode(name, payload).toByteArray())
            } != null
        }.getOrDefault(false)
        Toast.makeText(context, if (ok) exportOkMsg else exportFailedMsg, Toast.LENGTH_SHORT).show()
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Gradient Track with Drag Handles
        Column(modifier = Modifier.fillMaxWidth()) {
            // Interactive Gradient Strip
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .clip(Theme.cornerShape(8.dp))
                    .background(gradientBrush)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { tapOffset ->
                            val pos = (tapOffset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val sorted = stops.sortedBy { it.pos }
                            val col = when {
                                sorted.isEmpty() -> Color.White
                                pos <= sorted.first().pos -> sorted.first().color
                                pos >= sorted.last().pos -> sorted.last().color
                                else -> {
                                    val idx = sorted.indexOfFirst { it.pos >= pos }.coerceAtLeast(1)
                                    val s0 = sorted[idx - 1]
                                    val s1 = sorted[idx]
                                    val span = s1.pos - s0.pos
                                    val factor = if (span > 0f) (pos - s0.pos) / span else 0f
                                    Color(
                                        red = s0.color.red + factor * (s1.color.red - s0.color.red),
                                        green = s0.color.green + factor * (s1.color.green - s0.color.green),
                                        blue = s0.color.blue + factor * (s1.color.blue - s0.color.blue),
                                        alpha = 1f
                                    )
                                }
                            }
                            val newStop = CustomGradStop(System.currentTimeMillis(), pos, col)
                            stops.add(newStop)
                            selectedStopId = newStop.id
                            currentOnGradientChanged()
                            },
                        )
                    }
            )

            // Stop handles row
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
            ) {
                val totalWidthPx = constraints.maxWidth.toFloat()
                val density = LocalDensity.current
                val handleSizeDp = 20.dp
                val handleSizePx = with(density) { handleSizeDp.toPx() }
                val travelPx = (totalWidthPx - handleSizePx).coerceAtLeast(1f)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val touchX = down.position.x

                                val hitRadius = 28f * density.density
                                val nearest = stops.minByOrNull {
                                    val hCenter = it.pos * travelPx + handleSizePx * 0.5f
                                    kotlin.math.abs(hCenter - touchX)
                                }
                                if (nearest != null) {
                                    val hCenter = nearest.pos * travelPx + handleSizePx * 0.5f
                                    if (kotlin.math.abs(hCenter - touchX) <= hitRadius) {
                                        selectedStopId = nearest.id
                                        val targetStop = nearest

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            change.consume()

                                            val newPos = ((change.position.x - handleSizePx * 0.5f) / travelPx).coerceIn(0f, 1f)
                                            targetStop.pos = newPos
                                            currentOnGradientChanged()
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    stops.forEach { stop ->
                        val isSel = (stop.id == selectedStopId)
                        val offsetPx = (stop.pos * travelPx).roundToInt()
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset { androidx.compose.ui.unit.IntOffset(offsetPx, 0) }
                                .size(handleSizeDp)
                                .clip(CircleShape)
                                .background(Morandi.bg)
                                .border(2.dp, if (isSel) Morandi.accent else Color.White, CircleShape)
                                .clickable {
                                    selectedStopId = stop.id
                                    showColorPicker = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(stop.color)
                            )
                        }
                    }
                }
            }
        }

        // Active Stop Color & Position Controls
        if (activeStop != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Theme.cornerShape(8.dp))
                    .background(Morandi.panelHi)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左侧取色与色标信息，点击开启取色器
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(Theme.cornerShape(6.dp))
                        .noRippleClickable { showColorPicker = true }
                        .padding(vertical = 2.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(Theme.cornerShape(6.dp))
                            .background(activeStop.color),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.gradient_stop_pos_format, (activeStop.pos * 100).roundToInt()),
                            color = Morandi.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = stringResource(R.string.gradient_tap_to_adjust_color),
                            color = Morandi.accent,
                            fontSize = 10.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                // 右侧统一水平操作按钮组 (反转 / 删除色标)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 反转渐变
                    Row(
                        modifier = Modifier
                            .clip(Theme.cornerShape(6.dp))
                            .background(if (reverse) Morandi.accent.copy(alpha = 0.25f) else Morandi.panel)
                            .border(
                                1.dp,
                                if (reverse) Morandi.accent else Morandi.border.copy(alpha = 0.4f),
                                Theme.cornerShape(6.dp),
                            )
                            .clickable(onClick = onReverseToggle)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_flip_h),
                            contentDescription = stringResource(R.string.gradient_reverse_action),
                            tint = if (reverse) Morandi.accentHi else Morandi.subText,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = stringResource(R.string.gradient_reverse_btn),
                            color = if (reverse) Morandi.accentHi else Morandi.text,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    // 删除色标 (至少保留2个色标)
                    val canDelete = stops.size > 2
                    Row(
                        modifier = Modifier
                            .clip(Theme.cornerShape(6.dp))
                            .background(if (canDelete) Color(0xFF9E4747).copy(alpha = 0.15f) else Morandi.panel.copy(alpha = 0.4f))
                            .border(
                                1.dp,
                                if (canDelete) Color(0xFFE57373).copy(alpha = 0.3f) else Morandi.border.copy(alpha = 0.2f),
                                Theme.cornerShape(6.dp),
                            )
                            .then(
                                if (canDelete) {
                                    Modifier.clickable {
                                        stops.remove(activeStop)
                                        selectedStopId = stops.first().id
                                        currentOnGradientChanged()
                                    }
                                } else Modifier
                            )
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_trash),
                            contentDescription = stringResource(R.string.gradient_delete_stop),
                            tint = if (canDelete) Color(0xFFE57373) else Morandi.subText.copy(alpha = 0.4f),
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = stringResource(R.string.common_delete),
                            color = if (canDelete) Color(0xFFE57373) else Morandi.subText.copy(alpha = 0.4f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (showColorPicker) {
                com.reverie.paint.ui.painting.panels.CompactColorPickerPopup(
                    title = stringResource(R.string.gradient_set_stop_color),
                    initialColor = activeStop.color,
                    onColorSelected = { newCol ->
                        activeStop.color = newCol
                        currentOnGradientChanged()
                    },
                    onDismiss = { showColorPicker = false },
                    vm = vm,
                )
            }
        }

        Text(stringResource(R.string.gradient_load_classic_presets), color = Morandi.subText, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))

        // Preset Palettes Grid (compact 2-column layout)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GRADIENT_PRESETS.chunked(2).forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowPresets.forEach { preset ->
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(Theme.corners.sm))
                                .background(Morandi.panelHi)
                                .noRippleClickable {
                                    stops.clear()
                                    preset.stops.forEachIndexed { i, p ->
                                        stops.add(CustomGradStop(System.currentTimeMillis() + i, p.first, p.second))
                                    }
                                    selectedStopId = stops.first().id
                                    currentOnGradientChanged()
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp, 12.dp)
                                    .clip(Theme.cornerShape(3.dp))
                                    .background(Brush.horizontalGradient(preset.stops.map { it.second }))
                            )
                            Text(
                                stringResource(preset.nameRes),
                                color = Morandi.text,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Normal,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // ---- 我的色卡: 保存当前渐变 / 导入 .ggr / 导出 .ggr ----
        RevoSectionTitle(stringResource(R.string.gradient_map_swatches))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RevoTextButton(onClick = { showSaveSwatchDialog = true }, modifier = Modifier.weight(1f)) {
                Icon(painterResource(R.drawable.ic_save), null, Modifier.size(16.dp))
                Text(stringResource(R.string.gradient_map_swatch_save), fontSize = 11.sp)
            }
            RevoTextButton(onClick = { importSwatchLauncher.launch("*/*") }, modifier = Modifier.weight(1f)) {
                Icon(painterResource(R.drawable.ic_import), null, Modifier.size(16.dp))
                Text(stringResource(R.string.gradient_map_swatch_import), fontSize = 11.sp)
            }
            RevoTextButton(
                onClick = {
                    val name = lastAppliedSwatchName ?: exportDefaultName
                    exportSwatchLauncher.launch(ImageImportHelper.sanitizeFileName(name, "gradient") + ".ggr")
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(painterResource(R.drawable.ic_export), null, Modifier.size(16.dp))
                Text(stringResource(R.string.gradient_map_swatch_export), fontSize = 11.sp)
            }
        }

        if (swatches.isEmpty()) {
            Text(
                text = stringResource(R.string.gradient_map_swatch_empty),
                color = Morandi.subText,
                fontSize = 11.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                swatches.chunked(2).forEach { rowSwatches ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        rowSwatches.forEach { swatch ->
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(Theme.corners.sm))
                                    .background(Morandi.panelHi)
                                    .noRippleClickable { applySwatch(swatch) }
                                    .padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp, 12.dp)
                                        .clip(RoundedCornerShape(Theme.corners.xs))
                                        .background(
                                            Brush.horizontalGradient(swatch.stops.map { Color(it.colorArgb) }),
                                        ),
                                )
                                Text(
                                    text = swatch.nameStr.orEmpty(),
                                    color = Morandi.text,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                PaintingIconButton(
                                    icon = R.drawable.ic_trash,
                                    description = stringResource(R.string.gradient_map_swatch_delete),
                                    onClick = { persistSwatches(swatches.filterNot { it.id == swatch.id }) },
                                    size = 26.dp,
                                    iconSize = 13.dp,
                                    tint = RevoTheme.colors.subText,
                                )
                            }
                        }
                        if (rowSwatches.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (showSaveSwatchDialog) {
            vm?.let { TextInputGuard(it) }
            PaintInputDialog(
                onDismissRequest = { showSaveSwatchDialog = false },
                containerColor = RevoTheme.colors.panel,
                maxWidth = 360.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = stringResource(R.string.gradient_map_swatch_name_title),
                        color = Morandi.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(12.dp))
                    RevoTextInput(
                        value = newSwatchName,
                        onValueChange = { newSwatchName = it },
                        placeholder = stringResource(R.string.gradient_preset_name_hint),
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RevoTextButton(
                            onClick = { showSaveSwatchDialog = false },
                            contentColor = RevoTheme.colors.subText,
                        ) {
                            Text(stringResource(R.string.common_cancel))
                        }
                        Spacer(Modifier.width(8.dp))
                        RevoTextButton(
                            onClick = {
                                val payload = currentStops()
                                if (payload.size >= 2) {
                                    val name = newSwatchName.trim().ifEmpty { defaultSwatchName }
                                    persistSwatches(
                                        swatches + GradientPreset(
                                            id = "swatch_${System.currentTimeMillis()}",
                                            nameStr = name,
                                            stops = payload,
                                        ),
                                    )
                                    lastAppliedSwatchName = name
                                }
                                newSwatchName = ""
                                showSaveSwatchDialog = false
                            },
                            primary = true,
                        ) {
                            Text(stringResource(R.string.gradient_map_swatch_save), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Filter Adjust Page (All Filter Controls)
// ---------------------------------------------------------------------------

