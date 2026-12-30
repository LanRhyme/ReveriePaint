// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.scene.ComposeScenePointer
import com.reverie.paint.desktop.core.ReverieCoreBridge
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.abs

internal class DesktopTouchDevice(val read: (IntArray) -> Int, val close: () -> Unit) {
    companion object {
        fun attach(window: ComposeWindow): DesktopTouchDevice? {
            if (!window.isShowing || !window.isFocused) return null
            val handle = try {
                window.pointerSurfaceHandle()
            } catch (_: IllegalStateException) {
                return null
            }
            if (handle == 0L) return null
            val token = ReverieCoreBridge.openTouch(handle)
            if (token == 0L) return null
            return DesktopTouchDevice(
                { ReverieCoreBridge.readTouch(token, it) }, { ReverieCoreBridge.closeTouch(token) },
            )
        }
    }
}

// ComposeWindow converts every AWT pointer into a mouse. The scene is the dispatch
// boundary that still accepts a whole set of fingers and hit-tests popups and controls.
@Composable
internal fun DesktopTouchInput(
    window: ComposeWindow,
    open: (ComposeWindow) -> DesktopTouchDevice? = { DesktopTouchDevice.attach(it) },
) {
    val scene = WindowScene.local()?.current ?: return
    DisposableEffect(window, scene) {
        var connection: DesktopTouchConnection? = null
        fun disconnect() {
            connection?.close()
            connection = null
        }
        fun connect() {
            if (connection == null && window.isShowing && window.isFocused) {
                connection = open(window)?.let { DesktopTouchConnection(window, scene, it) }
            }
        }
        // Rapid focus changes can be coalesced into a single Compose frame. Never
        // miss the loss between two focused frames or keep a captured finger alive.
        val focus = object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent) = connect()
            override fun windowLostFocus(event: WindowEvent) = disconnect()
        }
        window.addWindowFocusListener(focus)
        connect()
        onDispose {
            window.removeWindowFocusListener(focus)
            disconnect()
        }
    }
}

private class DesktopTouchConnection(
    private val window: ComposeWindow,
    private val scene: ComposeScene,
    private val device: DesktopTouchDevice,
) {
    private var closed = false
    private val buffer = IntArray(64 * 5)
    private val contacts = DesktopContacts(
        { type, points, time -> scene.sendPointerEvent(type, points, timeMillis = time) },
        scene::cancelPointerInput,
    )
    private var primaryHeld = false
    private var draining = false
    private val mouse = TouchMouseFilter()
    private val queue = TouchEventQueue(::filterMouse)
    private val timer = Timer(8) { poll() }.apply { start() }

    private fun filterMouse(event: MouseEvent): Boolean {
        val component = event.component ?: return false
        if (component !== window && SwingUtilities.getWindowAncestor(component) !== window) return false
        if (closed || !window.isShowing || !window.isFocused) return false
        // Drain first: a promoted mouse press may reach the EDT before the 8 ms timer.
        val press = event.id == MouseEvent.MOUSE_PRESSED && event.button == MouseEvent.BUTTON1
        val release = event.id == MouseEvent.MOUSE_RELEASED && event.button == MouseEvent.BUTTON1
        if (press || release && primaryHeld) poll()
        if (closed) return false
        if (mouse.tracking) {
            var x = 0
            var y = 0
            if (press) {
                val origin = window.contentPane.locationOnScreen
                val scale = window.graphicsConfiguration.defaultTransform
                x = ((event.xOnScreen - origin.x) * scale.scaleX).toInt()
                y = ((event.yOnScreen - origin.y) * scale.scaleY).toInt()
            }
            if (mouse.filter(event.id, event.button, event.`when`, x, y)) return true
        }
        // AWT carries pen input as a primary mouse stroke. Cancel a pending finger
        // gesture before the first pen dab and drain palm contacts until the pen lifts.
        if (press) {
            primaryHeld = true
            contacts.cancel()
        } else if (release) primaryHeld = false
        return false
    }

    private fun poll() {
        if (closed || draining) return
        if (!window.isShowing || !window.isFocused) return close()
        draining = true
        try {
            val count = device.read(buffer)
            if (count !in 0..64) return close()
            if (primaryHeld) return
            for (i in 0 until count) {
                if (closed || primaryHeld) break
                val j = i * 5
                val kind = buffer[j + 4]
                if (kind == 1 && contacts.empty) mouse.down(buffer[j + 1], buffer[j + 2], System.currentTimeMillis())
                contacts.accept(buffer[j], buffer[j + 1], buffer[j + 2], buffer[j + 3], kind)
            }
        } finally {
            draining = false
        }
    }

    fun close() {
        if (closed) return
        closed = true
        timer.stop()
        queue.detach()
        device.close()
        contacts.cancel()
    }
}

