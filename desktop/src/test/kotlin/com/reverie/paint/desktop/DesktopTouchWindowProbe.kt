// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.*
import java.awt.EventQueue
import java.awt.Point
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import kotlin.math.abs
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoTheme

/** Run only on an isolated display without a physical touchscreen, once at each AWT scale. */
@OptIn(ExperimentalComposeUiApi::class)
object DesktopTouchWindowProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.toList() in listOf(listOf("--isolated-display"), listOf("--isolated-display", "--duplicate")))
        Probe().run(duplicate = "--duplicate" in args)
        println("TOUCH WINDOW OK")
    }

    private class Probe : CanvasInput {
        private lateinit var window: ComposeWindow
        private val state = StudioState().apply {
            document = StudioDocument(440, 300, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, true, false, true)
            sampling.longPressEnabled = false
            sampling.doubleTapAction = CanvasDoubleTap.None
            quickShapeOptions = QuickShapeOptions(enabled = false)
        }
        private val painting = mutableStateOf(false)
        private var canvasReady = false
        private var size = IntSize.Zero
        private var clicks = 0
        private var opened = 0
        private var closed = 0
        private val epoch = System.currentTimeMillis()
        private var tick = 0
        private val queue = ArrayDeque<IntArray>()
        private var mouseTarget: MouseEvent? = null
        private var duplicatePending = false
        private var duplicateDelivered = false
        private val types = mutableListOf<PointerType>()
        private val commands = mutableListOf<Command>()
        private val starts = mutableListOf<Offset>()
        private val moves = mutableListOf<Offset>()
        private var committed = 0
        private var lastTolerance = 0
        private var canceled = 0
        private var active = false

        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            check(!active && tool == state.tool)
            active = true
            starts += Offset(x, y)
            if (duplicatePending) {
                duplicatePending = false
                postMousePair(System.currentTimeMillis())
            }
        }

        // Reuse the receiving component from an actual AWT button press. Enqueue the
        // compatibility pair from inside DOWN so it cannot precede the native touch.
        private fun postMousePair(time: Long) {
            val last = checkNotNull(mouseTarget)
            val target = checkNotNull(last.component)
            val events = window.toolkit.systemEventQueue
            for (pressed in listOf(true, false)) {
                val id = if (pressed) MouseEvent.MOUSE_PRESSED else MouseEvent.MOUSE_RELEASED
                val modifiers = if (pressed) InputEvent.BUTTON1_DOWN_MASK else 0
                val stamp = time + if (pressed) 1L else 8L
                events.postEvent(
                    MouseEvent(
                        target, id, stamp, modifiers, last.x, last.y, last.xOnScreen, last.yOnScreen,
                        1, false, MouseEvent.BUTTON1,
                    ),
                )
            }
            EventQueue.invokeLater { duplicateDelivered = true }
        }

        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) {
            check(active)
            moves += Offset(x, y)
        }

        override fun up() {
            check(active)
            active = false
            lastTolerance = tolerance()
            committed++
        }

        override fun cancel() {
            if (active) canceled++
            active = false
        }

        private fun open(target: ComposeWindow): DesktopTouchDevice {
            check(target === window && opened == closed)
            opened++
            return DesktopTouchDevice({ buffer ->
                check(EventQueue.isDispatchThread())
                val count = minOf(queue.size, buffer.size / 5)
                repeat(count) { queue.removeFirst().copyInto(buffer, it * 5) }
                count
            }, { closed++ })
        }

        private fun create() {
            window = ComposeWindow()
            window.isUndecorated = true
            window.setBounds(40, 40, 440, 300)
            window.setContent {
                DesktopTouchInput(window, this@Probe::open)
                RevoTheme {
                    Box(
                        Modifier.fillMaxSize().onGloballyPositioned { this@Probe.size = it.size }.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    for (change in event.changes) {
                                        if (!change.pressed || change.previousPressed) continue
                                        types += change.type
                                        if (change.type == PointerType.Mouse) {
                                            mouseTarget = event.nativeEvent as? MouseEvent
                                        }
                                    }
                                }
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (painting.value) {
                            StudioCanvas(
                                this@Probe.state, this@Probe, {}, Modifier.fillMaxSize().onGloballyPositioned {
                                    canvasReady = true
                                }, onCommand = { commands += it },
                            )
                        } else {
                            Button(
                                onClick = { clicks++; painting.value = true },
                                modifier = Modifier.onGloballyPositioned { canvasReady = false },
                            ) { Text("Open canvas") }
                        }
                    }
                }
            }
            window.isVisible = true
            window.requestFocus()
        }

        private fun report() = "size=$size clicks=$clicks opens=$opened closes=$closed types=$types " +
            "starts=$starts moves=$moves committed=$committed canceled=$canceled commands=$commands"

        private fun await(label: String, done: () -> Boolean) {
            val end = System.nanoTime() + 8_000_000_000L
            do {
                var ready = false
                EventQueue.invokeAndWait { ready = done() }
                if (ready) return
                Thread.sleep(16)
            } while (System.nanoTime() < end)
            EventQueue.invokeAndWait { println(report()) }
            error("Timed out waiting for $label")
        }

        private fun packet(kind: Int, id: Int = 0, dx: Int = 0): IntArray {
            val x = size.width / 2 + (dx * window.graphicsConfiguration.defaultTransform.scaleX).roundToInt()
            tick = maxOf(tick + 1, (System.currentTimeMillis() - epoch).toInt())
            return intArrayOf(id, x, size.height / 2, tick, kind)
        }

        private fun send(batch: () -> List<IntArray>) {
            EventQueue.invokeAndWait {
                check(window.isShowing && window.isFocused && opened == closed + 1)
                queue.addAll(batch())
            }
            await("touch batch") { queue.isEmpty() }
        }

        private fun center(point: Offset) = abs(point.x - 220f) < 2f && abs(point.y - 150f) < 2f

        private fun tolerance() = if (state.tool == StudioTool.Fill) {
            state.sampling.fill.tolerance
        } else {
            state.selectionOptions.tolerance
        }

        private fun checkToleranceRelease() {
            for (tool in listOf(StudioTool.Fill, StudioTool.MagicWand, StudioTool.SelectSimilar)) {
                var before = 0
                var initial = 0
                send {
                    state.tool = tool
                    before = committed
                    initial = tolerance()
                    moves.clear()
                    listOf(packet(1), packet(2, dx = 11))
                }
                EventQueue.invokeAndWait { check(active && moves.isEmpty()) { report() } }
                send { listOf(packet(2, dx = 12), packet(2, dx = 37)) }
                EventQueue.invokeAndWait {
                    check(moves.size == 2 && tolerance() == initial + 10) { report() }
                }
                // The last packet has a different position but no intervening MOVE.
                send { listOf(packet(3, dx = -13)) }
                EventQueue.invokeAndWait {
                    println("$tool initial=$initial preview=${initial + 10} committed=$lastTolerance moves=${moves.size}")
                    check(!active && committed == before + 1 && moves.size == 2 && lastTolerance == initial + 10) {
                        report()
                    }
                }
            }
        }

        private fun canvasCentered(): Boolean {
            if (!canvasReady) return false
            val point = FloatArray(2)
            state.viewport.screenToDoc(size.width / 2f, size.height / 2f, point)
            return center(Offset(point[0], point[1]))
        }

        fun run(duplicate: Boolean) {
            val robot = Robot()
            EventQueue.invokeAndWait { create() }
            try {
                await("focused window") { window.isFocused && size.width > 0 && opened > closed }
                EventQueue.invokeAndWait {
                    val scale = window.graphicsConfiguration.defaultTransform
                    check(size == IntSize((440 * scale.scaleX).roundToInt(), (300 * scale.scaleY).roundToInt()))
                    check(window.windowHandle != 0L)
                    val hardware = DesktopTouchDevice.attach(window)
                    hardware?.close?.invoke()
                    println("scale ${scale.scaleX} x ${scale.scaleY}, size=$size, native provider=${hardware != null}")
                    check(hardware == null) { "Expected an isolated display without a touchscreen" }
                }

                send { listOf(packet(1), packet(3)) }
                await("button to canvas") { clicks == 1 && canvasCentered() }
                send { listOf(packet(1), packet(2, dx = 40), packet(3, dx = 40)) }
                EventQueue.invokeAndWait {
                    check(center(starts.single()) && committed == 1 && canceled == 0) { report() }
                    val expected = 40 * window.graphicsConfiguration.defaultTransform.scaleX / state.viewport.scale
                    check(abs(moves.single().x - starts.first().x - expected) < 2) { report() }
                    check(types == listOf(PointerType.Touch, PointerType.Touch)) { report() }
                }

                // A real AWT click at the same surface point remains a distinct, single mouse stroke.
                lateinit var point: Point
                EventQueue.invokeAndWait { point = window.contentPane.locationOnScreen }
                robot.mouseMove(point.x + 220, point.y + 150)
                robot.delay(200)
                EventQueue.invokeAndWait { check(window.isFocused) }
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
                robot.delay(50)
                robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                await("real mouse click") { committed >= 2 }
                EventQueue.invokeAndWait {
                    check(committed == 2 && starts.size == 2 && center(starts.last())) { report() }
                    check(types.size == 3 && types.last() == PointerType.Mouse) { report() }
                }
                robot.delay(160)

                send { listOf(packet(1), packet(1, 7, 48), packet(3, 7, 48), packet(3)) }
                EventQueue.invokeAndWait {
                    check(commands == listOf(Command.Undo) && committed == 2 && canceled == 1) { report() }
                }
                send { listOf(packet(1), packet(2, dx = 15)) }
                send { listOf(packet(4)) }
                EventQueue.invokeAndWait { check(!active && canceled == 2 && committed == 2) { report() } }
                send { listOf(packet(1), packet(3)) }
                EventQueue.invokeAndWait {
                    check(committed == 3 && starts.size == 5 && center(starts.last())) { report() }
                    painting.value = false
                }
                await("canvas to button") { !canvasReady }
                send { listOf(packet(1), packet(3)) }
                await("second button click") { clicks == 2 && canvasCentered() }
                EventQueue.invokeAndWait {
                    check(types.size == 8 && types.count { it == PointerType.Mouse } == 1) { report() }
                    check(!active && committed == 3 && canceled == 2 && commands == listOf(Command.Undo)) { report() }
                    println(report())
                }
                if (!duplicate) checkToleranceRelease()
                if (duplicate) {
                    send {
                        duplicatePending = true
                        listOf(packet(1))
                    }
                    await("compatibility mouse pair") { duplicateDelivered }
                    EventQueue.invokeAndWait { check(active && committed == 3) { report() } }
                    send { listOf(packet(3)) }
                    EventQueue.invokeAndWait {
                        println("Compatibility pair: ${report()}")
                        check(types.size == 9 && types.last() == PointerType.Touch)
                        check(!active && committed == 4 && canceled == 2 && starts.size == 6)
                    }
                    // The pen/mouse arrives at a different position while one finger
                    // is still down. Neither that finger nor a palm can finish a stroke.
                    send { listOf(packet(1, dx = 80)) }
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
                    try {
                        await("mouse takeover") { active && types.last() == PointerType.Mouse }
                        send { listOf(packet(1, 9, 30), packet(3, 9, 30), packet(3, dx = 80)) }
                    } finally {
                        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                    }
                    await("mouse release") { !active }
                    EventQueue.invokeAndWait {
                        check(committed == 5 && canceled == 3 && types.size == 11) { report() }
                    }
                    send { listOf(packet(1)) }
                    lateinit var other: java.awt.Frame
                    EventQueue.invokeAndWait {
                        other = java.awt.Frame().apply {
                            setBounds(505, 95, 160, 110)
                            isVisible = true
                            requestFocus()
                        }
                    }
                    try {
                        await("focus cancellation") { !active && opened == closed }
                    } finally {
                        EventQueue.invokeAndWait {
                            other.dispose()
                            window.toFront()
                            window.requestFocus()
                        }
                    }
                    await("focus restored") { window.isFocused && opened == closed + 1 }
                    send { listOf(packet(1), packet(3)) }
                    EventQueue.invokeAndWait {
                        println("Focus restored: ${report()}")
                        check(!active && committed == 6 && canceled == 4 && opened >= 2)
                    }
                    val count = starts.size
                    EventQueue.invokeAndWait { state.penOnlyMode = true }
                    send { listOf(packet(1), packet(2, dx = 40), packet(3, dx = 40)) }
                    EventQueue.invokeAndWait {
                        val pan = state.viewport.view.panX
                        check(starts.size == count && abs(pan - 40 * window.graphicsConfiguration.defaultTransform.scaleX) < 2) {
                            "pen-only pan=$pan " + report()
                        }
                        state.penModeSingleFingerPanEnabled = false
                    }
                    send { listOf(packet(1), packet(2, dx = -40), packet(3, dx = -40)) }
                    EventQueue.invokeAndWait {
                        val pan = state.viewport.view.panX
                        check(starts.size == count && abs(pan - 40 * window.graphicsConfiguration.defaultTransform.scaleX) < 2)
                        println("Pen only: pan=$pan enabled then disabled, starts=$count")
                        state.penOnlyMode = false
                    }
                    // Disposing the window mid-contact must not synthesize a final tap.
                    send { listOf(packet(1)) }
                }
            } finally {
                EventQueue.invokeAndWait { window.dispose() }
            }
            await("touch source disposal") { opened == closed }
            if (duplicate) EventQueue.invokeAndWait {
                println("Disposed: ${report()}")
                check(!active && committed == 6 && canceled == 5)
            }
        }
    }
}
