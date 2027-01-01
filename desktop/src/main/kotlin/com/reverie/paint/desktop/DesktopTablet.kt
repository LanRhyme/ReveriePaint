// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.pointer.PointerEvent
import com.reverie.paint.desktop.core.ReverieCoreBridge
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.TabletMotionSink
import com.reverie.paint.studio.TabletPressureSource
import com.reverie.paint.studio.home.TabletPressureStats
import com.reverie.paint.studio.home.TabletProtocol
import com.reverie.paint.studio.home.TabletSettings
import com.reverie.paint.studio.home.TabletSignal
import java.awt.AWTEvent
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.abs

@Composable
internal fun rememberDesktopTablet(
    window: ComposeWindow,
    open: ((ComposeWindow) -> DesktopTablet?)? = null,
    settings: TabletSettings? = null,
): TabletPressureSource {
    val protocol = settings?.protocol ?: TabletProtocol.Auto
    val source = remember(window, open, settings) {
        DesktopTabletSource(protocol) { selected ->
            if (open != null) open(window) else DesktopTablet.attach(window, selected, settings)
        }
    }
    SideEffect { source.select(protocol) }
    // Losing focus and returning within a Compose frame must not leave a closed context.
    DisposableEffect(window, source) {
        val focus = object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent) = source.focus(true)
            override fun windowLostFocus(event: WindowEvent) = source.focus(false)
        }
        window.addWindowFocusListener(focus)
        source.focus(window.isFocused)
        onDispose {
            window.removeWindowFocusListener(focus)
            source.focus(false)
        }
    }
    return source
}

internal val TabletProtocol.nativeCode: Int get() = when (this) {
    TabletProtocol.Auto -> 0
    TabletProtocol.WinTab -> 1
    TabletProtocol.WindowsInk -> 2
}

private const val WIN_TAB_READER = 1 // Backend::WinTab in DesktopTablet.h

/** One connection can update its diagnostics until it closes or a new protocol replaces the counters. */
internal class TabletReaderStatus(private val settings: TabletSettings, private val backends: () -> Int) {
    val stats = settings.pressureStats
    private var closed = false
    private val current get() = !closed && settings.pressureStats === stats
    private val usesWinTab = settings.supportsProtocolChoice && settings.protocol != TabletProtocol.WindowsInk
    private var drainsUntilCheck = if (usesWinTab) 1 else 0
    val winTabOnly get() = usesWinTab && current && settings.readers == WIN_TAB_READER

    private fun refresh() {
        settings.readers = backends()
        // About half a second at the existing 32 ms drain cadence. Stop when WinTab is ready.
        drainsUntilCheck = if (usesWinTab && settings.readers and WIN_TAB_READER == 0) 16 else 0
    }

    fun onDrain() {
        // In Auto, Ink can deliver pressure before WinTab finishes opening on the peer thread.
        if (drainsUntilCheck == 0 || --drainsUntilCheck > 0) return
        if (current && settings.readers and WIN_TAB_READER == 0) refresh()
    }

    fun onPackets() {
        if (!current || settings.signal != TabletSignal.Waiting) return
        refresh()
        settings.signal = TabletSignal.Unmatched
    }

    fun onMatch(value: Float) {
        if (!current) return
        stats.matched.record(value)
        if (settings.readers == 0) refresh()
        settings.signal = TabletSignal.Received
    }

    fun unavailable() {
        if (!current) return
        settings.readers = 0
        settings.signal = TabletSignal.Unavailable
    }

    fun close() {
        closed = true
    }
}

/** Only one native context is allowed. A preview may overlap the painting while a dialog fades. */
internal class DesktopTabletSource(
    initial: TabletProtocol = TabletProtocol.Auto,
    private val open: (TabletProtocol) -> DesktopTablet?,
) : TabletPressureSource {
    private var protocol = initial
    private var focused = false
    private var users = 0
    private var tablet: DesktopTablet? = null

    fun select(value: TabletProtocol) {
        if (protocol == value) return
        protocol = value
        refresh()
    }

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
        tablet = if (focused && users > 0) open(protocol) else null
    }

    override fun pressure(event: PointerEvent) = tablet?.pressure(event)
    override fun replayMotion(sink: TabletMotionSink) {
        tablet?.replayMotion(sink)
    }
    override fun matchedTilt() = tablet?.matchedTilt ?: PenTilt.Upright
    override fun matchedEraser() = tablet?.matchedEraser == true
}

