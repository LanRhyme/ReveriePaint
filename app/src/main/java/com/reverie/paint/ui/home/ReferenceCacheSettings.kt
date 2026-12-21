/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.home

import android.text.format.Formatter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.clearReferenceCache
import com.reverie.paint.core.refreshReferenceCacheSize
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingNavigation

@Composable
internal fun ReferenceCacheSettings(vm: PaintViewModel) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(vm) { vm.refreshReferenceCacheSize() }
    SettingCategoryTitle(stringResource(R.string.reference_cache_title))
    val clear = stringResource(R.string.reference_cache_clear)
    RevoSettingGroup {
        searchItem(clear) { title ->
            RevoSettingNavigation(
                title = if (vm.referenceCacheClearing) stringResource(R.string.reference_cache_clearing) else title,
                icon = { Icon(Icons.Rounded.DeleteOutline, null) },
                summary = stringResource(
                    R.string.reference_cache_size,
                    Formatter.formatFileSize(context, vm.referenceCacheBytes),
                ),
                enabled = !vm.referenceCacheClearing,
                onClick = { confirm = true },
            )
        }
    }
    if (confirm) {
        RevoConfirmDialog(
            title = stringResource(R.string.reference_cache_clear),
            message = stringResource(R.string.reference_cache_confirm),
            confirmText = stringResource(R.string.clear),
            cancelText = stringResource(R.string.common_cancel),
            onConfirm = {
                confirm = false
                vm.clearReferenceCache()
            },
            isDestructive = true,
            onDismissRequest = { confirm = false },
        )
    }
}
