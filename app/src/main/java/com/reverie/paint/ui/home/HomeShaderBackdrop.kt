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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.reverie.paint.core.DeviceUtils
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.model.Project
import com.reverie.paint.model.ShaderFrameWatchdog
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.colorToHsl
import com.reverie.paint.ui.theme.hslToColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private data class ArtworkAtmospherePalette(
    val colorA: Color,
    val colorB: Color,
    val colorC: Color,
)

/**
 * 主页 AGSL Shader 动态艺术底景：
 * - 默认严格跟随当前主题配色；仅在开启 [followArtwork] 时从焦点画作提取氛围色
 * - API 33+ 使用 [RuntimeShader] 降分辨率离屏渲染三套艺术流光（30fps 节流 + 零重组绘制期读取）
 * - [paused] 或 [UiAnimationSpeed.OFF] 时暂停帧循环，零后台功耗
 */
@Composable
internal fun HomeShaderBackdrop(
    colors: AppColors,
    preset: HomeShaderPreset,
    activeProject: Project?,
    followArtwork: Boolean = false,
    paused: Boolean = false,
    enablePerfWatchdog: Boolean = false,
    onPerformanceDegraded: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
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
    val themePalette = remember(colors.accent, colors.accentHi, colors.bg, isDark) {
        defaultAtmospherePalette(colors, isDark)
    }

    var activePalette by remember(themePalette, followArtwork) {
        mutableStateOf(themePalette)
    }

    val previewPath = if (followArtwork) activeProject?.previewPath.orEmpty() else ""
    val previewModified = if (followArtwork) activeProject?.lastModified ?: 0L else 0L
    LaunchedEffect(followArtwork, previewPath, previewModified, themePalette) {
        if (!followArtwork || previewPath.isBlank()) {
            activePalette = themePalette
        } else {
            val resolved = withContext(Dispatchers.IO) {
                extractArtworkAtmosphere(
                    previewPath = previewPath,
                    fallback = themePalette,
                    accent = colors.accent,
                    isDark = isDark,
                )
            }
            activePalette = resolved
        }
    }

    val colorAnimSpec = remember { tween<Color>(durationMillis = 600) }
    val animColorA by animateColorAsState(activePalette.colorA, colorAnimSpec, label = "ShaderColorA")
    val animColorB by animateColorAsState(activePalette.colorB, colorAnimSpec, label = "ShaderColorB")
    val animColorC by animateColorAsState(activePalette.colorC, colorAnimSpec, label = "ShaderColorC")

    val latestOnPerfDegraded by rememberUpdatedState(onPerformanceDegraded)
    val expectedFrameMs = remember(context) { 1000f / DeviceUtils.displayRefreshRateHz(context) }

    val speed = Motion.currentSpeed
    val shaderTimeState = remember { mutableFloatStateOf(3.2f) }
    LaunchedEffect(speed, preset, isForeground, lowPower, paused, enablePerfWatchdog) {
        if (speed == UiAnimationSpeed.OFF) {
            shaderTimeState.floatValue = 3.2f
            return@LaunchedEffect
        }
        if (!isForeground || paused) return@LaunchedEffect
        val rate = if (speed == UiAnimationSpeed.FAST) 1.35f else 1.0f
        // 柔和流光背景最高 30fps（省电/低电量 20fps），显著降低 GPU 片元开销
        val minEmitNanos = if (lowPower) 1_000_000_000L / 20L else 1_000_000_000L / 30L
        val watchdog = ShaderFrameWatchdog(expectedFrameMs = expectedFrameMs)
        var degradedTriggered = false
        var lastFrameNanos = 0L
        var lastEmitNanos = 0L
        var pendingAdvance = 0f
        while (true) {
            val now = withFrameNanos { it }
            if (lastFrameNanos != 0L) {
                val frameMs = (now - lastFrameNanos) / 1_000_000f
                if (enablePerfWatchdog && !degradedTriggered && watchdog.recordFrameMs(frameMs)) {
                    degradedTriggered = true
                    latestOnPerfDegraded()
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

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        AgslShaderCanvas(
            preset = preset,
            timeProvider = { shaderTimeState.floatValue },
            baseBg = colors.bg,
            colorA = animColorA,
            colorB = animColorB,
            colorC = animColorC,
            isDark = isDark,
            modifier = modifier.fillMaxSize(),
        )
    } else {
        FallbackAtmosphereCanvas(
            preset = preset,
            timeProvider = { shaderTimeState.floatValue },
            baseBg = colors.bg,
            colorA = animColorA,
            colorB = animColorB,
            colorC = animColorC,
            isDark = isDark,
            modifier = modifier.fillMaxSize(),
        )
    }
}

private fun readPowerSaveMode(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

private const val SHADER_DOWNSAMPLE_DIVISOR = 3f

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslShaderCanvas(
    preset: HomeShaderPreset,
    timeProvider: () -> Float,
    baseBg: Color,
    colorA: Color,
    colorB: Color,
    colorC: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val shader = remember(preset) {
        runCatching {
            RuntimeShader(
                when (preset) {
                    HomeShaderPreset.WATERCOLOR_AURORA -> SHADER_WATERCOLOR_AURORA
                    HomeShaderPreset.SOFT_STARDUST -> SHADER_SOFT_STARDUST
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
            colorA = colorA,
            colorB = colorB,
            colorC = colorC,
            isDark = isDark,
            modifier = modifier,
        )
        return
    }

    val nativePaint = remember(shader) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.shader = shader
        }
    }
    val layerPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
    val renderNode = remember {
        RenderNode("HomeShaderBackdropNode").apply {
            setUseCompositingLayer(true, layerPaint)
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val time = timeProvider()

        val native = drawContext.canvas.nativeCanvas
        if (native.isHardwareAccelerated && w >= 64f && h >= 64f) {
            val scaledW = (w / SHADER_DOWNSAMPLE_DIVISOR).roundToInt().coerceAtLeast(16)
            val scaledH = (h / SHADER_DOWNSAMPLE_DIVISOR).roundToInt().coerceAtLeast(16)
            shader.setFloatUniform("uResolution", scaledW.toFloat(), scaledH.toFloat())
            shader.setFloatUniform("uTime", time)
            shader.setFloatUniform("uBaseBg", baseBg.red, baseBg.green, baseBg.blue, baseBg.alpha)
            shader.setFloatUniform("uColorA", colorA.red, colorA.green, colorA.blue, colorA.alpha)
            shader.setFloatUniform("uColorB", colorB.red, colorB.green, colorB.blue, colorB.alpha)
            shader.setFloatUniform("uColorC", colorC.red, colorC.green, colorC.blue, colorC.alpha)
            shader.setFloatUniform("uIsDark", if (isDark) 1f else 0f)

            renderNode.setPosition(0, 0, scaledW, scaledH)
            val recording = renderNode.beginRecording(scaledW, scaledH)
            recording.drawRect(0f, 0f, scaledW.toFloat(), scaledH.toFloat(), nativePaint)
            renderNode.endRecording()

            native.save()
            native.scale(w / scaledW.toFloat(), h / scaledH.toFloat())
            native.drawRenderNode(renderNode)
            native.restore()
        } else {
            shader.setFloatUniform("uResolution", w, h)
            shader.setFloatUniform("uTime", time)
            shader.setFloatUniform("uBaseBg", baseBg.red, baseBg.green, baseBg.blue, baseBg.alpha)
            shader.setFloatUniform("uColorA", colorA.red, colorA.green, colorA.blue, colorA.alpha)
            shader.setFloatUniform("uColorB", colorB.red, colorB.green, colorB.blue, colorB.alpha)
            shader.setFloatUniform("uColorC", colorC.red, colorC.green, colorC.blue, colorC.alpha)
            shader.setFloatUniform("uIsDark", if (isDark) 1f else 0f)
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, w, h, nativePaint)
            }
        }
    }
}

@Composable
private fun FallbackAtmosphereCanvas(
    preset: HomeShaderPreset,
    timeProvider: () -> Float,
    baseBg: Color,
    colorA: Color,
    colorB: Color,
    colorC: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        drawRect(color = baseBg)
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val time = timeProvider()
        val t = time * 0.25f
        val driftX1 = 0.24f + 0.08f * sin(t)
        val driftY1 = 0.22f + 0.06f * cos(t * 0.8f)
        val driftX2 = 0.78f + 0.07f * cos(t * 0.7f)
        val driftY2 = 0.68f + 0.08f * sin(t * 0.9f)

        val alphaPrimary = if (isDark) 0.34f else 0.24f
        val alphaSecondary = if (isDark) 0.26f else 0.18f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(colorA.copy(alpha = alphaPrimary), Color.Transparent),
                center = Offset(w * driftX1, h * driftY1),
                radius = max(w, h) * 0.68f,
            ),
            radius = max(w, h) * 0.68f,
            center = Offset(w * driftX1, h * driftY1),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(colorB.copy(alpha = alphaSecondary), Color.Transparent),
                center = Offset(w * driftX2, h * driftY2),
                radius = max(w, h) * 0.62f,
            ),
            radius = max(w, h) * 0.62f,
            center = Offset(w * driftX2, h * driftY2),
        )

        if (preset == HomeShaderPreset.SOFT_STARDUST) {
            val moteColor = lerp(colorC, Color.White, if (isDark) 0.45f else 0.2f)
            for (i in 0 until 18) {
                val seed = (i + 1) * 1.6180339f
                val px = ((seed * 0.37f + sin(t * 0.4f + seed) * 0.03f) % 1f + 1f) % 1f
                val py = ((seed * 0.61f - (time * 0.018f * (0.6f + (i % 3) * 0.25f))) % 1f + 1f) % 1f
                val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(time * 1.1f + seed * 4f))
                val r = (1.5f + (i % 4) * 1.1f) * density
                drawCircle(
                    color = moteColor.copy(alpha = (if (isDark) 0.32f else 0.22f) * twinkle),
                    radius = r,
                    center = Offset(px * w, py * h),
                )
            }
        } else {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colorC.copy(alpha = alphaSecondary * 0.85f), Color.Transparent),
                    center = Offset(w * 0.52f, h * 0.44f),
                    radius = max(w, h) * 0.55f,
                ),
                radius = max(w, h) * 0.55f,
                center = Offset(w * 0.52f, h * 0.44f),
            )
        }
    }
}

