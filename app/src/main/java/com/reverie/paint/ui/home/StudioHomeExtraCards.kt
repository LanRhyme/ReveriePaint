/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.createNewPalette
import com.reverie.paint.core.updateBrushColor
import com.reverie.paint.core.updateHomePaletteMode
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.model.Project
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.hslToColor
import com.reverie.paint.ui.theme.optimalTextColor
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

private enum class HarmonyRule(val labelRes: Int) {
    MORANDI(R.string.home_palette_rule_morandi),
    ANALOGOUS(R.string.home_palette_rule_analogous),
    COMPLEMENTARY(R.string.home_palette_rule_complementary),
    SPLIT_COMP(R.string.home_palette_rule_split_comp),
    TRIADIC(R.string.home_palette_rule_triadic),
    MONOCHROME(R.string.home_palette_rule_monochrome),
}

private data class GeneratedPalette(
    val rule: HarmonyRule,
    val hexes: List<String>,
)

/**
 * 基于真实色彩和谐理论与明度阶梯的随机配色引擎：
 * 每次刷新随机生成色相、饱和度分布、冷暖偏移与暗部-亮部明度跨度，绝不重复固定循环。
 */
private fun generateHarmonyPalette(nonce: Long): GeneratedPalette {
    val rng = Random(nonce)
    val rule = HarmonyRule.entries[rng.nextInt(HarmonyRule.entries.size)]
    val baseHue = rng.nextFloat() * 360f
    val warmBias = if (rng.nextBoolean()) 1f else -1f

    val hslList = when (rule) {
        HarmonyRule.MORANDI -> {
            val h2 = (baseHue + warmBias * rng.nextInt(18, 42) + 360f) % 360f
            val h3 = (baseHue + 180f + rng.nextInt(-25, 26) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, rng.nextFloat() * 0.14f + 0.16f, rng.nextFloat() * 0.12f + 0.20f),
                floatArrayOf(h2, rng.nextFloat() * 0.16f + 0.22f, rng.nextFloat() * 0.12f + 0.38f),
                floatArrayOf(baseHue, rng.nextFloat() * 0.14f + 0.20f, rng.nextFloat() * 0.10f + 0.56f),
                floatArrayOf(h3, rng.nextFloat() * 0.14f + 0.18f, rng.nextFloat() * 0.10f + 0.68f),
                floatArrayOf(h2, rng.nextFloat() * 0.10f + 0.10f, rng.nextFloat() * 0.08f + 0.84f),
            )
        }

        HarmonyRule.ANALOGOUS -> {
            val step = rng.nextInt(18, 32) * warmBias
            List(5) { idx ->
                val h = (baseHue + (idx - 2) * step + 360f) % 360f
                val s = (0.34f + rng.nextFloat() * 0.34f).coerceIn(0.18f, 0.78f)
                val l = (0.22f + idx * 0.15f + rng.nextFloat() * 0.05f).coerceIn(0.18f, 0.88f)
                floatArrayOf(h, s, l)
            }
        }

        HarmonyRule.COMPLEMENTARY -> {
            val comp = (baseHue + 180f + rng.nextInt(-10, 11) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, 0.42f + rng.nextFloat() * 0.22f, 0.22f + rng.nextFloat() * 0.08f),
                floatArrayOf(baseHue, 0.48f + rng.nextFloat() * 0.26f, 0.44f + rng.nextFloat() * 0.10f),
                floatArrayOf(baseHue, 0.30f + rng.nextFloat() * 0.20f, 0.72f + rng.nextFloat() * 0.10f),
                floatArrayOf(comp, 0.50f + rng.nextFloat() * 0.25f, 0.54f + rng.nextFloat() * 0.12f),
                floatArrayOf(comp, 0.32f + rng.nextFloat() * 0.20f, 0.80f + rng.nextFloat() * 0.08f),
            )
        }

        HarmonyRule.SPLIT_COMP -> {
            val s1 = (baseHue + 150f + rng.nextInt(-8, 9) + 360f) % 360f
            val s2 = (baseHue + 210f + rng.nextInt(-8, 9) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, 0.45f + rng.nextFloat() * 0.22f, 0.22f + rng.nextFloat() * 0.08f),
                floatArrayOf(baseHue, 0.52f + rng.nextFloat() * 0.22f, 0.48f + rng.nextFloat() * 0.10f),
                floatArrayOf(s1, 0.46f + rng.nextFloat() * 0.24f, 0.58f + rng.nextFloat() * 0.10f),
                floatArrayOf(s2, 0.44f + rng.nextFloat() * 0.24f, 0.66f + rng.nextFloat() * 0.10f),
                floatArrayOf(s1, 0.24f + rng.nextFloat() * 0.14f, 0.84f + rng.nextFloat() * 0.07f),
            )
        }

        HarmonyRule.TRIADIC -> {
            val h2 = (baseHue + 120f + rng.nextInt(-12, 13) + 360f) % 360f
            val h3 = (baseHue + 240f + rng.nextInt(-12, 13) + 360f) % 360f
            listOf(
                floatArrayOf(baseHue, 0.42f + rng.nextFloat() * 0.20f, 0.24f + rng.nextFloat() * 0.08f),
                floatArrayOf(baseHue, 0.50f + rng.nextFloat() * 0.24f, 0.48f + rng.nextFloat() * 0.10f),
                floatArrayOf(h2, 0.44f + rng.nextFloat() * 0.24f, 0.56f + rng.nextFloat() * 0.10f),
                floatArrayOf(h3, 0.42f + rng.nextFloat() * 0.22f, 0.68f + rng.nextFloat() * 0.10f),
                floatArrayOf(h2, 0.22f + rng.nextFloat() * 0.12f, 0.85f + rng.nextFloat() * 0.07f),
            )
        }

        HarmonyRule.MONOCHROME -> {
            val satBase = 0.28f + rng.nextFloat() * 0.36f
            List(5) { idx ->
                val hShift = (baseHue + (idx - 2) * 5f * warmBias + 360f) % 360f
                val l = (0.18f + idx * 0.17f).coerceIn(0.16f, 0.90f)
                val s = (satBase - abs(idx - 2) * 0.04f).coerceIn(0.12f, 0.72f)
                floatArrayOf(hShift, s, l)
            }
        }
    }

    val hexes = hslList
        .sortedBy { it[2] }
        .map { (h, s, l) -> colorToHex(hslToColor(h, s, l)) }

    return GeneratedPalette(rule = rule, hexes = hexes)
}

