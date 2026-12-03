/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.home

import android.text.format.Formatter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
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
import com.reverie.paint.ui.components.ReConfirmDialog

@Composable
internal fun ReferenceCacheSettings(
    vm: PaintViewModel,
    shape: androidx.compose.foundation.shape.RoundedCornerShape = settingGroupShape(0, 1),
    showTitle: Boolean = true,
) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(vm) { vm.refreshReferenceCacheSize() }
    if (showTitle) {
        SettingCategoryTitle(stringResource(R.string.reference_cache_title))
        SettingGroup {
            SettingNavGroupItem(
                icon = Icons.Rounded.DeleteOutline,
                title = stringResource(if (vm.referenceCacheClearing) R.string.reference_cache_clearing
                    else R.string.reference_cache_clear),
                summary = stringResource(R.string.reference_cache_size,
                    Formatter.formatFileSize(context, vm.referenceCacheBytes)),
                shape = shape,
                onClick = { if (!vm.referenceCacheClearing) confirm = true },
            )
        }
    } else {
        SettingNavGroupItem(
            icon = Icons.Rounded.DeleteOutline,
            title = stringResource(if (vm.referenceCacheClearing) R.string.reference_cache_clearing
                else R.string.reference_cache_clear),
            summary = stringResource(R.string.reference_cache_size,
                Formatter.formatFileSize(context, vm.referenceCacheBytes)),
            shape = shape,
            onClick = { if (!vm.referenceCacheClearing) confirm = true },
        )
    }
    if (confirm) {
        ReConfirmDialog(
            title = stringResource(R.string.reference_cache_clear),
            message = stringResource(R.string.reference_cache_confirm),
            confirmText = stringResource(R.string.clear),
            cancelText = stringResource(R.string.common_cancel),
            onConfirm = {
                confirm = false
                vm.clearReferenceCache()
            },
            onDismiss = { confirm = false },
        )
    }
}
