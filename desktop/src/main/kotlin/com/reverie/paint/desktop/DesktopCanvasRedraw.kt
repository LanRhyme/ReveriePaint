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

/** A single trailing presentation on the EDT. Never synthesize pointer events or interrupt captured strokes. */
internal class CanvasRedraw(redraw: (Component) -> Unit) : MouseAdapter(), AutoCloseable {
    private var target: Component? = null
    // A retry in the first 80 ms can race a slow software frame under load.
    private val pending = Timer(180) { target?.let(redraw) }.apply { isRepeats = false }

    fun attach(surface: Component) {
        check(target == null)
        target = surface
        surface.addMouseListener(this)
    }

    fun request() {
        if (target != null) pending.restart()
    }

    override fun mouseExited(event: MouseEvent) = request()

    override fun mouseEntered(event: MouseEvent) = pending.stop()

    override fun close() {
        pending.stop()
        target?.removeMouseListener(this)
        target = null
    }
}
