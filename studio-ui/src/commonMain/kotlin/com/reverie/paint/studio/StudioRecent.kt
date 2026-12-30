// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.home.AnimationBadge
import com.reverie.paint.studio.home.ArtworkAnimation
import com.reverie.paint.studio.home.playbackLabel
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** The host supplies a stable identifier, display labels and a bounded preview loader. */
data class RecentArtwork(val key: String, val name: String, val location: String)
data class ArtworkPreview(
    val image: ImageBitmap?, val width: Int, val height: Int, val layers: Int?, val animation: ArtworkAnimation? = null,
)

@Composable
fun StudioRecentDialog(
    entries: List<RecentArtwork>,
    load: suspend (RecentArtwork) -> ArtworkPreview?,
    onOpen: (RecentArtwork) -> Unit,
    onRemove: (RecentArtwork) -> Unit,
    onBrowse: () -> Unit,
    dismiss: () -> Unit,
) {
    RevoDialogSurface(dismiss, maxWidth = 740.dp) {
        Text(
            stringResource(Res.string.open_recent), color = RevoTheme.colors.text,
            fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(14.dp))
        if (entries.isEmpty()) {
            Text(stringResource(Res.string.no_recent), color = RevoTheme.colors.text)
            Text(stringResource(Res.string.recent_empty), fontSize = 13.sp, color = RevoTheme.colors.subText)
        } else {
            RecentGrid(
                entries, load, onOpen, onRemove,
                Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 416.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
            RevoButton(onBrowse) { Text(stringResource(Res.string.file_open)) }
        }
    }
}

@Composable
internal fun RecentGrid(
    entries: List<RecentArtwork>,
    load: suspend (RecentArtwork) -> ArtworkPreview?,
    onOpen: (RecentArtwork) -> Unit,
    onRemove: (RecentArtwork) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberLazyGridState()
    val previews = remember { mutableStateMapOf<String, ArtworkPreview?>() }
    Box(modifier) {
        LazyVerticalGrid(
            GridCells.Adaptive(210.dp), state = scroll, verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(end = 24.dp),
        ) {
            items(entries, key = { it.key }) { entry ->
                LaunchedEffect(entry.key) {
                    if (!previews.containsKey(entry.key)) previews[entry.key] = load(entry)
                }
                val preview = previews[entry.key]
                val colors = RevoTheme.colors
                Column(
                    Modifier.fillMaxWidth().clip(RevoTheme.current.cardShape)
                        .background(colors.panelHi).clickable { onOpen(entry) },
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(108.dp).background(colors.hairline),
                        contentAlignment = Alignment.Center,
                    ) {
                        val image = preview?.image
                        when {
                            image != null -> Image(
                                image, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit,
                            )
                            entry.key !in previews -> RevoCircularProgressIndicator(modifier = Modifier.size(24.dp))
                            else -> Icon(Icons.Rounded.Image, null, Modifier.size(36.dp), tint = colors.subText)
                        }
                        if (preview?.animation != null) AnimationBadge()
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            entry.name, Modifier.weight(1f), colors.text, fontSize = 13.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        ActionIcon(Icons.Rounded.Close, stringResource(Res.string.recent_remove, entry.name)) {
                            onRemove(entry)
                        }
                    }
                    val metadata = if (preview == null) {
                        if (entry.key in previews) stringResource(Res.string.recent_unavailable) else ""
                    } else {
                        val layers = preview.layers?.let { stringResource(Res.string.recent_layers, it) }
                        "${preview.width} × ${preview.height} px" + if (layers != null) "    $layers" else ""
                    }
                    Text(
                        metadata, Modifier.padding(horizontal = 10.dp), colors.subText, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    preview?.animation?.let {
                        Text(
                            it.playbackLabel(), Modifier.padding(horizontal = 10.dp), colors.subText,
                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        entry.location, Modifier.padding(start = 10.dp, end = 10.dp, top = 3.dp, bottom = 10.dp),
                        colors.subText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
        }
        RevoTopRightScrollIndicator(scroll, endPadding = 0.dp)
    }
}
