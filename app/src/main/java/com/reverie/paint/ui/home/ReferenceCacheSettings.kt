// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.clearReferenceCache
import com.reverie.paint.core.refreshReferenceCacheSize
import com.reverie.paint.studio.home.ReferenceCachePreferences

@Composable
internal fun ReferenceCacheSettings(vm: PaintViewModel) {
    LaunchedEffect(vm) { vm.refreshReferenceCacheSize() }
    ReferenceCachePreferences(
        size = Formatter.formatFileSize(LocalContext.current, vm.referenceCacheBytes),
        clearing = vm.referenceCacheClearing,
        clear = { vm.clearReferenceCache() },
    )
}