internal class DesktopTablet(
    private val window: ComposeWindow,
    private val read: (FloatArray) -> Int,
    private val release: () -> Unit,
    settings: TabletSettings? = null,
    backends: () -> Int = { 0 },
    private val pressToken: Long = 0L,
) : AutoCloseable {
    companion object {
        fun attach(
            window: ComposeWindow, protocol: TabletProtocol = TabletProtocol.Auto, settings: TabletSettings? = null,
        ): DesktopTablet? {
            if (!window.isShowing || !window.isFocused) return null
            // A surface can be detached while the focus change is still being delivered.
            val handle = try {
                window.pointerSurfaceHandle()
            } catch (_: IllegalStateException) {
                return null
            }
            if (handle == 0L) return null
            val token = ReverieCoreBridge.openTablet(handle, protocol.nativeCode)
            if (token == 0L) {
                settings?.readers = 0
                settings?.signal = TabletSignal.Unavailable
                return null
            }
            settings?.readers = ReverieCoreBridge.tabletBackends(token)
            settings?.signal = TabletSignal.Waiting
            return DesktopTablet(
                window, { ReverieCoreBridge.readTablet(token, it) }, { ReverieCoreBridge.closeTablet(token) },
                settings, { ReverieCoreBridge.tabletBackends(token) },
                if (System.getProperty("os.name") == "Linux") token else 0L,
            )
        }
    }

    // X11 can suppress a drag when pressure is the only axis that changed. Request
    // a non-blocking pen snapshot before Compose dispatches this same primary press.
    private var pressed: MouseEvent? = null
    private val observe = if (pressToken == 0L) null else AWTEventListener { event ->
        if (event is MouseEvent && event.button == MouseEvent.BUTTON1) {
            if (event.id == MouseEvent.MOUSE_RELEASED) pressed = null
            val component = event.component ?: return@AWTEventListener
            if (event.id == MouseEvent.MOUSE_PRESSED && window.isFocused && window.isShowing &&
                (component === window || SwingUtilities.getWindowAncestor(component) === window)
            ) {
                pressed = event
                ReverieCoreBridge.tabletPress(pressToken, true, 0, 0)
            }
        }
    }.also { window.toolkit.addAWTEventListener(it, AWTEvent.MOUSE_EVENT_MASK) }

    private val status = settings?.let { TabletReaderStatus(it, backends) }
    private val queue = TabletSamples(System.currentTimeMillis(), status?.stats)
    val matchedTilt get() = queue.matchedTilt
    val matchedEraser get() = queue.matchedEraser
    fun replayMotion(sink: TabletMotionSink) = queue.replayMotion(sink)
    private var closed = false
    // Bound the age of queued packets even when the pen leaves the drawing area.
    private val drain = Timer(32) {
        poll(System.currentTimeMillis())
        status?.onDrain()
    }.apply { start() }

    private fun poll(now: Long) {
        if (closed) return
        if (!window.isFocused || !window.isShowing) return close()
        val count = read(queue.buffer)
        if (count < 0) {
            status?.unavailable()
            return close()
        }
        val before = status?.stats?.packets?.count ?: 0L
        queue.accept(count, now)
        if (status != null && status.stats.packets.count != before) status.onPackets()
    }

    fun pressure(event: PointerEvent): Float? {
        val mouse = event.nativeEvent as? MouseEvent ?: return null
        val component = mouse.component ?: return null
        if (closed || component !== window && SwingUtilities.getWindowAncestor(component) !== window) return null
        // AWT may deliver a window or a nested component as the source. Native coordinates
        // always start at the client surface, not at the title bar or the event receiver.
        val point = SwingUtilities.convertPoint(component, mouse.point, window.contentPane)
        val transform = window.graphicsConfiguration?.defaultTransform ?: return null
        val now = System.currentTimeMillis()
        poll(now)
        if (closed) return null
        val matched = queue.matchAwt(
            point.x, point.y, transform.scaleX, transform.scaleY, mouse.`when`, now, status,
            primaryPress = mouse.id == MouseEvent.MOUSE_PRESSED && mouse.button == MouseEvent.BUTTON1,
            dragging = mouse.id == MouseEvent.MOUSE_DRAGGED && SwingUtilities.isLeftMouseButton(mouse),
        )
        val value = if (matched == null && mouse === pressed && queue.timely(mouse.`when`, now)) {
            pressed = null
            queue.pressAxes.fill(0f)
            val pressure = ReverieCoreBridge.tabletPress(
                pressToken, false,
                (mouse.xOnScreen * transform.scaleX).toInt(), (mouse.yOnScreen * transform.scaleY).toInt(),
                queue.pressAxes,
            )
            queue.matchPress(pressure)
        } else matched
        if (value != null) status?.onMatch(value)
        return value
    }

    override fun close() {
        if (closed) return
        closed = true
        status?.close()
        observe?.let { window.toolkit.removeAWTEventListener(it) }
        pressed = null
        drain.stop()
        release()
    }
}