private fun defaultAtmospherePalette(colors: AppColors, isDark: Boolean): ArtworkAtmospherePalette {
    val accent = colors.accent
    val accentHi = colors.accentHi
    val hsl = colorToHsl(accent)
    val analogousHue = (hsl[0] + 24f) % 360f
    val analogousSat = (hsl[1] * 0.85f).coerceIn(0.12f, 0.72f)
    val analogousLit = if (isDark) hsl[2].coerceIn(0.36f, 0.68f) else hsl[2].coerceIn(0.45f, 0.76f)
    val analogous = hslToColor(analogousHue, analogousSat, analogousLit)
    return ArtworkAtmospherePalette(
        colorA = accent,
        colorB = lerp(accentHi, analogous, 0.55f),
        colorC = lerp(accent, colors.bg, if (isDark) 0.28f else 0.20f),
    )
}

private fun extractArtworkAtmosphere(
    previewPath: String,
    fallback: ArtworkAtmospherePalette,
    accent: Color,
    isDark: Boolean,
): ArtworkAtmospherePalette {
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

        // 12 个色相桶，累计高饱和度像素用于挑出主色与副色
        val bucketCount = 12
        val sumR = FloatArray(bucketCount)
        val sumG = FloatArray(bucketCount)
        val sumB = FloatArray(bucketCount)
        val weight = FloatArray(bucketCount)
        var allR = 0f
        var allG = 0f
        var allB = 0f
        var allCount = 0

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
                    allR += r
                    allG += g
                    allB += b
                    allCount++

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

        if (allCount == 0) return fallback

        val ranked = (0 until bucketCount)
            .filter { weight[it] > 0f }
            .sortedByDescending { weight[it] }

        fun toneForStudio(raw: Color): Color {
            val targetHsv = FloatArray(3)
            android.graphics.Color.colorToHSV(raw.toArgb(), targetHsv)
            if (isDark) {
                targetHsv[1] = targetHsv[1].coerceIn(0.24f, 0.62f)
                targetHsv[2] = targetHsv[2].coerceIn(0.45f, 0.78f)
            } else {
                targetHsv[1] = targetHsv[1].coerceIn(0.20f, 0.50f)
                targetHsv[2] = targetHsv[2].coerceIn(0.62f, 0.88f)
            }
            return Color(android.graphics.Color.HSVToColor(targetHsv))
        }

        val avgColor = Color(allR / allCount, allG / allCount, allB / allCount)
        val primary = if (ranked.isNotEmpty()) {
            val b0 = ranked[0]
            toneForStudio(Color(sumR[b0] / weight[b0], sumG[b0] / weight[b0], sumB[b0] / weight[b0]))
        } else {
            toneForStudio(lerp(avgColor, accent, 0.45f))
        }

        val secondaryIdx = ranked.drop(1).firstOrNull { idx ->
            val diff = kotlin.math.abs(idx - ranked[0])
            min(diff, bucketCount - diff) >= 2
        } ?: ranked.getOrNull(1)

        val secondary = if (secondaryIdx != null) {
            toneForStudio(
                Color(
                    sumR[secondaryIdx] / weight[secondaryIdx],
                    sumG[secondaryIdx] / weight[secondaryIdx],
                    sumB[secondaryIdx] / weight[secondaryIdx],
                ),
            )
        } else {
            lerp(primary, fallback.colorB, 0.5f)
        }

        val tertiary = lerp(primary, secondary, 0.5f)
        return ArtworkAtmospherePalette(
            colorA = lerp(primary, accent, 0.16f),
            colorB = secondary,
            colorC = tertiary,
        )
    } finally {
        bmp.recycle()
    }
}