internal class DesktopContacts(
    private val dispatch: (PointerEventType, List<ComposeScenePointer>, Long) -> Unit,
    private val onCancel: () -> Unit,
) {
    private val points = ArrayList<ComposeScenePointer>(10)
    val empty get() = points.isEmpty()
    private var lastTick = 0
    private var time = 0L

    fun cancel() {
        if (points.isEmpty()) return
        points.clear()
        onCancel()
    }

    fun accept(id: Int, x: Int, y: Int, tick: Int, kind: Int) {
        // Keep the mouse id (zero) distinct even when a device reports touch id zero.
        val pointer = PointerId((id.toLong() and 0xffffffffL) + 1)
        val index = points.indexOfFirst { it.id == pointer }
        val type = when (kind) {
            1 -> {
                if (index >= 0 || points.size >= 32) return cancel()
                PointerEventType.Press
            }
            2 -> if (index >= 0) PointerEventType.Move else return
            3 -> if (index >= 0) PointerEventType.Release else return
            else -> return cancel()
        }
        val point = ComposeScenePointer(pointer, Offset(x.toFloat(), y.toFloat()), kind != 3, PointerType.Touch)
        if (index < 0) points.add(point) else points[index] = point
        // Preserve OS intervals even when events arrive in a single frame or the DWORD clock wraps.
        if (time == 0L) {
            time = System.currentTimeMillis()
            lastTick = tick
        } else {
            val elapsed = tick - lastTick
            if (elapsed > 0) {
                time += elapsed
                lastTick = tick
            }
        }
        dispatch(type, points, time)
        if (kind == 3 && index in points.indices) points.removeAt(index)
    }
}

/** Only installed in the app's AWT context while this window has a native touch source.
 * Consuming an AWT mouse listener event is insufficient: Compose still sees the event.
 */
private class TouchEventQueue(private var filter: ((MouseEvent) -> Boolean)?) : EventQueue() {
    init {
        Toolkit.getDefaultToolkit().systemEventQueue.push(this)
    }

    override fun dispatchEvent(event: AWTEvent) {
        if (event is MouseEvent && filter?.invoke(event) == true) return
        super.dispatchEvent(event)
    }

    fun detach() {
        filter = null
        // A nested modal loop can install its own queue. Never remove someone else's queue.
        if (Toolkit.getDefaultToolkit().systemEventQueue === this) pop()
    }
}

/** Ignore only a primary mouse sequence whose press matched the first touch. */
internal class TouchMouseFilter {
    private var x = 0
    private var y = 0
    private var time = 0L
    private var duplicate = false
    private var click = false
    val tracking get() = time != 0L || duplicate || click

    fun down(x: Int, y: Int, time: Long) {
        this.x = x
        this.y = y
        this.time = time
    }

    fun filter(event: Int, button: Int, whenMillis: Long, x: Int, y: Int): Boolean {
        if (event == MouseEvent.MOUSE_DRAGGED) return duplicate
        if (button != MouseEvent.BUTTON1) return false
        when (event) {
            MouseEvent.MOUSE_PRESSED -> {
                click = false
                duplicate = time != 0L && whenMillis - time in -64L..64L &&
                    abs(this.x.toLong() - x) < 4 && abs(this.y.toLong() - y) < 4
                time = 0L
                return duplicate
            }
            MouseEvent.MOUSE_RELEASED -> {
                click = duplicate
                duplicate = false
                return click
            }
            MouseEvent.MOUSE_CLICKED -> {
                val result = click
                click = false
                return result
            }
        }
        return false
    }
}
