/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.reverie.paint.core.DeviceUtils
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.autoDisableHomeShaderForPerf
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.ShaderFrameWatchdog
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.blendColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 主页与设置共用同一帧时钟，避免切换标签时重置颜色和动画相位。 */
@Composable
internal fun HomeShaderBackdrop(vm: PaintViewModel, inSettings: Boolean) {
    val colors = Theme.current
    val preset = vm.homeShaderPreset
    val followArtwork = vm.homeShaderFollowArtwork
    val enablePerfWatchdog = !inSettings && !vm.homeShaderUserForced && !vm.showWorkspaceSetupDialog
    val selectedHeroPath = if (followArtwork) vm.homeHeroProjectPath else null
    val projects = if (followArtwork) vm.projects else emptyList()
    val activeProject = remember(projects, selectedHeroPath) {
        if (projects.isEmpty()) {
            null
        } else {
            val artworks = buildList {
                for (item in projects) {
                    if (item.isFolder) addAll(item.items.filter { !it.isFolder }) else add(item)
                }
            }
            artworks.firstOrNull { it.filePath == selectedHeroPath } ?: artworks.maxByOrNull { it.lastModified }
        }
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isForeground by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { isForeground = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isForeground = false }

    var powerSaveMode by remember(context) {
        mutableStateOf(readPowerSaveMode(context))
    }
    var batteryPercent by remember { mutableIntStateOf(100) }
    var batteryCharging by remember { mutableStateOf(true) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                when (intent?.action) {
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> powerSaveMode = readPowerSaveMode(context)
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                        if (level >= 0 && scale > 0) {
                            batteryPercent = (level * 100 / scale).coerceIn(0, 100)
                        }
                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        batteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        }.isSuccess
        onDispose {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
        }
    }
    val lowPower = powerSaveMode || (batteryPercent <= 15 && !batteryCharging)

    val isDark = colors.bg.luminance() < 0.5f
    // 只用一个主色，层次由光影而非额外色相产生。
    val accent = colors.accent
    var tint by remember(accent, followArtwork, isDark) { mutableStateOf(accent) }
    val previewPath = activeProject?.previewPath.orEmpty()
    val previewModified = activeProject?.lastModified ?: 0L
    LaunchedEffect(previewPath, previewModified, accent, isDark, followArtwork) {
        tint = if (previewPath.isBlank()) accent else withContext(Dispatchers.IO) {
            extractArtworkTint(previewPath, accent, isDark)
        }
    }

    val speed = Motion.currentSpeed
    val colorAnimSpec = remember(speed) {
        tween<Color>(durationMillis = if (speed == UiAnimationSpeed.OFF) 0 else 600)
    }
    val animatedTint by animateColorAsState(tint, colorAnimSpec, label = "BackdropTint")

    val expectedFrameMs = remember(context) { 1000f / DeviceUtils.displayRefreshRateHz(context) }

    val shaderTimeState = remember { mutableFloatStateOf(3.2f) }
    LaunchedEffect(speed, isForeground, lowPower, inSettings, enablePerfWatchdog) {
        if (speed == UiAnimationSpeed.OFF) {
            shaderTimeState.floatValue = 3.2f
            return@LaunchedEffect
        }
        if (!isForeground) return@LaunchedEffect
        val rate = if (speed == UiAnimationSpeed.FAST) 1.35f else 1.0f
        // 设置页让出滚动预算；低电量时进一步减少刷新
        val minEmitNanos = 1_000_000_000L / when {
            lowPower -> 15L
            inSettings -> 20L
            else -> 30L
        }
        val watchdog = ShaderFrameWatchdog(expectedFrameMs = expectedFrameMs)
        var lastFrameNanos = 0L
        var lastEmitNanos = 0L
        var pendingAdvance = 0f
        while (true) {
            val now = withFrameNanos { it }
            if (lastFrameNanos != 0L) {
                val frameMs = (now - lastFrameNanos) / 1_000_000f
                if (enablePerfWatchdog && watchdog.recordFrameMs(frameMs)) {
                    vm.autoDisableHomeShaderForPerf()
                    return@LaunchedEffect
                }
                val dt = ((now - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                pendingAdvance += dt * rate
            }
            lastFrameNanos = now
            if (lastEmitNanos == 0L) {
                lastEmitNanos = now
                continue
            }
            if (now - lastEmitNanos < minEmitNanos) continue
            lastEmitNanos = now
            if (pendingAdvance > 0f) {
                shaderTimeState.floatValue = (shaderTimeState.floatValue + pendingAdvance) % 3600f
                pendingAdvance = 0f
            }
        }
    }

    // 深色底景单独压暗，避免流光把整页抬亮，保留面板与文字的主题对比度。
    val baseBg = if (isDark) blendColors(colors.bg, Color.Black, 0.38f) else colors.bg
    val strength = (if (inSettings) 0.64f else 1f) * (if (isDark) 0.68f else 1f)

    // 将绘制期时间读取与卡片、设置列表隔离。
    val modifier = Modifier.fillMaxSize().graphicsLayer()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        AgslShaderCanvas(
            lowPower = lowPower,
            preset = preset,
            timeProvider = { shaderTimeState.floatValue },
            baseBg = baseBg,
            strength = strength,
            tint = animatedTint,
            isDark = isDark,
            modifier = modifier,
        )
    } else {
        FallbackAtmosphereCanvas(
            preset = preset,
            timeProvider = { shaderTimeState.floatValue },
            baseBg = baseBg,
            strength = strength,
            tint = animatedTint,
            isDark = isDark,
            modifier = modifier,
        )
    }
}

private fun readPowerSaveMode(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslShaderCanvas(
    lowPower: Boolean,
    preset: HomeShaderPreset,
    timeProvider: () -> Float,
    baseBg: Color,
    strength: Float,
    tint: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val shader = remember(preset) {
        runCatching {
            RuntimeShader(
                when (preset) {
                    HomeShaderPreset.WATERCOLOR_AURORA -> SHADER_WATERCOLOR_AURORA
                    HomeShaderPreset.SILK_VEIL -> SHADER_SILK_VEIL
                    HomeShaderPreset.PAPER_RIPPLE -> SHADER_PAPER_RIPPLE
                },
            )
        }.getOrNull()
    }

    if (shader == null) {
        FallbackAtmosphereCanvas(
            preset = preset,
            timeProvider = timeProvider,
            baseBg = baseBg,
            strength = strength,
            tint = tint,
            isDark = isDark,
            modifier = modifier,
        )
        return
    }

    // 纱幕高光和纸纹需要更多细节。长边设上限，避免大屏 GPU 成本随像素数增长。
    val maxEdge = when {
        lowPower -> 448f
        preset == HomeShaderPreset.WATERCOLOR_AURORA -> 576f
        else -> 768f
    }
    val paint = remember(shader) { Paint().also { it.shader = shader } }
    val node = remember {
        RenderNode("HomeShaderBackdropNode").apply {
            setUseCompositingLayer(true, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
    DisposableEffect(node) { onDispose { node.discardDisplayList() } }

    // 每帧只更新时钟。颜色、尺寸变化时才重新上传其余参数。
    Spacer(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val scale = if (min(w, h) >= 64f) min(1f / 3f, maxEdge / max(w, h)) else 1f
        val sw = (w * scale).roundToInt().coerceAtLeast(1)
        val sh = (h * scale).roundToInt().coerceAtLeast(1)
        node.setPosition(0, 0, sw, sh)
        shader.setFloatUniform("uResolution", sw.toFloat(), sh.toFloat())
        shader.setFloatUniform("uBaseBg", baseBg.red, baseBg.green, baseBg.blue)
        shader.setFloatUniform("uTint", tint.red, tint.green, tint.blue)
        shader.setFloatUniform("uStrength", strength)
        shader.setFloatUniform("uIsDark", if (isDark) 1f else 0f)
        onDrawBehind {
            if (w < 1f || h < 1f) return@onDrawBehind
            val native = drawContext.canvas.nativeCanvas
            shader.setFloatUniform("uTime", timeProvider())
            native.save()
            native.scale(w / sw, h / sh)
            if (native.isHardwareAccelerated) {
                val recording = node.beginRecording(sw, sh)
                recording.drawRect(0f, 0f, sw.toFloat(), sh.toFloat(), paint)
                node.endRecording()
                native.drawRenderNode(node)
            } else {
                native.drawRect(0f, 0f, sw.toFloat(), sh.toFloat(), paint)
            }
            native.restore()
        }
    })
}

@Composable
private fun FallbackAtmosphereCanvas(
    preset: HomeShaderPreset,
    timeProvider: () -> Float,
    baseBg: Color,
    strength: Float,
    tint: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    // 旧版 Android 复用以原点为中心的渐变，逐帧只平移画布。
    Spacer(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val edge = max(w, h).coerceAtLeast(1f)
        fun glow(alpha: Float, radius: Float) = Brush.radialGradient(
            colors = listOf(tint.copy(alpha = alpha * strength), tint.copy(alpha = 0f)),
            center = Offset.Zero,
            radius = radius,
        )
        val primary = glow(if (isDark) 0.34f else 0.24f, edge * 0.68f)
        val secondary = glow(if (isDark) 0.26f else 0.18f, edge * 0.62f)
        val wash = glow(if (isDark) 0.22f else 0.15f, edge * 0.55f)
        onDrawBehind {
            if (w <= 1f || h <= 1f) return@onDrawBehind
            drawRect(color = baseBg)
            val time = timeProvider()
            val t = time * 0.25f
            translate(w * (0.24f + 0.08f * sin(t)), h * (0.22f + 0.06f * cos(t * 0.8f))) {
                drawCircle(primary, edge * 0.68f, Offset.Zero)
            }
            translate(w * (0.78f + 0.07f * cos(t * 0.7f)), h * (0.68f + 0.08f * sin(t * 0.9f))) {
                drawCircle(secondary, edge * 0.62f, Offset.Zero)
            }
            if (preset == HomeShaderPreset.SILK_VEIL) {
                translate(w * 0.5f, h * (0.5f + 0.1f * sin(t))) {
                    rotate(-32f + 12f * cos(t), pivot = Offset.Zero) {
                        scale(1.4f, 0.2f, pivot = Offset.Zero) {
                            drawCircle(wash, edge * 0.55f, Offset.Zero)
                        }
                    }
                }
            } else {
                translate(w * 0.52f, h * 0.44f) { drawCircle(wash, edge * 0.55f, Offset.Zero) }
            }
        }
    })
}

private fun extractArtworkTint(previewPath: String, fallback: Color, isDark: Boolean): Color {
    val file = File(previewPath)
    if (!file.exists() || file.length() <= 0L) return fallback

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(previewPath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return fallback

    var sample = 1
    val longEdge = max(bounds.outWidth, bounds.outHeight)
    while (longEdge / (sample * 2) >= 48) {
        sample *= 2
    }

    val bmp = runCatching {
        BitmapFactory.decodeFile(
            previewPath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }.getOrNull() ?: return fallback

    try {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return fallback

        // 12 个色相桶，只取权重最高的色相，灰度画作沿用主题色
        val bucketCount = 12
        val sumR = FloatArray(bucketCount)
        val sumG = FloatArray(bucketCount)
        val sumB = FloatArray(bucketCount)
        val weight = FloatArray(bucketCount)
        val hsv = FloatArray(3)
        val stepX = max(1, w / 24)
        val stepY = max(1, h / 24)

        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bmp.getPixel(x, y)
                val alpha = android.graphics.Color.alpha(px)
                if (alpha >= 120) {
                    val r = android.graphics.Color.red(px) / 255f
                    val g = android.graphics.Color.green(px) / 255f
                    val b = android.graphics.Color.blue(px) / 255f
                    android.graphics.Color.colorToHSV(px, hsv)
                    val sat = hsv[1]
                    val valLum = hsv[2]
                    if (sat > 0.14f && valLum in 0.14f..0.95f) {
                        val bucket = ((hsv[0] / 30f).toInt()).coerceIn(0, bucketCount - 1)
                        val wPix = (0.4f + sat * 1.8f) * min(1f, valLum + 0.25f)
                        sumR[bucket] += r * wPix
                        sumG[bucket] += g * wPix
                        sumB[bucket] += b * wPix
                        weight[bucket] += wPix
                    }
                }
                x += stepX
            }
            y += stepY
        }

        val best = weight.indices.maxByOrNull { weight[it] } ?: return fallback
        val total = weight[best]
        if (total <= 0f) return fallback
        android.graphics.Color.RGBToHSV(
            (255f * sumR[best] / total).roundToInt().coerceIn(0, 255),
            (255f * sumG[best] / total).roundToInt().coerceIn(0, 255),
            (255f * sumB[best] / total).roundToInt().coerceIn(0, 255),
            hsv,
        )
        hsv[1] = hsv[1].coerceAtMost(if (isDark) 0.55f else 0.48f)
        hsv[2] = if (isDark) hsv[2].coerceIn(0.45f, 0.78f) else hsv[2].coerceIn(0.55f, 0.88f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    } finally {
        bmp.recycle()
    }
}

private const val SHADER_COMMON = """
uniform float2 uResolution;
uniform float uTime;
uniform float3 uBaseBg;
uniform float3 uTint;
uniform float uIsDark;
uniform float uStrength;

float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float2 position(float2 frag) {
    return (frag - 0.5 * uResolution) / min(uResolution.x, uResolution.y);
}

half4 finishColor(float3 col, float2 frag, float grain) {
    float dither = fract(52.982 * fract(dot(frag, float2(0.06711, 0.00584)))) - 0.5;
    return half4(half3(clamp(mix(uBaseBg, col, uStrength) + grain * dither, 0.0, 1.0)), 1.0);
}
"""

private const val SHADER_WATERCOLOR_AURORA = SHADER_COMMON + """
float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + float2(1.0, 0.0)), u.x),
        mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0, 1.0)), u.x), u.y);
}

half4 main(float2 frag) {
    float2 p = position(frag);
    float t = uTime * 0.075;
    float a = noise(p * 2.2 + float2(t, -0.6 * t));
    float b = noise(p * 3.5 + float2(-0.7 * t, t) + a);
    float f = noise(p * 6.0 + float2(a, b) * 1.6 - t);
    float flow = 0.45 * a + 0.40 * b + 0.15 * f;
    float band = p.y + 0.44 * p.x + 0.72 * (flow - 0.5);
    float rim = 1.0 - smoothstep(0.0, 0.055, abs(band + 0.24));
    float bloom = 1.0 - smoothstep(0.0, 0.46, abs(band + 0.19));
    float density = 0.025 + 0.21 * bloom + 0.072 * rim + 0.12 * abs(flow - 0.5)
                  + 0.14 * smoothstep(0.14, 0.46, band);
    return finishColor(mix(uBaseBg, uTint, density * mix(0.72, 1.0, uIsDark)), frag, 0.008);
}
"""

private const val SHADER_SILK_VEIL = SHADER_COMMON + """
float veil(float d, float width) {
    float x = d / width;
    float edge = 1.0 / (1.0 + 575.0 * x * x);
    float body = 1.0 - smoothstep(-0.05, 1.0, x);
    float fade = smoothstep(-0.10, 0.10, x);
    return 0.51 * edge + 0.58 * body * fade;
}

half4 main(float2 frag) {
    float2 p = frag / uResolution - 0.5;
    float t = uTime * 0.16;
    float x = p.x + 0.17 * p.y;
    float a = sin(4.6 * x + t);
    float b = sin(3.4 * x - 0.76 * t);
    float y = p.y + 0.74 * x + 0.12 * a;
    float bend = 0.22 * b - 0.085;
    float silk = veil(y + bend, 0.34 + 0.1 * b);
    float lining = veil(y + 0.72 * bend + 0.045 * a, 0.107);
    float curl = veil(-y + 0.24 * a + 0.17, 0.28 - 0.09 * b);
    float haze = 1.0 / (1.0 + 12.0 * y * y);
    float light = 0.32 * silk + 0.17 * lining + 0.26 * curl + 0.07 * haze;
    return finishColor(mix(uBaseBg, uTint, light * mix(0.76, 1.0, uIsDark)), frag, 0.008);
}
"""

private const val SHADER_PAPER_RIPPLE = SHADER_COMMON + """
half4 main(float2 frag) {
    float2 p = position(frag);
    float t = uTime * 0.18;
    float arc = p.y + 0.36 * p.x + 0.16 * sin(4.5 * p.x + t);
    float wave = arc * 2.9 + 0.24 * sin(7.0 * arc - 2.2 * p.x - t) + t * 0.4;
    float fold = fract(wave);
    float crest = 1.0 - smoothstep(0.0, 0.045, min(fold, 1.0 - fold));
    float wash = smoothstep(0.0, 1.0, fold) * (1.0 - smoothstep(0.94, 1.0, fold));
    float density = 0.034 + wash * 0.185 + crest * 0.14;
    return finishColor(mix(uBaseBg, uTint, density * mix(0.68, 1.0, uIsDark)), frag, 0.026);
}
"""
