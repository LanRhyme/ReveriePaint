// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import kotlin.concurrent.Volatile

@Composable
fun PaintingLayerFlashSwitch(enabled: Boolean, update: (Boolean) -> Unit) {
    StudioSwitchItem(
        stringResource(Res.string.settings_layer_flash), enabled,
        subtitle = stringResource(Res.string.settings_layer_flash_sub), onCheckedChange = update,
    )
}

/** Shared by the Android overlay and the desktop canvas. Only the layer's alpha supplies the shape. */
class PaintingLayerFlash internal constructor(private val alpha: State<Float>, private val tint: ColorFilter) {
    val visible get() = alpha.value > 0f

    fun draw(scope: DrawScope, image: ImageBitmap, offset: IntOffset, size: IntSize) {
        if (!visible) return
        scope.drawImage(
            image, dstOffset = offset, dstSize = size, alpha = alpha.value, colorFilter = tint,
            filterQuality = FilterQuality.Low,
        )
    }
}

@Composable
fun rememberPaintingLayerFlash(
    trigger: Any?,
    accent: Color,
    active: () -> Boolean,
    clear: () -> Unit,
): PaintingLayerFlash {
    val pulse = remember { Animatable(0f) }
    val motion = RevoTheme.motion
    LaunchedEffect(trigger, motion == RevoMotion.Off) {
        if (!active() || motion == RevoMotion.Off) {
            pulse.snapTo(0f)
            if (motion == RevoMotion.Off && active()) clear()
            return@LaunchedEffect
        }
        pulse.snapTo(.9f)
        delay(80)
        pulse.animateTo(0f, motion.effects(120))
        clear()
    }
    return remember(accent) { PaintingLayerFlash(pulse.asState(), ColorFilter.tint(accent, BlendMode.SrcIn)) }
}

/** Only the request's cancellation flag crosses to the worker. The UI owns all other state. */
class StudioLayerFlash {
    class Request internal constructor() {
        @Volatile var cancelled = false
            internal set
    }

    private var current: Request? = null
    private var preference by mutableStateOf(false)
    var enabled: Boolean
        get() = preference
        set(value) {
            preference = value
            if (!value) cancel()
        }

    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    fun begin(selecting: Boolean, speed: UiAnimationSpeed): Request? {
        cancel()
        if (!selecting || !enabled || speed == UiAnimationSpeed.OFF) return null
        return Request().also { current = it }
    }

    fun publish(request: Request, mask: ImageBitmap) {
        if (current === request) image = mask
    }

    fun cancel() {
        val request = current ?: return
        request.cancelled = true
        current = null
        image = null
    }
}

fun StudioDocument.canFlashLayer(previousId: Long?): Boolean {
    val layer = current ?: return false
    if (previousId == null || previousId == layer.id || !layer.supportsPaint || !layer.visible ||
        layer.opacity <= 0 || width !in 1..4096 || height !in 1..4096
    ) return false
    return ancestors(active).all { layers[it].visible && layers[it].opacity > 0 }
}

@Composable
internal fun rememberStudioLayerFlash(state: StudioState, accent: Color): PaintingLayerFlash? {
    val flash = state.layerFlash
    val mask = flash.image ?: return null
    if (state.appearance.speed == UiAnimationSpeed.OFF) {
        SideEffect { if (flash.image === mask) flash.cancel() }
        return null
    }
    return rememberPaintingLayerFlash(mask, accent, { flash.image === mask }) {
        if (flash.image === mask) flash.cancel()
    }
}
