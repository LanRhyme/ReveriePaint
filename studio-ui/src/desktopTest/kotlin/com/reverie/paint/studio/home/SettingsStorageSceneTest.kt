// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsStorageSceneTest {
    private fun contains(node: SemanticsNode, text: String): Boolean =
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
            node.children.any { contains(it, text) }

    private fun action(node: SemanticsNode, text: String): (() -> Boolean)? {
        val click = node.config.getOrNull(SemanticsActions.OnClick)?.action
        if (click != null && contains(node, text)) return click
        return node.children.firstNotNullOfOrNull { action(it, text) }
    }

    @Test
    fun hostSettingsShowBackupAndLicenseRowsAndCanReturnFromDeveloperOptions() {
        val labels = mapOf(
            SettingsSubPage.PLUGINS to Res.string.plugin_import,
            SettingsSubPage.SYNC to Res.string.backup_restore_title,
            SettingsSubPage.ABOUT to Res.string.settings_licenses,
            SettingsSubPage.PRIVACY to Res.string.settings_developer_options,
        )
        for (width in listOf(480, 1440)) for ((page, resource) in labels) {
            val state = StudioState()
            var back: (() -> Unit)? = null
            var importer: String? = null
            val scene = ImageComposeScene(width, 960) {
                StudioTheme(state) {
                    HomeSettings(
                        state, {}, {}, {}, initialPage = page, registerBack = { back = it },
                        backups = SettingsBackupActions({ _, _, _ -> }, { _, _ -> }),
                        environment = SettingsEnvironment("System", "Engine") {},
                        plugins = ResourcePackActions(
                            loadError = false, inspect = { title, _ -> importer = title },
                            setEnabled = { _, _, _ -> }, uninstall = {}, copyPalettes = { _, _ -> },
                        ),
                    )
                }
            }
            var frame = 0L
            fun render() {
                repeat(12) {
                    Snapshot.sendApplyNotifications()
                    scene.render(frame++ * 16_000_000L).close()
                }
            }
            try {
                render()
                val label = runBlocking { getString(resource) }
                val click = scene.semanticsOwners.firstNotNullOfOrNull { action(it.rootSemanticsNode, label) }
                assertNotNull(click, "$page ($width)")
                if (page == SettingsSubPage.PLUGINS) {
                    assertTrue(click())
                    assertEquals(label, importer)
                }
                if (page == SettingsSubPage.PRIVACY) {
                    assertTrue(click())
                    render()
                    val option = runBlocking { getString(Res.string.settings_env_engine) }
                    assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, option) })
                    assertNotNull(back).invoke()
                    render()
                    assertTrue(scene.semanticsOwners.any { contains(it.rootSemanticsNode, label) })
                    assertFalse(scene.semanticsOwners.any { contains(it.rootSemanticsNode, option) })
                }
            } finally {
                scene.close()
            }
        }
    }
}
