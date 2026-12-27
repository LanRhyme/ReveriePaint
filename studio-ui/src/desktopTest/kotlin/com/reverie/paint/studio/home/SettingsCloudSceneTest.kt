// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.backup.BackupCategory
import com.reverie.paint.model.backup.LocalBackupPlan
import com.reverie.paint.model.backup.SettingsTransfer
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsCloudSceneTest {
    @Test
    fun settingsWaitForConnectionExplicitSelectionAndTransferConfirmation() {
        var connections = 0
        var prepared = 0
        var applied = 0
        var local by mutableStateOf(LocalBackupPlan())
        val state = StudioState()
        val actions = SettingsBackupActions(
            export = { _, _, _ -> fail() }, inspect = { _, _ -> fail() },
            schedule = SettingsScheduleActions(
                plan = { local }, updating = { false }, choose = { local = local.withDirectory("test", "Test") },
                clear = { local = LocalBackupPlan() }, setFrequency = { local = local.copy(frequency = it) },
            ),
            connect = { _, _, _, _ ->
                connections++
                SettingsCloudConnection("https://dav.invalid", "demo", "test", {}) { mode, selection ->
                    assertEquals(SettingsTransfer.UPLOAD, mode)
                    assertEquals(setOf(BackupCategory.PALETTES), selection)
                    prepared++
                    SettingsCloudReview(mode, selection, 1, 1) { applied++ }
                }
            },
        )
        val scene = ImageComposeScene(700, 1600) {
            StudioTheme(state) {
                HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.SYNC, backups = actions)
            }
        }
        var frame = 0L
        fun render() {
            repeat(16) {
                Snapshot.sendApplyNotifications()
                scene.render(frame++ * 32_000_000L).close()
            }
        }
        fun click(id: StringResource) {
            val label = runBlocking { getString(id) }
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            val node = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, label)
            val click = generateSequence(node) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(click, label)(), label)
            render()
        }
        try {
            render()
            assertEquals(0, connections)
            click(Res.string.backup_directory_title)
            assertEquals("test", local.tree)
            click(Res.string.backup_directory_clear)
            assertEquals("", local.tree)
            click(Res.string.sync_connect_entry)
            assertEquals(0, connections)
            click(Res.string.sync_connect_action)
            assertEquals(1, connections)
            assertEquals(0, prepared)
            click(Res.string.backup_cat_palettes)
            click(Res.string.sync_upload_only)
            assertEquals(1, prepared)
            assertEquals(0, applied)
            click(Res.string.cancel)
            assertEquals(0, applied)
            click(Res.string.sync_upload_only)
            click(Res.string.common_confirm)
            assertEquals(1, applied)
            click(Res.string.sync_disconnect)
            assertEquals(1, connections)
        } finally {
            scene.close()
        }
    }
}
