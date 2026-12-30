// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class SettingsArtworkBackupSceneTest {
    private var frame = 0L
    private fun ImageComposeScene.advance() {
        repeat(12) {
            Snapshot.sendApplyNotifications()
            render(frame++ * 32_000_000L).close()
        }
    }

    private fun label(id: StringResource, vararg values: Any) = runBlocking { getString(id, *values) }

    private fun ImageComposeScene.text(value: String): SemanticsNode {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        return assertNotNull(semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, value)
    }

    private fun ImageComposeScene.click(id: StringResource) {
        val node = text(label(id))
        val action = generateSequence(node) { it.parent }
            .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
        assertTrue(assertNotNull(action)())
        advance()
    }

    @Test fun localArtworkUsesSeparatePickersAndShowsTheDestinationBeforeWriting() {
        val requests = mutableListOf<ArtworkBackupRequest>()
        val artwork = ArtworkBackupActions { requests.add(it) }
        val backups = SettingsBackupActions(
            export = { _, _, _ -> fail("Settings export") }, inspect = { _, _ -> fail("Settings restore") },
            artwork = artwork,
        )
        val state = StudioState()
        val scene = ImageComposeScene(610, 1160) {
            StudioTheme(state) {
                HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.SYNC, backups = backups)
            }
        }
        try {
            scene.advance()
            scene.text(label(Res.string.backup_restore_title))
            scene.click(Res.string.artwork_backup_export)
            scene.click(Res.string.artwork_backup_extract)
            assertEquals(listOf(false, true), requests.map { it.extracting })
            assertEquals(label(Res.string.artwork_backup_files), requests.first().sourceTitle)
            assertEquals(label(Res.string.artwork_backup_archive), requests.first().destinationTitle)
            assertEquals(label(Res.string.artwork_backup_open), requests.last().sourceTitle)
            assertEquals(label(Res.string.artwork_backup_folder), requests.last().destinationTitle)

            val result = ArtworkBackupDialog.Summary(
                true, listOf("/media/album.revpbak"), "/restored/ReveriePaint", 8, 9000, 2,
            )
            var writes = 0
            val review = result.copy(confirm = {
                writes++
                artwork.dialog = result
            })
            artwork.dialog = review
            scene.advance()
            scene.text(result.sources.single())
            scene.text(result.destination)
            scene.text(label(Res.string.artwork_backup_drafts, 2))
            scene.click(Res.string.cancel)
            assertNull(artwork.dialog)
            assertEquals(0, writes)
            artwork.dialog = review
            scene.advance()
            scene.click(Res.string.artwork_backup_unpack)
            assertEquals(1, writes)
            scene.text(label(Res.string.artwork_backup_extracted))
            scene.text(result.destination)
            scene.click(Res.string.close)
            assertNull(artwork.dialog)
        } finally {
            scene.close()
        }
    }

    @Test fun shortWindowKeepsCancelAvailableAndWaitsForCleanup() {
        val actions = ArtworkBackupActions { fail() }
        val state = StudioState()
        var cancelled = 0
        val progress = ArtworkBackupDialog.Progress(ArtworkBackupStep.Export) { cancelled++ }
        actions.dialog = progress
        val scene = ImageComposeScene(310, 228) {
            StudioTheme(state) {
                Column(Modifier.verticalScroll(rememberScrollState())) { ArtworkBackupPreferences(actions) }
            }
        }
        try {
            scene.advance()
            scene.text(label(Res.string.artwork_backup_writing))
            progress.fraction = .6f
            scene.advance()
            scene.click(Res.string.cancel)
            actions.dismiss()
            assertEquals(1, cancelled)
            assertSame(progress, actions.dialog)
            scene.text(label(Res.string.artwork_backup_cancelling))
            actions.dialog = ArtworkBackupDialog.Failure(Res.string.artwork_backup_changed)
            scene.advance()
            scene.text(label(Res.string.artwork_backup_changed))
            scene.click(Res.string.close)
            assertNull(actions.dialog)
        } finally {
            scene.close()
        }
    }
}
