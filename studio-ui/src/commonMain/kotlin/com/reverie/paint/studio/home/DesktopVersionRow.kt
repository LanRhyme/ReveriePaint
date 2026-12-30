// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import com.reverie.paint.community.DesktopRelease
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSettingNavigation

private sealed interface ReleaseCheck {
    data object Idle : ReleaseCheck
    data object Checking : ReleaseCheck
    data object Failed : ReleaseCheck
    data class Complete(val latest: DesktopRelease) : ReleaseCheck
}

/** Checking only reads GitHub release metadata. A separate click opens the verified release page. */
@Composable
internal fun DesktopVersionRow(
    title: String,
    version: String,
    check: suspend () -> DesktopRelease?,
) = key(version, check) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var status by remember { mutableStateOf<ReleaseCheck>(ReleaseCheck.Idle) }
    var unopened by remember { mutableStateOf<String?>(null) }
    val latest = (status as? ReleaseCheck.Complete)?.latest
    val link = latest?.takeIf { it.isNewerThan(version) }?.url
    val checking = status == ReleaseCheck.Checking
    val summary = when {
        status == ReleaseCheck.Failed -> stringResource(Res.string.desktop_update_failed)
        latest == null -> stringResource(Res.string.desktop_update_stable, version)
        !latest.available -> stringResource(Res.string.desktop_update_unavailable, latest.tag)
        link != null -> stringResource(Res.string.desktop_update_available, latest.tag)
        else -> stringResource(Res.string.desktop_update_current, version)
    }
    val action = when {
        checking -> Res.string.settings_checking_update
        link != null -> Res.string.desktop_update_open
        else -> Res.string.settings_check_update
    }
    RevoSettingNavigation(
        title = title,
        summary = summary,
        icon = { Icon(Icons.Rounded.Info, null) },
        badge = stringResource(action),
        enabled = !checking,
        onClick = {
            if (link != null) {
                runCatching { uri.openUri(link) }.onFailure { unopened = link }
            } else if (status != ReleaseCheck.Checking) {
                status = ReleaseCheck.Checking
                scope.launch {
                    status = try {
                        check()?.let { ReleaseCheck.Complete(it) } ?: ReleaseCheck.Failed
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        ReleaseCheck.Failed
                    }
                }
            }
        },
    )
    unopened?.let { link -> UnavailableAboutLink(link) { unopened = null } }
}
