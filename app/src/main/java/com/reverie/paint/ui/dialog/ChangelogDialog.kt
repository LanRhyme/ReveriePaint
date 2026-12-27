// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.dialog

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.reverie.paint.BuildConfig
import com.reverie.paint.core.LanguageManager
import com.reverie.paint.studio.home.AboutData
import com.reverie.paint.studio.home.ReleaseNotesDialog
import com.reverie.paint.studio.home.bundledAboutData

@Composable
internal fun rememberAndroidAboutData(): AboutData {
    val context = LocalContext.current
    val locale = LanguageManager.getLocale(context = context)
    return remember(context, locale) {
        bundledAboutData(BuildConfig.VERSION_NAME, locale, { context.assets.open(it) }) { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth in 1..512 && bounds.outHeight in 1..512) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } else null
        }
    }
}

@Composable
fun ChangelogDialog(onDismiss: () -> Unit) = ReleaseNotesDialog(rememberAndroidAboutData(), onDismiss)
