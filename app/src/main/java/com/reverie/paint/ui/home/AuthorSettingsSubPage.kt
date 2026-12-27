// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.applyAuthorProfiles
import com.reverie.paint.model.AuthorProfiles
import com.reverie.paint.studio.home.AuthorSettingsContent

@Composable
internal fun AuthorSettingsSubPage(
    vm: PaintViewModel,
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    PaintSettingsPage(
        title = R.string.author_settings_title,
        subtitle = R.string.author_settings_subtitle,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        AuthorSettingsContent(
            profiles = AuthorProfiles.restore(
                vm.authorProfilePresets, vm.activeAuthorProfileId,
                stringResource(R.string.author_profile_default), vm.authorProfile,
            ),
            onChange = vm::applyAuthorProfiles,
            inputGuard = { Modifier.settingsInputGuard(vm) },
            notify = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() },
        )
    }
}
