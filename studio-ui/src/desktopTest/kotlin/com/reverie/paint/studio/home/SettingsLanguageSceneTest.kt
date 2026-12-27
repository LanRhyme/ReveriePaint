// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.settings_language
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsLanguageSceneTest {
    @Test
    fun changingLanguageRefreshesTheExistingSettingsWindowAndKeepsOtherPreferences() {
        val original = Locale.getDefault()
        val display = Locale.getDefault(Locale.Category.DISPLAY)
        val format = Locale.getDefault(Locale.Category.FORMAT)
        val state = StudioState().apply {
            homeEntry = 1
            promptSaveOnExit = false
            changeLanguage = { code ->
                Locale.setDefault(Locale.forLanguageTag(code))
                appLanguage = code
            }
        }
        val select = assertNotNull(state.changeLanguage)
        fun contains(node: SemanticsNode, label: String): Boolean =
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                node.children.any { contains(it, label) }
        try {
            select("en")
            val scene = ImageComposeScene(1440, 960) {
                StudioTheme(state) {
                    HomeSettings(state, {}, {}, {}, onRecovery = {}, showExit = false)
                }
            }
            try {
                var frame = 0L
                val titles = setOf("en", "zh-CN", "ja", "zh-TW", "cat").map { code ->
                    select(code)
                    repeat(8) {
                        Snapshot.sendApplyNotifications()
                        scene.render(frame++ * 16_000_000L).close()
                    }
                    val label = runBlocking { getString(Res.string.settings_language) }
                    assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, label) }, code)
                    label
                }
                assertTrue(titles.distinct().size >= 4)
                assertEquals(1, state.homeEntry)
                assertFalse(state.promptSaveOnExit)
            } finally {
                scene.close()
            }
        } finally {
            Locale.setDefault(original)
            Locale.setDefault(Locale.Category.DISPLAY, display)
            Locale.setDefault(Locale.Category.FORMAT, format)
        }
    }
}
