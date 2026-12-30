// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.awt.ComposeWindow
import java.awt.Component
import java.awt.Container
import java.awt.Rectangle
import javax.swing.SwingUtilities
import org.jetbrains.skiko.SkiaLayer

// Resolve on the EDT when attaching, never while sampling. On Windows Skiko exposes
// the parent as windowHandle, while the heavyweight Canvas receives WM_POINTER.
internal fun ComposeWindow.pointerSurfaceHandle(): Long {
    val owner = windowHandle
    if (owner == 0L || !System.getProperty("os.name").startsWith("Windows")) return owner
    return contentPane.windowsSurface(owner) { layer ->
        if (layer is SkiaLayer && layer.canvas.isShowing) layer.windowHandle to layer.contentHandle else null
    }
}

internal fun Container.windowsSurface(owner: Long, handles: (Component) -> Pair<Long, Long>?): Long {
    // Touch dispatch and tablet matching both use contentPane coordinates. Exclude
    // embedded surfaces and overlays whose local origin or extent would differ.
    val pane = Rectangle(0, 0, width, height)
    if (pane.isEmpty) return owner
    val matches = mutableListOf<Long>()
    fun visit(component: Component) {
        if (!component.isShowing) return
        val peer = handles(component)
        if (peer != null) {
            val (parent, child) = peer
            if (parent == owner && child != 0L &&
                SwingUtilities.convertRectangle(component.parent, component.bounds, this) == pane
            ) matches.add(child)
        } else if (component is Container) {
            component.components.forEach(::visit)
        }
    }
    return try {
        components.forEach(::visit)
        matches.singleOrNull() ?: owner
    } catch (_: IllegalStateException) {
        // The drawing surface can detach while a focus change is being delivered.
        owner
    }
}
