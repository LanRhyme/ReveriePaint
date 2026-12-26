// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.MixingCommand.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*

class StudioMixingSceneTest {
    private class Deferred : MixingDispatch {
        lateinit var commands: FloatArray
        var count = 0
        private var deliver: ((MixingFrame?) -> Unit)? = null

        override fun submit(commands: FloatArray, count: Int, publish: (MixingFrame?) -> Unit) {
            assertNull(deliver, "Only one transfer may be in flight")
            this.commands = commands
            this.count = count
            deliver = publish
        }

        fun reply(frame: MixingFrame?) {
            val callback = assertNotNull(deliver)
            deliver = null
            callback(frame)
        }
    }

    private val bitmap = ImageBitmap(384, 256)

    @Test fun commandBurstsNeverRewriteSubmittedSamplesOrLoseTheRelease() {
        val target = Deferred()
        val pad = StudioMixingState().apply { dispatch = target }
        pad.send(Paint, 100f, 100f, 0xFFADBEEF.toInt())
        val submitted = target.commands
        repeat(900) { pad.send(MixingCommand.Move, it.toFloat(), 100f) }
        pad.send(Finish, 210f, 100f)
        assertEquals(1, target.count)
        assertEquals(0xADBEEF.toFloat(), submitted[4])
        target.reply(MixingFrame(bitmap, 0, 0))
        assertNotSame(submitted, target.commands)
        assertEquals(4f, target.commands[(target.count - 1) * 6])
        target.reply(MixingFrame(bitmap, 1, 0))
        assertEquals(1, pad.flags)
        assertSame(bitmap, pad.image)
    }

    @Test fun detachFailureAndToolChangeInvalidateLatePickResults() {
        val target = Deferred()
        val pad = StudioMixingState().apply { dispatch = target }
        val red = MixingFrame(bitmap, 1, 0xCCFF0000.toInt())
        var picked: Color? = null
        pad.choose(Pick)
        pad.send(Pick, 12f, 12f) { picked = it }
        pad.dispatch = null
        target.reply(red)
        assertNull(pad.image)
        assertNull(picked)
        pad.dispatch = target
        pad.send(Pick, 12f, 12f) { picked = it }
        pad.choose(Blend)
        target.reply(red)
        assertNull(picked)
        assertEquals(Blend, pad.tool)
        pad.choose(Pick)
        pad.send(Pick, 12f, 12f) { picked = it }
        target.reply(null)
        assertNull(picked)
        pad.send(Pick, 12f, 12f) { picked = it }
        target.reply(red)
        assertEquals(Color.Red, picked)
        assertEquals(Paint, pad.tool)
    }

    private inner class Panel : AutoCloseable {
        val state = StudioState()
        val commands = mutableListOf<FloatArray>()
        var focused by mutableStateOf(true)
        private val window = object : WindowInfo {
            override val isWindowFocused get() = focused
        }
        private val labels = mutableMapOf<StringResource, String>()
        private var time = 0L
        private val scene = ImageComposeScene(330, 338) {
            for (item in listOf(
                Res.string.mixing_area, Res.string.mixing_smudge, Res.string.tool_picker, Res.string.mixing_undo,
                Res.string.mixing_normal, Res.string.mixing_clear, Res.string.mixing_radius,
            )) labels[item] = stringResource(item)
            CompositionLocalProvider(LocalWindowInfo provides window) { StudioMixing(state) }
        }

        init {
            state.mixing.dispatch = MixingDispatch { buffer, count, ready ->
                repeat(count) { commands += buffer.copyOfRange(it * 6, it * 6 + 6) }
                val picked = if (commands.last()[0] == 9f) 0xFF18AC70.toInt() else 0
                ready(MixingFrame(bitmap, if (commands.any { it[0] == 4f }) 1 else 0, picked))
            }
            render()
            commands.clear()
        }

        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun control(resource: StringResource): SemanticsNode {
            val label = labels.getValue(resource)
            fun find(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                if (config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
        }

        fun pointer(event: PointerEventType, position: Offset, secondary: Boolean = false) {
            scene.sendPointerEvent(
                event, position = position, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(
                    isPrimaryPressed = event != Release && !secondary,
                    isSecondaryPressed = event != Release && secondary,
                ),
                button = if (event == Move) null else if (secondary) PointerButton.Secondary else PointerButton.Primary,
            )
            render()
        }

        fun click(resource: StringResource) {
            val position = control(resource).boundsInRoot.center
            pointer(Press, position)
            pointer(Release, position)
        }

        override fun close() = scene.close()
    }

    @Test fun realGesturesChooseToolsAndOperateOnThePaletteOnly() = Panel().use { panel ->
        val state = panel.state
        val initial = state.color
        val document = state.document
        assertTrue(SemanticsProperties.Disabled in panel.control(Res.string.mixing_undo).config)
        panel.click(Res.string.mixing_normal)
        panel.click(Res.string.mixing_smudge)
        val center = panel.control(Res.string.mixing_area).boundsInRoot.center
        panel.pointer(Press, center)
        panel.pointer(Move, center + Offset(40f, 40f))
        panel.pointer(Release, center + Offset(50f, 40f))
        val first = panel.commands.first()
        assertEquals(2f, first[0])
        assertEquals(192f, first[1], .01f)
        assertEquals(128f, first[2], .01f)
        assertEquals(24f, first[3])
        assertEquals(0f, first[5])
        assertTrue(panel.commands.any { it[0] == 3f })
        assertEquals(4f, panel.commands.last()[0])
        panel.click(Res.string.mixing_undo)
        assertEquals(7f, panel.commands.last()[0])
        panel.click(Res.string.tool_picker)
        panel.click(Res.string.mixing_area)
        assertEquals(9f, panel.commands.last()[0])
        assertEquals(Color(0xFF18AC70), state.color)
        assertEquals(initial, state.previousColor)
        assertEquals(Paint, state.mixing.tool)
        panel.click(Res.string.mixing_clear)
        assertEquals(6f, panel.commands.last()[0])
        assertSame(document, state.document)
    }

    @Test fun losingFocusCancelsThePreviewAndRightClickSamplesWithoutPainting() = Panel().use { panel ->
        val center = panel.control(Res.string.mixing_area).boundsInRoot.center
        panel.pointer(Press, center)
        panel.pointer(Move, center + Offset(18f, 3f))
        panel.focused = false
        panel.render()
        panel.pointer(Release, center)
        assertEquals(1f, panel.commands.first()[0])
        assertEquals(5f, panel.commands.last()[0])
        assertFalse(panel.commands.any { it[0] == 4f })
        panel.commands.clear()
        panel.focused = true
        panel.render()
        panel.pointer(Press, center, secondary = true)
        panel.pointer(Release, center, secondary = true)
        assertEquals(9f, panel.commands.single()[0])
        assertEquals(Color(0xFF18AC70), panel.state.color)
    }
}
