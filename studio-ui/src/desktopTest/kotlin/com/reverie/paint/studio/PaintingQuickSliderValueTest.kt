// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.model.QuickSliderInput
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PaintingQuickSliderValueTest {
    @Test fun nestedKeypadCancelsOnlyItsOwnDraftAndCommitsPercentExactlyOnce() {
        val commits = mutableListOf<Double>()
        val input = QuickSliderInput.percent(.01)
        val scene = ImageComposeScene(640, 480) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Popup(
                    onDismissRequest = { fail("Keypad dismissed the surrounding fine-tune panel") },
                    properties = PopupProperties(focusable = true),
                ) {
                    PaintingQuickSliderValue(input, .375) { commits += it }
                }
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
        fun open() {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "37.5%" } == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val label = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) })
            val chip = generateSequence(label) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(chip.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        fun type(keys: List<Key>) {
            for (key in keys) {
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                render()
            }
        }
        try {
            render()
            open()
            type(listOf(Key.Four, Key.Escape))
            assertTrue(commits.isEmpty())
            open()
            type(listOf(Key.Zero, Key.Enter))
            assertTrue(commits.isEmpty())
            type(listOf(Key.C, Key.Four, Key.Five, Key.Period, Key.Five, Key.Enter))
            assertEquals(listOf(.455), commits)
        } finally {
            scene.close()
        }
    }
}
