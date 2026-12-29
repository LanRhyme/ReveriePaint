// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioFilterPrecisionSceneTest {
    @Test fun levelsGammaKeepsHundredthsBetweenTheOldFiftiethSteps() {
        gamma(
            LayerAdjustment.Levels, Res.string.filter_param_level_black,
            listOf(Key.Zero, Key.Period, Key.One, Key.One), listOf(0, 255, 1100),
        )
    }

    @Test fun exposureGammaKeepsFourDecimalsThroughPreviewAndApplyOrDiscard() {
        for (apply in listOf(false, true)) {
            gamma(
                LayerAdjustment.Exposure, Res.string.filter_param_exposure,
                listOf(Key.One, Key.Period, Key.Two, Key.Three, Key.Four, Key.Five), listOf(0, 12345), apply,
            )
        }
    }

    private fun gamma(
        filter: LayerAdjustment, firstField: StringResource, digits: List<Key>, values: List<Int>,
        apply: Boolean = true,
    ) {
        val state = StudioState()
        val initial = PixelFilterPlan(filter.encode())
        val expected = PixelFilterPlan(filter.encode(values))
        val previews = mutableListOf<PixelFilterPreview>()
        val commits = mutableListOf<PixelFilterPlan>()
        var dismissals = 0
        val scene = ImageComposeScene(800, 600, coroutineContext = Dispatchers.Unconfined) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioFilterEditor(state, initial, previews::add, commits::add, { dismissals++ })
            }
        }
        var time = 0L
        fun render() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                scene.render(time).close()
            }
        }
        fun label(id: StringResource) = runBlocking { getString(id) }
        fun click(name: String, matches: (String) -> Boolean = { it == name }) {
            fun find(node: SemanticsNode): SemanticsNode? {
                val config = node.config
                val match = config.getOrNull(SemanticsProperties.Text)?.any { matches(it.text) } == true ||
                    config.getOrNull(SemanticsProperties.ContentDescription)?.any(matches) == true
                if (match) {
                    generateSequence(node) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }
                        ?.let { return it }
                }
                return node.children.firstNotNullOfOrNull(::find)
            }
            val node = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, name)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true, name)
            render()
        }
        fun type(keys: List<Key>) {
            for (key in keys) {
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                render()
            }
        }
        fun awaitCanvas() {
            repeat(40) {
                render()
                if (!state.editingText && scene.semanticsOwners.size == 1) return
            }
            fail("Numeric input still open")
        }
        // Editing the number in another row must not redirect subsequent canvas drags.
        fun dragAndRestoreFirstParameter(gamma: List<Int>) {
            awaitCanvas()
            fun drag(start: Float, end: Float) {
                for ((event, x) in listOf(
                    PointerEventType.Press to start, PointerEventType.Move to end, PointerEventType.Release to end,
                )) {
                    scene.sendPointerEvent(
                        event, Offset(x, 240f), type = PointerType.Mouse, timeMillis = time / 1_000_000L,
                        buttons = PointerButtons(isPrimaryPressed = event != PointerEventType.Release),
                        button = if (event == PointerEventType.Move) null else PointerButton.Primary,
                    )
                    render()
                }
            }
            drag(300f, 460f)
            // One fifth of the canvas moves black by 51 levels or exposure by 1.2 EV.
            val changed = filter.change(gamma, 0, if (filter == LayerAdjustment.Levels) 51 else 12)
            assertEquals(PixelFilterPlan(filter.encode(changed)), previews.last().filter)
            drag(460f, 300f)
            assertEquals(PixelFilterPlan(filter.encode(gamma)), previews.last().filter)
        }
        try {
            render()
            val field = label(firstField)
            click(field) { it.startsWith("$field · ") }
            // Gamma is the only bare unit value in either dock, independently of trailing zeros.
            click("Gamma") { it.toDoubleOrNull() == 1.0 }
            type(listOf(Key.C, Key.Two, Key.Escape))
            assertEquals(0, dismissals)
            assertEquals(listOf(PixelFilterPreview(initial)), previews)

            dragAndRestoreFirstParameter(filter.defaults)
            previews.clear()
            click("Gamma") { it.toDoubleOrNull() == 1.0 }
            type(listOf(Key.C) + digits)
            assertTrue(previews.isEmpty())
            if (filter == LayerAdjustment.Levels) click(label(Res.string.confirm)) else type(listOf(Key.Enter))
            assertEquals(listOf(PixelFilterPreview(expected)), previews)
            dragAndRestoreFirstParameter(values)
            assertTrue(commits.isEmpty())
            click(label(if (apply) Res.string.common_apply else Res.string.common_discard))
            assertEquals(if (apply) listOf(expected) else emptyList(), commits)
            assertEquals(if (apply) 0 else 1, dismissals)
        } finally {
            scene.close()
        }
    }
}