/**
 * 从作品图像中提取 5 色阶调色板：
 * - 自动过滤大面积纯白画布底色，优先捕获实际笔触与主体色块
 * - 按明度从深到浅排序，方便画手直接评估色阶关系
 */
private fun extractPaletteFromProject(project: Project): List<String>? {
    var bmp = runCatching {
        val src = project.filePath.takeIf { it.isNotBlank() }?.let(::File)
        if (src != null && src.isFile && src.extension.lowercase() in setOf("revp", "kra")) {
            ZipFile(src).use { zip ->
                val entry = zip.getEntry("preview.png")
                    ?: zip.getEntry("mergedimage.png")
                    ?: zip.getEntry("thumbnail.png")
                entry?.let {
                    val bytes = zip.getInputStream(it).use { s -> s.readBytes() }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    val longEdge = max(bounds.outWidth, bounds.outHeight)
                    while (longEdge / (sample * 2) >= 64) sample *= 2
                    BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }
            }
        } else {
            null
        }
    }.getOrNull()

    if (bmp == null && project.previewPath.isNotBlank()) {
        val file = File(project.previewPath)
        if (file.isFile) {
            bmp = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                val longEdge = max(bounds.outWidth, bounds.outHeight)
                while (longEdge / (sample * 2) >= 64) sample *= 2
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()
        }
    }

    val bitmap = bmp ?: return null
    try {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return null

        val allPixels = ArrayList<Int>(256)
        val nonPaperPixels = ArrayList<Int>(256)
        val hsv = FloatArray(3)
        val stepX = max(1, w / 20)
        val stepY = max(1, h / 20)

        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                if (android.graphics.Color.alpha(px) >= 160) {
                    allPixels.add(px)
                    android.graphics.Color.colorToHSV(px, hsv)
                    val isNearPureWhite = hsv[1] < 0.08f && hsv[2] > 0.94f
                    if (!isNearPureWhite) {
                        nonPaperPixels.add(px)
                    }
                }
                x += stepX
            }
            y += stepY
        }

        val pool = if (nonPaperPixels.size >= 10) nonPaperPixels else allPixels
        if (pool.isEmpty()) return null

        // 按色相/明度桶聚类挑出 5 个有视觉区分度的代表色
        data class ColorCluster(
            var sumR: Long = 0,
            var sumG: Long = 0,
            var sumB: Long = 0,
            var count: Int = 0,
        ) {
            fun avgColor(): Int = android.graphics.Color.rgb(
                (sumR / count).toInt(),
                (sumG / count).toInt(),
                (sumB / count).toInt(),
            )
        }

        val buckets = HashMap<Int, ColorCluster>()
        for (px in pool) {
            android.graphics.Color.colorToHSV(px, hsv)
            val hBin = if (hsv[1] < 0.10f) 12 else ((hsv[0] / 30f).toInt().coerceIn(0, 11))
            val vBin = (hsv[2] * 3f).toInt().coerceIn(0, 2)
            val key = hBin * 4 + vBin
            val c = buckets.getOrPut(key) { ColorCluster() }
            c.sumR += android.graphics.Color.red(px)
            c.sumG += android.graphics.Color.green(px)
            c.sumB += android.graphics.Color.blue(px)
            c.count++
        }

        val candidates = buckets.values
            .sortedByDescending { it.count }
            .map { it.avgColor() }

        val chosen = ArrayList<Int>(5)
        for (cand in candidates) {
            if (chosen.size >= 5) break
            val tooClose = chosen.any { existing -> colorDistanceSq(existing, cand) < 1800 }
            if (!tooClose) chosen.add(cand)
        }
        // 不足 5 色时从候选与明度变体补齐
        for (cand in candidates) {
            if (chosen.size >= 5) break
            if (cand !in chosen) chosen.add(cand)
        }
        while (chosen.size < 5 && chosen.isNotEmpty()) {
            val base = chosen.last()
            android.graphics.Color.colorToHSV(base, hsv)
            hsv[2] = (hsv[2] + 0.14f).coerceIn(0.15f, 0.94f)
            chosen.add(android.graphics.Color.HSVToColor(hsv))
        }

        return chosen
            .sortedBy { Color(it).luminance() }
            .map { colorToHex(Color(it)) }
    } finally {
        bitmap.recycle()
    }
}