private const val SHADER_WATERCOLOR_AURORA = """
uniform float2 uResolution;
uniform float uTime;
uniform float4 uBaseBg;
uniform float4 uColorA;
uniform float4 uColorB;
uniform float4 uColorC;
uniform float uIsDark;

float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm3(float2 p) {
    float v = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 3; i++) {
        v += amp * noise(p);
        p = p * 2.03 + float2(17.1, 31.7);
        amp *= 0.5;
    }
    return v;
}

float fbm2(float2 p) {
    return 0.5 * noise(p) + 0.25 * noise(p * 2.03 + float2(17.1, 31.7));
}

half4 main(float2 fragCoord) {
    float minDim = max(min(uResolution.x, uResolution.y), 1.0);
    float2 uv = fragCoord / max(uResolution, float2(1.0));
    float2 p = (fragCoord - 0.5 * uResolution) / minDim;

    float t = uTime * 0.14;
    float2 q = float2(
        fbm2(p * 1.45 + float2(t * 0.45, -t * 0.28)),
        fbm2(p * 1.45 + float2(-t * 0.32 + 4.2, t * 0.36 + 1.9))
    );
    float2 r = float2(
        fbm2(p * 1.85 + 1.6 * q + float2(t * 0.22, 2.7)),
        fbm2(p * 1.85 + 1.6 * q + float2(-t * 0.19, 6.1))
    );

    float flow = fbm3(p * 1.35 + 1.5 * r);
    float spotA = exp(-dot(p - float2(-0.34, -0.26), p - float2(-0.34, -0.26)) * 1.8);
    float spotB = exp(-dot(p - float2(0.36, 0.22), p - float2(0.36, 0.22)) * 1.6);

    half3 wash = mix(half3(uColorA.rgb), half3(uColorB.rgb), half(smoothstep(0.22, 0.78, flow)));
    wash = mix(wash, half3(uColorC.rgb), half(smoothstep(0.30, 0.85, q.x) * 0.55));

    float strength = mix(0.25, 0.38, uIsDark);
    float mask = clamp(flow * 0.65 + spotA * 0.42 + spotB * 0.38, 0.0, 1.0);
    float edgeFade = 1.0 - smoothstep(0.45, 1.25, length(uv - float2(0.5, 0.45))) * 0.32;

    half3 col = mix(half3(uBaseBg.rgb), wash, half(mask * strength * edgeFade));
    float dither = (hash21(fragCoord) - 0.5) * 0.008;
    col = clamp(col + half3(dither), half3(0.0), half3(1.0));
    return half4(col, 1.0);
}
"""

