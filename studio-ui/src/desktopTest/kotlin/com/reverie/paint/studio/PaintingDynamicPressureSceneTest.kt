// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class PaintingDynamicPressureSceneTest {
    private class Tablet : TabletPressureSource {
        var sample: Float? = null
        var clients = 0
        val reads = mutableListOf<PointerEventType>()
        override fun acquire() { clients++ }
        override fun release() { clients-- }
        override fun pressure(event: PointerEvent): Float? {
            assertEquals(1, clients)
            reads += event.type
            return sample
        }
    }

    private class Trial(val tablet: Tablet?) : AutoCloseable {
        private val scene = ImageComposeScene(820, 760) {
            CompositionLocalProvider(LocalTabletPressureSource provides tablet) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    val colors = RevoTheme.colors
                    BrushDynamicCurveDialog(
                        DynamicOptionConfig("size", enabled = true), { fail("Trial changed the curve") }, {},
                        colors.panel, colors.text, colors.subText, colors.border,
                        stringResource(Res.string.brush_sensor_pressure), BrushSensor.entries, { _, _ -> },
                    )
                }
            }
        }
        private var frame = 0L
        private val center: Offset

        init {
            repeat(6) { render() }
            val hint = runBlocking { getString(Res.string.brush_studio_curve_test_hint) }
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == hint } == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            // The clickable dialog merges all text into a single full-screen node.
            center = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.unmergedRootSemanticsNode) })
                .boundsInWindow.center
        }

        private fun render() {
            Snapshot.sendApplyNotifications()
            scene.render(++frame * 16_000_000L).close()
        }

        fun send(
            type: PointerEventType, x: Int, y: Int, value: Float?,
            device: PointerType = PointerType.Mouse,
        ) {
            tablet?.sample = value
            val pressed = type != PointerEventType.Release
            val position = center + Offset(x.toFloat(), y.toFloat())
            val raw = if (device == PointerType.Mouse) .25f else value ?: 0f
            val pointer = ComposeScenePointer(PointerId(1), position, pressed, device, pressure = raw)
            scene.sendPointerEvent(
                type, listOf(pointer), timeMillis = frame * 16,
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                buttons = PointerButtons(isPrimaryPressed = pressed),
            )
            render()
        }

        fun inkWidth(x: Int, y: Int): Int {
            render()
            val pixels = scene.render(++frame * 16_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
            val column = center.x.toInt() + x
            val row = center.y.toInt() + y
            val paper = pixels[column, row - 11]
            return (-10..10).count { pixels[column, row + it] != paper }
        }

        override fun close() = scene.close()
    }

    @Test fun theDialogMapsRealSamplesRetainsPressureForMissingPacketsAndStartsEachStrokeFresh() {
        val tablet = Tablet()
        Trial(tablet).use {
            assertEquals(1, tablet.clients)
            it.send(PointerEventType.Press, -160, -13, .05f)
            it.send(PointerEventType.Move, -80, -13, null)
            it.send(PointerEventType.Move, 0, -13, .95f)
            it.send(PointerEventType.Move, 80, -13, .95f)
            it.send(PointerEventType.Move, 160, -13, .05f)
            it.send(PointerEventType.Release, 160, -13, null)
            assertEquals(PointerEventType.Press, tablet.reads.first())
            assertEquals(PointerEventType.Move, tablet.reads.last())
            assertTrue(it.inkWidth(-120, -13) in 2..5)
            assertTrue(it.inkWidth(40, -13) in 14..17)
            it.send(PointerEventType.Press, -80, 13, null)
            it.send(PointerEventType.Move, 80, 13, null)
            it.send(PointerEventType.Release, 80, 13, null)
            assertTrue(it.inkWidth(0, 13) in 15..17)
        }
        assertEquals(0, tablet.clients)
    }

    @Test fun withoutATabletSourceThePadPreservesPointerPressureAndItsHalfPressureFallback() {
        Trial(null).use {
            for ((y, pressure) in listOf(-13 to .125f, 13 to 0f)) {
                it.send(PointerEventType.Press, -80, y, pressure, PointerType.Stylus)
                it.send(PointerEventType.Move, 80, y, pressure, PointerType.Stylus)
                it.send(PointerEventType.Release, 80, y, null, PointerType.Stylus)
            }
            assertTrue(it.inkWidth(0, -13) in 3..5)
            assertTrue(it.inkWidth(0, 13) in 8..11)
        }
    }
}
