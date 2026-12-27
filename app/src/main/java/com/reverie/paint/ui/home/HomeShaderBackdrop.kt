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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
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
import com.reverie.paint.studio.home.FallbackAtmosphereCanvas
import com.reverie.paint.studio.home.HomeAtmosphere
import com.reverie.paint.studio.home.HomeShaderFrame
import com.reverie.paint.studio.home.artworkAtmosphereTint
import com.reverie.paint.studio.home.source
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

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

    HomeAtmosphere(
        preset = preset, tint = tint, background = colors.bg, speed = Motion.currentSpeed,
        isForeground = isForeground, lowPower = lowPower, inSettings = inSettings,
        expectedFrameMs = remember(context) { 1000f / DeviceUtils.displayRefreshRateHz(context) },
        onSlowFrames = if (enablePerfWatchdog) ({ vm.autoDisableHomeShaderForPerf() }) else null,
    ) { frame ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) AgslShaderCanvas(frame)
        else FallbackAtmosphereCanvas(frame)
    }
}

private fun readPowerSaveMode(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslShaderCanvas(frame: HomeShaderFrame) {
    val shader = remember(frame.preset) { runCatching { RuntimeShader(frame.preset.source) }.getOrNull() }
    if (shader == null) {
        FallbackAtmosphereCanvas(frame)
        return
    }

    val modifier = Modifier.fillMaxSize().graphicsLayer()
    val baseBg = frame.baseBg
    val tint = frame.tint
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
        val (sw, sh) = frame.resolution(w, h)
        node.setPosition(0, 0, sw, sh)
        shader.setFloatUniform("uResolution", sw.toFloat(), sh.toFloat())
        shader.setFloatUniform("uBaseBg", baseBg.red, baseBg.green, baseBg.blue)
        shader.setFloatUniform("uTint", tint.red, tint.green, tint.blue)
        shader.setFloatUniform("uStrength", frame.strength)
        shader.setFloatUniform("uIsDark", if (frame.isDark) 1f else 0f)
        onDrawBehind {
            if (w < 1f || h < 1f) return@onDrawBehind
            val native = drawContext.canvas.nativeCanvas
            shader.setFloatUniform("uTime", frame.time())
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
        return artworkAtmosphereTint(bmp.width, bmp.height, fallback, isDark, bmp::getPixel)
    } finally {
        bmp.recycle()
    }
}