private const val SHADER_SOFT_STARDUST = """
uniform float2 uResolution;
uniform float uTime;
uniform float4 uBaseBg;
uniform float4 uColorA;
uniform float4 uColorB;
uniform float4 uColorC;
uniform float uIsDark;

float hash21(float2 p) {
    p = fract(p * float2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float starLayer(float2 uv, float scale, float speed, float time) {
    float2 st = uv * scale + float2(time * speed * 0.28, -time * speed);
    float2 id = floor(st);
    float2 gv = fract(st) - 0.5;
    float h = hash21(id);
    if (h < 0.58) return 0.0;
    float2 off = float2(hash21(id + 13.7), hash21(id + 41.3)) - 0.5;
    float d = length(gv - off * 0.58);
    float radius = mix(0.05, 0.16, fract(h * 19.3));
    float twinkle = 0.45 + 0.55 * sin(time * (0.9 + fract(h * 7.1) * 1.4) + h * 18.0);
    float glow = smoothstep(radius, 0.0, d);
    return glow * glow * twinkle;
}

half4 main(float2 fragCoord) {
    float minDim = max(min(uResolution.x, uResolution.y), 1.0);
    float2 p = (fragCoord - 0.5 * uResolution) / minDim;

    float breathe = 0.5 + 0.5 * sin(uTime * 0.35);
    float glowA = exp(-dot(p - float2(-0.30, -0.25), p - float2(-0.30, -0.25)) * (1.7 + 0.25 * breathe));
    float glowB = exp(-dot(p - float2(0.38, 0.30), p - float2(0.38, 0.30)) * 1.9);

    half3 col = half3(uBaseBg.rgb);
    float auraStrength = mix(0.24, 0.38, uIsDark);
    col = mix(col, half3(uColorA.rgb), half(glowA * auraStrength));
    col = mix(col, half3(uColorB.rgb), half(glowB * auraStrength * 0.85));

    float dust = 0.0;
    dust += starLayer(p, 5.2, 0.035, uTime) * 0.85;
    dust += starLayer(p + float2(3.1, 1.7), 9.0, 0.055, uTime) * 0.55;
    dust += starLayer(p + float2(7.4, 5.2), 14.5, 0.080, uTime) * 0.35;

    half3 moteTint = mix(half3(uColorC.rgb), half3(1.0, 0.99, 0.96), half(mix(0.30, 0.65, uIsDark)));
    float dustStrength = mix(0.34, 0.56, uIsDark);
    col = mix(col, moteTint, half(clamp(dust * dustStrength, 0.0, 0.85)));

    float dither = (hash21(fragCoord) - 0.5) * 0.008;
    return half4(clamp(col + half3(dither), half3(0.0), half3(1.0)), 1.0);
}
"""

