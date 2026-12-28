// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import java.awt.Component
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Timer
import org.jetbrains.skiko.GraphicsApi

// The Windows software surface can still show the preceding frame after an exit or
// shortcut. In particular there may be no further mouse events to refresh the surface.
@OptIn(ExperimentalComposeUiApi::class)
internal fun desktopCanvasRedraw(): CanvasRedraw? {
    if (!System.getProperty("os.name").startsWith("Windows")) return null
    return CanvasRedraw { surface ->
        val window = surface as ComposeWindow
        if (window.isShowing && window.renderApi.isSoftware()) window.renderImmediately()
    }
}

internal fun GraphicsApi.isSoftware() = this == GraphicsApi.SOFTWARE_FAST || this == GraphicsApi.SOFTWARE_COMPAT

/** Coalesce presentations on the EDT without synthesizing pointer events or interrupting captured strokes. */
internal class CanvasRedraw(redraw: (Component) -> Unit) : MouseAdapter(), AutoCloseable {
    private var target: Component? = null
    // A retry in the first 80 ms can race a slow software frame under load.
    private var remaining = 0
    // In a cold floating workspace the first palette can take over 360 ms to compose.
    private val pending = Timer(360) { event ->
        if (--remaining <= 0) (event.source as Timer).stop()
        target?.let(redraw)
    }.apply { initialDelay = 180 }

    fun attach(surface: Component) {
        check(target == null)
        target = surface
        surface.addMouseListener(this)
    }

    fun shortcutHandled() {
        if (target == null) return
        // The first presentation can still be composing the temporary palette on a cold start.
        // Let one more tick present it. Key repeat must not keep delaying the first tick.
        remaining = 2
        pending.start()
    }

    override fun mouseExited(event: MouseEvent) {
        if (target == null) return
        remaining = maxOf(remaining, 1)
        pending.restart()
    }

    override fun mouseEntered(event: MouseEvent) = cancel()

    private fun cancel() {
        pending.stop()
        remaining = 0
    }

    override fun close() {
        cancel()
        target?.removeMouseListener(this)
        target = null
    }
}
