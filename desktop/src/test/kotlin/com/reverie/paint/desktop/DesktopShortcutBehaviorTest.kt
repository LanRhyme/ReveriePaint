// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.ShortcutBehavior
import com.reverie.paint.studio.StudioState
import java.nio.file.Files
import kotlin.test.*

class DesktopShortcutBehaviorTest {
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