private const val SHADER_PAPER_RIPPLE = """
uniform float2 uResolution;
uniform float uTime;
uniform float4 uBaseBg;
uniform float4 uColorA;
uniform float4 uColorB;
uniform float4 uColorC;
uniform float uIsDark;

float hash21(float2 p) {
    p = fract(p * float2(127.1, 311.7));
    p += dot(p, p + 19.19);
    return fract(p.x * p.y);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + float2(1.0, 0.0)), u.x),
        mix(hash21(i + float2(0.0, 1.0)), hash21(i + float2(1.0, 1.0)), u.x),
        u.y
    );
}

half4 main(float2 fragCoord) {
    float minDim = max(min(uResolution.x, uResolution.y), 1.0);
    float2 p = (fragCoord - 0.5 * uResolution) / minDim;
    float t = uTime * 0.24;

    float wave1 = sin(p.x * 3.1 + p.y * 2.2 + t + noise(p * 2.4 + t * 0.2) * 1.8);
    float wave2 = cos(p.x * 2.3 - p.y * 3.4 - t * 0.8 + noise(p * 3.2 - t * 0.15) * 1.4);
    float silk = 0.5 + 0.5 * (wave1 * 0.55 + wave2 * 0.45);
    float caustic = pow(silk, 2.2);

    float grain = (noise(fragCoord * 0.28) - 0.5) * 0.028 + (noise(fragCoord * 0.07) - 0.5) * 0.022;

    half3 ribbon = mix(half3(uColorA.rgb), half3(uColorB.rgb), half(0.5 + 0.5 * sin(p.y * 1.8 - p.x * 1.4 + t * 0.5)));
    float strength = mix(0.22, 0.34, uIsDark);
    half3 col = mix(half3(uBaseBg.rgb), ribbon, half(caustic * strength));
    col += half3(grain * mix(0.85, 0.65, uIsDark));

    return half4(clamp(col, half3(0.0), half3(1.0)), 1.0);
}
"""
