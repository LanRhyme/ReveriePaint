// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoFlightScope
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

/** The outgoing folder must retain its own entries and scroll position while a new listing loads. */
class GalleryListing<T>(
    val folderPath: String?,
    val entries: List<T>,
    val grid: LazyGridState,
    val coverKey: String? = null,
) {
    internal val covers = mutableStateMapOf<String, String>()

    /** Only topmost stack images and the corresponding standalone work can exchange positions. */
    internal fun flightKey(itemKey: String, folder: Boolean, topKey: String?): String? {
        val artwork = if (folder) topKey else itemKey.takeIf { it == coverKey }
        return artwork?.takeIf { it.isNotBlank() }
    }
}

class GalleryCover internal constructor(
    private val flights: RevoFlightScope,
    private val page: GalleryListing<*>,
    private val target: GalleryListing<*>,
    private val item: String,
    private val key: String,
) {
    @Composable
    internal fun modifier(): Modifier {
        if (page.folderPath != target.folderPath) {
            // Leave the source visible if the destination is loading, filtered out or offscreen.
            return Modifier.drawWithContent {
                val destination = target.covers[key]
                if (destination == null || target.grid.layoutInfo.visibleItemsInfo.none { it.key == destination }) {
                    drawContent()
                }
            }
        }
        DisposableEffect(page, key, item) {
            page.covers[key] = item
            onDispose { if (page.covers[key] == item) page.covers.remove(key) }
        }
        return with(flights) {
            Modifier.flightItem(key, slot = page.folderPath.orEmpty(), durationMillis = 335, arcHeight = 10.dp)
        }
    }
}

@Composable
fun RevoFlightScope.galleryCover(
    page: GalleryListing<*>,
    target: GalleryListing<*>,
    item: String,
    folder: Boolean,
    topKey: String?,
): GalleryCover? {
    if (RevoTheme.motion == RevoMotion.Off) return null
    val key = page.flightKey(item, folder, topKey) ?: return null
    return remember(this, page, target, item, key) { GalleryCover(this, page, target, item, key) }
}

@Composable
internal fun GalleryCover?.whenLoaded(ready: Boolean): Modifier =
    if (this != null && ready) modifier() else Modifier
