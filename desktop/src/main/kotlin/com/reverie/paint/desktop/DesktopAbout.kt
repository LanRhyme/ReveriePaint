// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.community.ProjectCommunity
import com.reverie.paint.desktop.files.readImage
import com.reverie.paint.model.ReleaseNotesLocalizer
import com.reverie.paint.studio.home.bundledAboutData
import java.util.Locale
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun desktopAboutData(locale: Locale = Locale.getDefault()) = bundledAboutData(
    version = desktopHostVersion, locale = locale,
    open = ::openAboutAsset,
    checkDesktopRelease = {
        withContext(Dispatchers.IO) {
            ProjectCommunity.latestDesktopRelease(windows = System.getProperty("os.name").startsWith("Windows"))
        }
    },
    decodeAvatar = { bytes ->
        MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
            val png = bytes.firstOrNull() == 0x89.toByte()
            readImage(input, png, maxWidth = 512, maxHeight = 512).toComposeImageBitmap()
        }
    },
)

internal fun desktopBundledChangelog(locale: Locale = Locale.getDefault()): String =
    ReleaseNotesLocalizer.loadBundled(ReleaseNotesLocalizer.shouldPreferChinese(locale), ::openAboutAsset)

private fun openAboutAsset(name: String) = DesktopPreferences::class.java.getResourceAsStream("/$name")
