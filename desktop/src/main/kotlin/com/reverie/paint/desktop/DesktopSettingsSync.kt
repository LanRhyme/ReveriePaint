// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.backup.SettingsTransfer
import com.reverie.paint.model.sync.SyncCredentials
import com.reverie.paint.model.sync.SyncException
import com.reverie.paint.model.sync.SyncFolder
import com.reverie.paint.model.sync.WebDavSyncClient
import com.reverie.paint.model.sync.prepareSettings
import com.reverie.paint.studio.home.SettingsCloudConnection
import com.reverie.paint.studio.home.SettingsCloudReview
import com.reverie.paint.studio.home.SettingsConnectionFailure
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.sync_error_auth
import com.reverie.paint.studio.resources.sync_error_network
import com.reverie.paint.studio.resources.sync_error_protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private suspend fun <T> checkConnection(action: () -> T): T = withContext(Dispatchers.IO) {
    try {
        action()
    } catch (error: SyncException) {
        val reason = when (error.kind) {
            SyncException.Kind.AUTH -> Res.string.sync_error_auth
            SyncException.Kind.NETWORK -> Res.string.sync_error_network
            else -> Res.string.sync_error_protocol
        }
        throw SettingsConnectionFailure(reason)
    }
}

/** Kept only by the mounted settings subpage. No network session is created on startup. */
internal suspend fun DesktopController.connectSettings(
    server: String, user: String, password: String, folder: String,
): SettingsCloudConnection {
    val path = requireNotNull(SyncFolder.normalize(folder))
    val client = checkConnection {
        WebDavSyncClient.secure(server, user, password).inFolder(path, create = true)
    }
    return SettingsCloudConnection(
        SyncCredentials.normalizeServerUrl(server), user, path,
        test = { checkConnection { client.inFolder("") } },
        inspect = { mode, selected ->
            val before = captureBackup()
            val (plan, restore) = withContext(Dispatchers.IO) {
                val plan = client.prepareSettings(before, selected, mode)
                plan to plan.incoming?.let(::PreparedSettingsBackup)
            }
            val categories = if (mode == SettingsTransfer.RESTORE) requireNotNull(restore).categories else selected
            SettingsCloudReview(mode, categories, plan.writes, plan.replacements) {
                check(!state.busy && before == captureBackup())
                state.busy = true
                try {
                    if (plan.writes != 0) withContext(Dispatchers.IO) { plan.upload() }
                    check(before == captureBackup())
                    restore?.apply(restore.categories, state, prefs)
                } finally {
                    state.busy = false
                }
            }
        },
    )
}