/** Match by surface coordinates before the canvas applies pan, rotation or zoom. EDT only. */
internal class TabletSamples(
    private var lastPoll: Long,
    private val stats: TabletPressureStats? = null,
) {
    companion object {
        const val STRIDE = 4 // x, y, pressure, age in ms. See reverie_jni_tablet.cpp.
        private const val CAPACITY = 64
        const val TILT_OFFSET = CAPACITY * STRIDE // optional degree pairs, same index as pressure
        const val ERASER_OFFSET = TILT_OFFSET + CAPACITY * 2
        const val ROTATION_OFFSET = ERASER_OFFSET + CAPACITY
        private const val AGE_MS = 64L
        private const val TAP_HISTORY_MS = 2 * AGE_MS // DesktopTabletWindows.cpp completedTap
        private const val RADIUS_PX = 4f
        private const val DRIVER_DELAY_MS = 8L
        private const val WIN_TAB_PROMOTION_MS = 16L
        private const val UNTIMED = Long.MIN_VALUE
    }

    fun timely(eventTime: Long, now: Long) = now - eventTime in 0..AGE_MS

    val buffer = FloatArray(ROTATION_OFFSET + CAPACITY)
    val pressAxes = FloatArray(3)
    var matchedTilt = PenTilt.Upright
        private set
    var matchedEraser = false
        private set
    private val points = FloatArray(CAPACITY * 3)
    private val tilt = FloatArray(CAPACITY * 3)
    private val eraser = BooleanArray(CAPACITY)
    private val received = LongArray(CAPACITY)
    private val firstEvent = LongArray(CAPACITY)
    private val lifted = LongArray(CAPACITY)
    private var lastLift = Long.MIN_VALUE
    private var openStart = -1
    private var matched = -1
    private var motionAnchor = -1
    private var replayFrom = -1
    private var awaitingLift = false
    private var head = 0
    private var size = 0

    private fun clear(expectLift: Boolean = false) {
        size = 0
        openStart = -1
        motionAnchor = -1
        awaitingLift = expectLift
    }

    fun accept(count: Int, now: Long) {
        replayFrom = -1
        val elapsed = now - lastPoll
        lastPoll = now
        if (elapsed < 0 || count !in 0..CAPACITY) {
            clear()
            lastLift = Long.MIN_VALUE
            return
        }
        // A delayed press needs its original timestamp and a later lift or confirmed WinTab drag.
        // Ordinary motion and untimed input still expire at AGE_MS.
        if (elapsed > TAP_HISTORY_MS) {
            size = 0
            openStart = -1
            motionAnchor = -1
            lastLift = Long.MIN_VALUE
        }
        for (i in 0 until count) {
            val at = i * STRIDE
            val pressure = buffer[at + 2]
            val age = buffer[at + 3]
            // Count positive packets before filtering by age and surface coordinates.
            stats?.packets?.record(pressure)
            val validPressure = pressure > 0f && pressure <= 1f
            when {
                age == -1f && elapsed <= AGE_MS && validPressure -> append(at, now, UNTIMED)
                age.isFinite() && (age == -1f || age > TAP_HISTORY_MS.toFloat()) -> clear(expectLift = validPressure)
                !age.isFinite() || age < 0f -> clear()
                pressure == 0f -> lift(now - age.toLong())
                validPressure -> {
                    // Mouse promotion can slightly precede driver delivery. Never cross a
                    // previous lift, even when two taps at the same pixel arrive together.
                    val time = now - age.toLong()
                    append(at, time, maxOf(lastLift, time - DRIVER_DELAY_MS))
                }
                else -> clear()
            }
        }
    }

    // A tap can start and end between two EDT polls. Keep its timestamped packets for
    // pre-lift events, never for a later mouse click at the same pixel.
    private fun lift(end: Long) {
        // AWT may already have consumed all the points. Record the first lift even then,
        // without letting subsequent zero-pressure hover packets move this boundary.
        if (!awaitingLift) return
        awaitingLift = false
        openStart = -1
        lastLift = end
        // The last matched point was already consumed. It still anchors the next drag,
        // so it needs the same lift boundary as the unconsumed positions below.
        if (motionAnchor >= 0 && lifted[motionAnchor] == Long.MAX_VALUE) lifted[motionAnchor] = end
        for (i in 1..size) {
            val index = (head - i + CAPACITY) % CAPACITY
            if (lifted[index] != Long.MAX_VALUE) break
            // A driver can start providing timestamps mid-contact. A prior untimed packet
            // has no provable capture order relative to this lift, so retire it entirely.
            lifted[index] = if (firstEvent[index] == UNTIMED) Long.MIN_VALUE else end
        }
    }

    private fun append(at: Int, time: Long, earliest: Long) {
        if (head == motionAnchor) motionAnchor = -1
        if (!awaitingLift) openStart = head else if (openStart == head) openStart = -1
        awaitingLift = true
        buffer.copyInto(points, head * 3, at, at + 3)
        val axes = TILT_OFFSET + at / STRIDE * 2
        tilt[head * 3] = buffer[axes]
        tilt[head * 3 + 1] = buffer[axes + 1]
        tilt[head * 3 + 2] = buffer[ROTATION_OFFSET + at / STRIDE]
        eraser[head] = buffer[ERASER_OFFSET + at / STRIDE] == 1f
        received[head] = time
        firstEvent[head] = earliest
        lifted[head] = Long.MAX_VALUE
        head = (head + 1) % CAPACITY
        if (size < CAPACITY) size++
    }

    fun matchAwt(
        x: Int, y: Int, scaleX: Double, scaleY: Double, eventTime: Long, now: Long, status: TabletReaderStatus?,
        primaryPress: Boolean = false, dragging: Boolean = false,
    ): Float? {
        val previous = motionAnchor
        val pressure = findAwt(x, y, scaleX, scaleY, eventTime, now, status, primaryPress, dragging)
        motionAnchor = if (pressure != null && (primaryPress || dragging) && status?.winTabOnly == true &&
            firstEvent[matched] != UNTIMED && abs(eventTime - received[matched]) <= WIN_TAB_PROMOTION_MS
        ) matched else -1
        if (dragging && previous >= 0 && motionAnchor >= 0) {
            replayFrom = confirmedMotion(previous, motionAnchor, now)
        }
        return pressure
    }

    private fun findAwt(
        x: Int, y: Int, scaleX: Double, scaleY: Double, eventTime: Long, now: Long, status: TabletReaderStatus?,
        primaryPress: Boolean, dragging: Boolean,
    ): Float? {
        val primary = match((x * scaleX).toFloat(), (y * scaleY).toFloat(), eventTime, now)
        // At 400% a rounded AWT point and a WinTab point can differ by (+3, +3) pixels.
        // A stalled primary press can also be promoted one system tick after PK_TIME.
        // Only recover a unique sample. Never combine spatial and temporal tolerances.
        val lag = now - eventTime
        val delayedPress = primaryPress && lag > AGE_MS
        val checkStart = primaryPress && lag > AGE_MS - DRIVER_DELAY_MS && openStart >= 0
        val checkDrag = dragging && lag > AGE_MS - DRIVER_DELAY_MS && motionAnchor >= 0
        if (primary != null || size == 0 || scaleX != scaleY || scaleX !in 1.0..5.0 ||
            (!delayedPress && !checkStart && !checkDrag && scaleX < 4.0) ||
            x < 0 || y < 0 || lag !in 0..TAP_HISTORY_MS || status?.winTabOnly != true
        ) return primary
        val scale = scaleX.toFloat()
        val delay = if (delayedPress) WIN_TAB_PROMOTION_MS else DRIVER_DELAY_MS
        var candidate = -1
        for (i in 1..size) {
            val index = (head - i + CAPACITY) % CAPACITY
            val late = delayedPress && eventTime - received[index] > DRIVER_DELAY_MS
            val start = checkStart && i > 1 && index == openStart && confirmedStart(index, eventTime, now)
            // The initial draw can itself stall the EDT. Match a buffered drag only to
            // the original event and verify continuity with the last confirmed point.
            val drag = checkDrag && eventTime >= firstEvent[index] && eventTime < lifted[index] &&
                received[index] < lifted[index] && abs(eventTime - received[index]) <= DRIVER_DELAY_MS
            val margin = if (start || drag || scaleX >= 4.0 && !late) 1f else 0f
            if (!inWinTabCell(points[index * 3], x, scale, margin) ||
                !inWinTabCell(points[index * 3 + 1], y, scale, margin)
            ) continue
            if (!start && !eligible(index, eventTime, now, delay) &&
                !(drag && confirmedMotion(motionAnchor, index, now) >= 0)
            ) continue
            if (candidate >= 0 || firstEvent[index] == UNTIMED ||
                abs(received[index] - eventTime) > delay
            ) return null
            candidate = i
        }
        return consume(candidate)
    }

    // A stalled press can be followed by a fresh drag before Compose sees the down.
    // Never substitute the drag's axes, borrow a different contact or extend the clock tolerance.
    private fun confirmedStart(index: Int, eventTime: Long, now: Long): Boolean {
        val down = received[index]
        if (firstEvent[index] == UNTIMED || eventTime < firstEvent[index] ||
            abs(down - eventTime) > DRIVER_DELAY_MS || now - down !in 0..TAP_HISTORY_MS
        ) return false
        var last = down
        var next = (index + 1) % CAPACITY
        while (next != head) {
            if (firstEvent[next] == UNTIMED || received[next] < last || eraser[next] != eraser[index]) return false
            last = received[next]
            if (last - down > DRIVER_DELAY_MS && timely(last, now)) return true
            next = (next + 1) % CAPACITY
        }
        return false
    }

    private fun inWinTabCell(pixel: Float, logical: Int, scale: Float, margin: Float): Boolean {
        // JDK 17 AwtWin32GraphicsDevice::ClipRound computes ceil(physical / scale - 0.5).
        // WinTab maps the tablet endpoints independently, up to one pixel from the system cursor.
        // Test whether any of those integer pixels lies in the half-open AWT interval.
        if (pixel < 0f || pixel % 1f != 0f) return false
        return (pixel - margin) / scale <= logical + .5 && (pixel + margin) / scale > logical - .5
    }

    private fun eligible(index: Int, eventTime: Long, now: Long, delay: Long = DRIVER_DELAY_MS): Boolean {
        val earliest = if (firstEvent[index] == UNTIMED) lastLift else firstEvent[index]
        val down = received[index]
        val up = lifted[index]
        if (eventTime < earliest || eventTime >= up || down >= up) return false
        if (timely(down, now) && timely(eventTime, now)) return true
        // A busy EDT can deliver the entire tap late. Keep the original timestamps. A mouse
        // click after the lift must not acquire the pen's pressure, side or orientation.
        return firstEvent[index] != UNTIMED && up != Long.MAX_VALUE && up - down in 1..AGE_MS &&
            now - down in 0..TAP_HISTORY_MS && abs(eventTime - down) <= delay
    }

    fun match(x: Float, y: Float, eventTime: Long, now: Long): Float? {
        matchedTilt = PenTilt.Upright
        matchedEraser = false
        replayFrom = -1
        if (now - eventTime !in 0..TAP_HISTORY_MS || !x.isFinite() || !y.isFinite()) return null
        var best = -1
        var distance = RADIUS_PX * RADIUS_PX
        var timeDelta = 0L
        for (i in 1..size) {
            val index = (head - i + CAPACITY) % CAPACITY
            if (!eligible(index, eventTime, now)) continue
            val untimed = firstEvent[index] == UNTIMED
            val dx = points[index * 3] - x
            val dy = points[index * 3 + 1] - y
            val squared = dx * dx + dy * dy
            // A fast reversal can visit the same pixel twice before AWT dispatches the first move.
            // Only break spatial ties by capture time. Untimed packets retain newest-first order.
            val delta = if (untimed) 0L else abs(received[index] - eventTime)
            if (squared < distance || (best >= 0 && squared == distance && delta < timeDelta)) {
                distance = squared
                timeDelta = delta
                best = i
                if (squared == 0f && delta == 0L) break
            }
        }
        return consume(best)
    }

    /** XIQueryDevice has already confirmed the position and source. Leave queued moves intact. */
    fun matchPress(pressure: Float): Float? {
        val valid = pressure > 0f && pressure <= 1f
        matchedTilt = if (valid) PenTilt.of(pressAxes[0], pressAxes[1]) else PenTilt.Upright
        matchedEraser = valid && pressAxes[2] == 1f
        return if (valid) pressure else null
    }

    // AWT may merge several mouse drags into one. Only replay positions between two
    // confirmed events in a single timed contact. Never guess across a reset, lift or tool flip.
    private fun confirmedMotion(start: Int, end: Int, now: Long): Int {
        val first = (start + 1) % CAPACITY
        // The anchor was delivered earlier. Bound the age of the samples that will be
        // replayed and each gap, including the first one, instead of expiring the entire span.
        if (now - received[first] !in 0..TAP_HISTORY_MS || received[end] - received[start] < 2) {
            return -1
        }
        var index = start
        while (index != end) {
            val next = (index + 1) % CAPACITY
            if (firstEvent[next] == UNTIMED || received[next] - received[index] !in 0..TAP_HISTORY_MS ||
                lifted[next] != lifted[start] || eraser[next] != eraser[start] ||
                !points[next * 3].isFinite() || !points[next * 3 + 1].isFinite()
            ) return -1
            index = next
        }
        return first
    }

    fun replayMotion(sink: TabletMotionSink) {
        var index = replayFrom
        if (index < 0) return
        replayFrom = -1
        val end = motionAnchor
        while (index != end) {
            val offset = index * 3
            val accepted = sink.sample(
                points[offset] - points[end * 3], points[offset + 1] - points[end * 3 + 1],
                received[end] - received[index], points[offset + 2], tiltAt(index),
            )
            if (accepted) stats?.matched?.record(points[offset + 2])
            index = (index + 1) % CAPACITY
        }
    }

    private fun tiltAt(index: Int) = PenTilt.of(tilt[index * 3], tilt[index * 3 + 1], tilt[index * 3 + 2])

    private fun consume(best: Int): Float? {
        if (best < 0) return null
        // A coalesced AWT move also retires every older point.
        size = best - 1
        val index = (head - best + CAPACITY) % CAPACITY
        matched = index
        matchedTilt = tiltAt(index)
        matchedEraser = eraser[index]
        return points[index * 3 + 2]
    }
}
