// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.ShortcutBehavior
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.StudioState
import java.nio.file.Files
import kotlin.test.*

class DesktopShortcutBehaviorTest {
    @Test fun oldLocalRotationKeysMigrateOnceAndKeepExplicitUnbindings() {
        val root = Files.createTempDirectory("shortcut-rotation").toFile()
        try {
            root.resolve("settings.properties").writeText(
                "version=1\nshortcuts=rotate_canvas_ccw\\tF5\\tF6\\nrotate_canvas\\nundo\\tShift+R\n",
            )
            val preferences = DesktopPreferences(root)
            val state = StudioState().also(preferences::restore)
            assertEquals(listOf("F5", "F6"), state.shortcuts.keys(Command.RotateLeft))
            assertTrue(state.shortcuts.keys(Command.RotateRight).isEmpty())
            assertEquals(Command.Undo, state.shortcuts.owner("Shift+R"))
            assertTrue(state.shortcuts.keys(Command.RotateQuarterLeft).isEmpty())
            state.shortcuts = state.shortcuts.assign(Command.RotateQuarterRight, 0, "F7")
            preferences.save(state)
            val restored = StudioState().also(DesktopPreferences(root)::restore)
            assertEquals(state.shortcuts.encode(), restored.shortcuts.encode())
            assertEquals(Command.RotateQuarterRight, restored.shortcuts.owner("F7"))
            assertNull(restored.shortcuts.owner("6"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun shortcutBehaviorSurvivesRestartAndOutOfRangeThresholdsAreClamped() {
        val root = Files.createTempDirectory("shortcut-behavior").toFile()
        try {
            val preferences = DesktopPreferences(root)
            val state = StudioState()
            assertEquals(ShortcutBehavior(), state.shortcutBehavior)
            state.shortcutBehavior = ShortcutBehavior(autoRepeat = false, holdTemporary = false, threshold = 486)
            preferences.save(state)
            val restored = StudioState().also(DesktopPreferences(root)::restore)
            assertEquals(state.shortcutBehavior, restored.shortcutBehavior)
            root.resolve("settings.properties").appendText("\nshortcut_hold_ms=750\n")
            DesktopPreferences(root).restore(restored)
            assertEquals(600, restored.shortcutBehavior.threshold)
        } finally {
            root.deleteRecursively()
        }
    }
}
