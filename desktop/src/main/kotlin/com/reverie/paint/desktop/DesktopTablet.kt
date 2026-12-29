// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.platform.LocalWindowInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge
import com.reverie.paint.studio.TabletPressureSource
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import javax.swing.Timer

@Composable
internal fun rememberDesktopTablet(
    window: ComposeWindow,
    open: (ComposeWindow) -> DesktopTablet? = { DesktopTablet.attach(it) },
): TabletPressureSource {
    val source = remember(window) { DesktopTabletSource { open(window) } }
    if (LocalWindowInfo.current.isWindowFocused) {
        DisposableEffect(source) {
            source.focus(true)
            onDispose { source.focus(false) }
        }
    }
    return source
}

/** Only one native context is allowed. A preview may overlap the painting while a dialog fades. */
internal class DesktopTabletSource(private val open: () -> DesktopTablet?) : TabletPressureSource {
    private var focused = false
    private var users = 0
    private var tablet: DesktopTablet? = null

    fun focus(value: Boolean) {
        if (focused == value) return
        focused = value
        refresh()
    }

    override fun acquire() {
        if (++users == 1) refresh()
    }

    override fun release() {
        check(users > 0)
        if (--users == 0) refresh()
    }

    private fun refresh() {
        tablet?.close()
        tablet = if (focused && users > 0) open() else null
    }

    override fun pressure(event: PointerEvent) = tablet?.pressure(event)
}

internal class DesktopTablet(
    private val window: ComposeWindow,
    private val read: (FloatArray) -> Int,
    private val release: () -> Unit,
) : AutoCloseable {
    companion object {
        fun attach(window: ComposeWindow): DesktopTablet? {
            if (!window.isShowing || !window.isFocused) return null
            // A surface can be detached while the focus change is still being delivered.
            val handle = try {
                window.windowHandle
            } catch (_: IllegalStateException) {
                return null
            }
            if (handle == 0L) return null
            val token = ReverieCoreBridge.openTablet(handle)
            if (token == 0L) return null
            return DesktopTablet(
                window, { ReverieCoreBridge.readTablet(token, it) }, { ReverieCoreBridge.closeTablet(token) },
            )
        }
    }

    private val queue = TabletSamples(System.currentTimeMillis())
    private var closed = false
    // Bound the age of queued packets even when the pen leaves the drawing area.
    private val drain = Timer(32) { poll(System.currentTimeMillis()) }.apply { start() }

    private fun poll(now: Long) {
        if (closed) return
        if (!window.isFocused || !window.isShowing) return close()
        val count = read(queue.buffer)
        if (count < 0) return close()
        queue.accept(count, now)
    }

    fun pressure(event: PointerEvent): Float? {
        val mouse = event.nativeEvent as? MouseEvent ?: return null
        val component = mouse.component ?: return null
        if (closed || SwingUtilities.getWindowAncestor(component) !== window) return null
        val transform = component.graphicsConfiguration?.defaultTransform ?: return null
        val now = System.currentTimeMillis()
        poll(now)
        if (closed) return null
        return queue.match(
            (mouse.x * transform.scaleX).toFloat(), (mouse.y * transform.scaleY).toFloat(), mouse.`when`, now,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        drain.stop()
        release()
    }
}

/** Match by surface coordinates before the canvas applies pan, rotation or zoom. EDT only. */
internal class TabletSamples(private var lastPoll: Long) {
    private companion object {
        const val CAPACITY = 64
        const val AGE_MS = 64L
        const val RADIUS_PX = 4f
    }

    val buffer = FloatArray(CAPACITY * 3)
    private val points = FloatArray(buffer.size)
    private val received = LongArray(CAPACITY)
    private var head = 0
    private var size = 0

    fun accept(count: Int, now: Long) {
        // The two OS queues use different epochs. On a stalled UI thread discard the
        // unbounded interval instead of treating the whole backlog as freshly received.
        val timely = now - lastPoll in 0..AGE_MS
        lastPoll = now
        if (!timely || count !in 0..CAPACITY) {
            size = 0
            return
        }
        for (i in 0 until count) {
            val pressure = buffer[i * 3 + 2]
            if (!(pressure > 0f && pressure <= 1f)) {
                size = 0
                continue
            }
            buffer.copyInto(points, head * 3, i * 3, i * 3 + 3)
            received[head] = now
            head = (head + 1) % CAPACITY
            if (size < CAPACITY) size++
        }
    }

    fun match(x: Float, y: Float, eventTime: Long, now: Long): Float? {
        if (now - eventTime !in 0..AGE_MS || !x.isFinite() || !y.isFinite()) return null
        var best = -1
        var distance = RADIUS_PX * RADIUS_PX
        for (i in 1..size) {
            val index = (head - i + CAPACITY) % CAPACITY
            if (now - received[index] !in 0..AGE_MS) break
            val dx = points[index * 3] - x
            val dy = points[index * 3 + 1] - y
            val squared = dx * dx + dy * dy
            if (squared < distance) {
                distance = squared
                best = i
                if (squared == 0f) break
            }
        }
        if (best < 0) return null
        // A coalesced AWT move also retires every older point.
        size = best - 1
        return points[((head - best + CAPACITY) % CAPACITY) * 3 + 2]
    }
}