private fun colorDistanceSq(c1: Int, c2: Int): Int {
    val dr = android.graphics.Color.red(c1) - android.graphics.Color.red(c2)
    val dg = android.graphics.Color.green(c1) - android.graphics.Color.green(c2)
    val db = android.graphics.Color.blue(c1) - android.graphics.Color.blue(c2)
    return dr * dr + dg * dg + db * db
}

private fun colorToHex(color: Color): String {
    val argb = color.toArgb()
    return String.format(
        Locale.US,
        "#%02X%02X%02X",
        android.graphics.Color.red(argb),
        android.graphics.Color.green(argb),
        android.graphics.Color.blue(argb),
    )
}

/**
 * 灵感色板卡（Coolors 式无缝色带 + 画作提取/随机色彩和谐双模式）：
 * - 「画作取色」自动提取当前焦点画作的 5 色阶，随草稿切换联动更新
 * - 「随机灵感」基于 6 种色彩和谐理论实时生成不重复搭配
 * - 色块无缝紧贴排布以方便判断冷暖与明度对比；点任意色块立即设为主画笔颜色并复制 HEX
 */
@Composable
internal fun ColorInspirationCard(
    vm: PaintViewModel,
    colors: AppColors,
    hazeState: HazeState?,
    heroProject: Project?,
    preferChinese: Boolean,
    isEditing: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mode = vm.homePaletteMode // 0: 画作取色, 1: 随机灵感
    var nonce by remember { mutableStateOf(System.currentTimeMillis()) }
    var generated by remember(nonce) { mutableStateOf(generateHarmonyPalette(nonce)) }
    var extractedHexes by remember { mutableStateOf<List<String>?>(null) }

    val heroKey = "${heroProject?.filePath.orEmpty()}:${heroProject?.lastModified ?: 0L}"
    LaunchedEffect(heroKey, mode) {
        if (heroProject == null) {
            extractedHexes = null
        } else {
            extractedHexes = withContext(Dispatchers.IO) {
                extractPaletteFromProject(heroProject)
            }
        }
    }

    val usingArtwork = mode == 0 && heroProject != null && !extractedHexes.isNullOrEmpty()
    val activeHexes = if (usingArtwork) extractedHexes!! else generated.hexes
    val subLabel = when {
        usingArtwork -> stringResource(R.string.home_palette_from_art_label, heroProject!!.name)
        mode == 0 && heroProject == null -> stringResource(R.string.home_palette_no_art_hint)
        else -> stringResource(generated.rule.labelRes)
    }

    val savedToastFmt = stringResource(R.string.home_palette_saved_toast)
    val colorAppliedFmt = stringResource(R.string.home_palette_color_applied)

    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.home_card_palette_title),
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            text = subLabel,
                            color = colors.subText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (!isEditing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 模式切换胶囊：画作取色 / 随机灵感
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.panelHi.copy(alpha = 0.55f))
                                .padding(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ModeMiniTab(
                                label = stringResource(R.string.home_palette_mode_artwork),
                                selected = mode == 0,
                                colors = colors,
                                onClick = { vm.updateHomePaletteMode(0) },
                            )
                            ModeMiniTab(
                                label = stringResource(R.string.home_palette_mode_harmony),
                                selected = mode == 1,
                                colors = colors,
                                onClick = { vm.updateHomePaletteMode(1) },
                            )
                        }

                        if (mode == 1 || !usingArtwork) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(colors.panelHi.copy(alpha = 0.45f))
                                    .clickable {
                                        nonce = System.nanoTime()
                                        generated = generateHarmonyPalette(nonce)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.home_palette_refresh),
                                    tint = colors.text,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.16f))
                                .clickable {
                                    val saveName = subLabel.take(28)
                                    vm.createNewPalette(saveName, activeHexes)
                                    Toast.makeText(
                                        context,
                                        String.format(Locale.getDefault(), savedToastFmt, saveName),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BookmarkAdd,
                                contentDescription = stringResource(R.string.home_palette_save),
                                tint = colors.accent,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Coolors 式无缝紧贴色带：色彩直接相邻贴合，直觉判断冷暖与明度对比
            val stripShape = RoundedCornerShape(Theme.corners.card)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(stripShape)
                    .border(0.75.dp, colors.hairline, stripShape),
            ) {
                for (hex in activeHexes) {
                    val targetColor = remember(hex) {
                        Color(android.graphics.Color.parseColor(hex))
                    }
                    val animColor by animateColorAsState(
                        targetValue = targetColor,
                        animationSpec = tween(durationMillis = 360),
                        label = "SwatchAnim",
                    )
                    val labelColor = remember(targetColor) {
                        optimalTextColor(targetColor).copy(alpha = 0.86f)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(animColor)
                            .then(
                                if (!isEditing) {
                                    Modifier.clickable {
                                        vm.updateBrushColor(hex)
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("hex", hex))
                                        Toast.makeText(
                                            context,
                                            String.format(Locale.getDefault(), colorAppliedFmt, hex),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Text(
                            text = hex.removePrefix("#"),
                            color = labelColor,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeMiniTab(
    label: String,
    selected: Boolean,
    colors: AppColors,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) colors.panel else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) colors.text else colors.subText,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * 常用笔刷榜卡片：读取创作统计里 Top 3 笔刷及笔画占比。
 */
@Composable
internal fun TopBrushesCard(
    colors: AppColors,
    hazeState: HazeState?,
    stats: CreationStatsSummary,
    uiLocale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val top = remember(stats.topBrushes) { stats.topBrushes.take(3) }
    val maxCount = remember(top) { (top.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1) }

    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Brush,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.home_card_brushes_title),
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            if (top.isEmpty()) {
                Text(
                    text = stringResource(R.string.home_brushes_empty),
                    color = colors.subText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((brushName, count) in top) {
                        val ratio = (count.toFloat() / maxCount.toFloat()).coerceIn(0.08f, 1f)
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = brushName,
                                    color = colors.text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        R.string.home_brushes_strokes_count,
                                        String.format(uiLocale, "%,d", count),
                                    ),
                                    color = colors.subText,
                                    fontSize = 11.sp,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(colors.subText.copy(alpha = 0.14f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(ratio)
                                        .height(5.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent.copy(alpha = 0.85f)),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 创作里程碑卡片：浓缩展示累计画布、总作画时长与最长连续创作天数。
 */
@Composable
internal fun CreationMilestonesCard(
    colors: AppColors,
    hazeState: HazeState?,
    stats: CreationStatsSummary,
    uiLocale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalTime = remember(stats.totalDurationSeconds, uiLocale) {
        val hours = stats.totalDurationSeconds / 3600
        val mins = (stats.totalDurationSeconds % 3600) / 60
        if (hours > 0) String.format(uiLocale, "%dh %dm", hours, mins) else String.format(uiLocale, "%dm", mins)
    }

    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 15.dp),
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MilestoneCell(
                value = String.format(uiLocale, "%,d", stats.totalCanvases),
                label = stringResource(R.string.home_milestones_canvases),
                colors = colors,
                modifier = Modifier.weight(1f),
            )
            VerticalDivider(
                thickness = 0.75.dp,
                color = colors.hairline,
                modifier = Modifier.height(30.dp),
            )
            MilestoneCell(
                value = totalTime,
                label = stringResource(R.string.home_milestones_time),
                colors = colors,
                modifier = Modifier.weight(1f),
            )
            VerticalDivider(
                thickness = 0.75.dp,
                color = colors.hairline,
                modifier = Modifier.height(30.dp),
            )
            MilestoneCell(
                value = stringResource(R.string.home_milestones_days, stats.longestStreakDays),
                label = stringResource(R.string.home_milestones_streak),
                colors = colors,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MilestoneCell(
    value: String,
    label: String,
    colors: AppColors,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = colors.subText,
            fontSize = 11.sp,
            maxLines = 1,
        )
    }
}
