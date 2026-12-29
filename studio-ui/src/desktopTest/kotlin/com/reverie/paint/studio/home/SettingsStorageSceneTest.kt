// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoBanner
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

    @Test fun narrowScrollableBackupRowsAndBannerCanStackTheirActions() {
        val state = StudioState()
        val label = runBlocking { getString(Res.string.backup_restore_title) }
        var restored = false
        var actionY = -1f
        val scroll = ScrollState(0)
        val scene = ImageComposeScene(128, 230) {
            StudioTheme(state) {
                Column(Modifier.verticalScroll(scroll)) {
                    RevoBanner(label) {
                        Box(Modifier.size(96.dp, 32.dp).onGloballyPositioned { actionY = it.positionInRoot().y })
                    }
                    LocalBackupPreferences(onExport = {}, onRestore = { restored = true })
                }
            }
        }
        try {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(it * 16_000_000L).close()
            }
            assertTrue(actionY >= 24f, "The action must fit below the banner title")
            assertTrue(scroll.dispatchRawDelta(scroll.maxValue.toFloat()) > 0f)
            repeat(3) {
                Snapshot.sendApplyNotifications()
                scene.render((it + 6L) * 16_000_000L).close()
            }
            val restore = scene.semanticsOwners.firstNotNullOfOrNull { action(it.rootSemanticsNode, label) }
            assertTrue(assertNotNull(restore).invoke())
            assertTrue(restored)
        } finally {
            scene.close()
        }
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
