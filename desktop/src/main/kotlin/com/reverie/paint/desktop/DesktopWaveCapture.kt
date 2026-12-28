// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Only record a frame when leaving a page. A hidden window must never stall document navigation. */
internal class DesktopWaveCapture {
    var attached = false
    var request by mutableStateOf<CompletableDeferred<ImageBitmap?>?>(null)
        private set

    suspend fun take(): ImageBitmap? {
        if (!attached || request != null) return null
        val result = CompletableDeferred<ImageBitmap?>()
        request = result
        return try {
            withTimeoutOrNull(350L) { result.await() }
        } finally {
            request = null
            result.cancel()
        }
    }
}

@Composable
internal fun DesktopWaveStage(capture: DesktopWaveCapture, content: @Composable () -> Unit) {
    DisposableEffect(capture) {
        capture.attached = true
        onDispose {
            capture.attached = false
            capture.request?.complete(null)
        }
    }
    val pending = capture.request
    val modifier = if (pending == null) Modifier else key(pending) {
        val layer = rememberGraphicsLayer()
        val recorded = remember { CompletableDeferred<Boolean>() }
        LaunchedEffect(pending) {
            val bitmap = try {
                if (recorded.await()) layer.toImageBitmap() else null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: RuntimeException) {
                null
            }
            pending.complete(bitmap)
        }
        Modifier.drawWithContent {
            // At most one 4K RGBA frame. Larger windows still get the live wave highlights.
            if (size.isEmpty() || size.width * size.height > 4096f * 2160f) {
                drawContent()
                recorded.complete(false)
            } else {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
                recorded.complete(true)
            }
        }
    }
    Box(Modifier.fillMaxSize().then(modifier)) { content() }
}
