// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.math.roundToInt
import kotlin.test.*

class PaintingLayerCurvesSceneTest {
    private class Editor(hoistChannel: Boolean = false) : AutoCloseable {
        var channels by mutableStateOf(List(4) { identityCurve })
        var active by mutableIntStateOf(2)
        var updates = 0
        private var time = 0L
        private val scene = ImageComposeScene(430, 620, Density(1.25f)) {
            val update: (List<List<Offset>>) -> Unit = {
                channels = it
                updates++
            }
            if (hoistChannel) PaintingLayerCurves(channels, active, { active = it }, update)
            else PaintingLayerCurves(channels, update)
        }

        init { render() }

        fun render() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        private fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }

        fun text(id: StringResource, vararg args: Any): SemanticsNode? {
            val label = runBlocking { getString(id, *args) }
            return find { it.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == label } == true }
        }

        fun click(id: StringResource) {
            val node = assertNotNull(text(id))
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun drag(id: StringResource, endpoint: Boolean = false) {
            val label = runBlocking { getString(id) }
            val plot = assertNotNull(
                find { it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true },
            ).boundsInRoot
            val start = if (endpoint) plot.bottomLeft + Offset(18f, -18f) else plot.center
            val end = start - Offset(0f, plot.height / 5)
            for (event in listOf(PointerEventType.Press, PointerEventType.Move, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    event, if (event == PointerEventType.Press) start else end, timeMillis = time,
                    type = PointerType.Mouse,
                    buttons = PointerButtons(isPrimaryPressed = event != PointerEventType.Release),
                    button = if (event == PointerEventType.Move) null else PointerButton.Primary,
                )
                render()
            }
        }

        override fun close() = scene.close()
    }

    @Test
    fun dragReadDeleteAndResetPreserveTheOtherChannels() = Editor().use { ui ->
        ui.click(Res.string.curves_ch_red)
        assertEquals(0, ui.updates)
        ui.drag(Res.string.curves_ch_red)
        val red = ui.channels[1]
        val point = red[1]
        assertEquals(listOf(2, 3, 2, 2), ui.channels.map { it.size })
        assertEquals(127.5f, point.x, 1f)
        assertTrue(point.y in 160f..255f)
        assertNotNull(ui.text(Res.string.curves_in_out, point.x.roundToInt(), point.y.roundToInt()))
        ui.click(Res.string.curves_ch_blue)
        assertNull(ui.text(Res.string.curves_delete_point))
        ui.drag(Res.string.curves_ch_blue)
        ui.click(Res.string.curves_delete_point)
        assertEquals(identityCurve, ui.channels[3])
        assertEquals(red, ui.channels[1])
        ui.click(Res.string.curves_ch_red)
        ui.click(Res.string.curves_reset_channel)
        assertEquals(List(4) { identityCurve }, ui.channels)
    }

    @Test
    fun hostChannelAndEndpointSelectionSurviveRecompositionWithoutEditingOtherPoints(): Unit = Editor(true).use { ui ->
        ui.drag(Res.string.curves_ch_green, endpoint = true)
        assertEquals(2, ui.channels[2].size)
        assertEquals(0f, ui.channels[2].first().x)
        assertTrue(ui.channels[2].first().y > 0f)
        assertNull(ui.text(Res.string.curves_delete_point))
        val green = ui.channels[2]
        ui.click(Res.string.tones_rgb)
        assertEquals(0, ui.active)
        ui.drag(Res.string.tones_rgb)
        assertEquals(green, ui.channels[2])
        ui.channels = List(4) { identityCurve }
        ui.render()
        assertNull(ui.text(Res.string.curves_delete_point))
        ui.click(Res.string.curves_ch_green)
        assertEquals(2, ui.active)
        assertNotNull(ui.text(Res.string.curves_hint))
    }
}
