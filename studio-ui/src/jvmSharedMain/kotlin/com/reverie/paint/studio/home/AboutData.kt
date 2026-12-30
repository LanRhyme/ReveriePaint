// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.community.DesktopRelease
import com.reverie.paint.community.ProjectCommunity
import com.reverie.paint.model.MarkdownParser
import com.reverie.paint.model.ProjectContributor
import com.reverie.paint.model.ReleaseNotesLocalizer
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun bundledAboutData(
    version: String, locale: Locale, open: (String) -> InputStream?,
    checkDesktopRelease: (suspend () -> DesktopRelease?)? = null,
    decodeAvatar: (ByteArray) -> ImageBitmap?,
): AboutData {
    val preferChinese = ReleaseNotesLocalizer.shouldPreferChinese(locale)
    val images = Dispatchers.IO.limitedParallelism(3)
    return AboutData(
        version = version,
        checkDesktopRelease = checkDesktopRelease,
        changelog = {
            withContext(Dispatchers.IO) {
                MarkdownParser.parse(ReleaseNotesLocalizer.loadBundled(preferChinese, open))
            }
        },
        contributors = {
            withContext(Dispatchers.IO) {
                val live = runCatching { ProjectCommunity.contributors() }.getOrDefault(emptyList())
                live.ifEmpty {
                    // The Chinese changelog contains the longest credit history, including early releases.
                    ProjectContributor.fromCredits(ReleaseNotesLocalizer.loadBundled(true, open))
                }
            }
        },
        avatar = { id ->
            withContext(images) { runCatching { ProjectCommunity.avatar(id)?.let(decodeAvatar) }.getOrNull() }
        },
    )
}
