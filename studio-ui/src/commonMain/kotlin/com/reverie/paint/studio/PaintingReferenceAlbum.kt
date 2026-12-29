// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.model.MAX_REFERENCE_IMAGES
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** The same low-emphasis entry appears inside either host's empty reference window. */
@Composable
fun PaintingReferenceAddImage(open: () -> Unit) {
    val colors = RevoTheme.colors
    Box(
        Modifier.clip(RevoTheme.corners.shape(8.dp)).background(colors.panelHi)
            .clickable(onClick = open).padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(Res.string.reference_add_image), color = colors.text, fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** Only the supplied document images and files chosen by the user are available on desktop. */
@Composable
fun PaintingReferenceAlbum(
    images: List<ReferenceImage>,
    onDismiss: () -> Unit,
    onConfirm: (List<ReferenceImage>) -> Unit,
    onOpenFiles: (List<ReferenceImage>) -> Unit,
    initialSelection: List<ReferenceImage> = images,
) {
    var selection by remember(images, initialSelection) {
        mutableStateOf(initialSelection.distinct().take(MAX_REFERENCE_IMAGES))
    }
    PaintingReferenceAlbumDialog(
        images = images, selection = selection, onChange = { selection = it }, onDismiss = onDismiss,
        onConfirm = { onConfirm(selection) }, onOpenFiles = { onOpenFiles(selection) },
    ) { image, inStrip ->
        Image(
            image.bitmap, if (inStrip) null else image.name, Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    }
}

/** Embedded images can remain in the strip even if the device gallery no longer contains them. */
@Composable
fun <T : Any> PaintingReferenceAlbumDialog(
    images: List<T>,
    selection: List<T>,
    onChange: (List<T>) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onOpenFiles: () -> Unit,
    galleryPlaceholder: (@Composable () -> Unit)? = null,
    thumbnail: @Composable (image: T, inStrip: Boolean) -> Unit,
) {
    val available = remember(images) { images.toSet() }
    val ordered = remember(images, selection) {
        val chosen = selection.toSet()
        selection.filter { it in available } + available.filterNot { it in chosen }
    }
    var limitNotice by remember { mutableLongStateOf(0L) }
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.panel)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.widthIn(min = 340.dp, max = 560.dp).fillMaxWidth(.92f)
                .heightIn(min = 400.dp, max = 680.dp).fillMaxHeight(.86f)
                .clip(shape).background(colors.panelHi).glassBorder(shape).padding(16.dp),
        ) {
            Column(Modifier.fillMaxSize()) {
                AlbumHeader(selection.size, onDismiss, onConfirm)
                Spacer(Modifier.height(10.dp))
                if (selection.isNotEmpty()) {
                    AlbumStrip(selection, onChange, thumbnail)
                }
                if (galleryPlaceholder != null) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        galleryPlaceholder()
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(82.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) {
                        item {
                            AlbumFilePicker {
                                if (selection.size >= MAX_REFERENCE_IMAGES) limitNotice++ else onOpenFiles()
                            }
                        }
                        items(ordered, key = { it }) { image ->
                            val number = selection.indexOf(image) + 1
                            AlbumTile(number, onClick = {
                                when {
                                    number > 0 -> onChange(selection - image)
                                    selection.size >= MAX_REFERENCE_IMAGES -> limitNotice++
                                    else -> onChange(selection + image)
                                }
                            }) { thumbnail(image, false) }
                        }
                    }
                }
            }
            PaintingActionToast(
                if (limitNotice != 0L) stringResource(Res.string.reference_album_max_hint) else null,
                Res.drawable.ic_image, limitNotice, { limitNotice = 0L }, { painterResource(it) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun AlbumHeader(count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onDismiss), Alignment.Center) {
            Icon(
                painterResource(Res.drawable.ic_x), stringResource(Res.string.common_close),
                Modifier.size(18.dp), colors.icon,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.reference_album_title), color = colors.text,
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(Res.string.reference_album_selected_count, count),
                Modifier.clip(RoundedCornerShape(RevoTheme.corners.md / 2)).background(colors.panel)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                color = if (count > 0) colors.accent else colors.subText,
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        RevoTextButton(
            onClick = onConfirm, primary = count > 0,
            contentColor = if (count > 0) colors.onAccent else colors.subText,
        ) { Text(stringResource(Res.string.common_confirm), fontSize = 13.sp) }
    }
}

@Composable
private fun <T : Any> AlbumStrip(
    selection: List<T>, onChange: (List<T>) -> Unit, thumbnail: @Composable (T, Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.sm)
    Row(
        Modifier.fillMaxWidth().padding(2.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.reference_album_selected_strip, selection.size),
            color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        )
        Text(
            stringResource(Res.string.reference_album_clear_all),
            Modifier.clip(RoundedCornerShape(RevoTheme.corners.xs)).clickable { onChange(emptyList()) }
                .padding(horizontal = 4.dp, vertical = 2.dp),
            color = colors.subText, fontSize = 11.sp,
        )
    }
    Spacer(Modifier.height(4.dp))
    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(selection, key = { it }) { image ->
            Box(
                Modifier.size(56.dp).clip(shape).background(colors.bg).border(1.5.dp, colors.accent, shape),
            ) {
                thumbnail(image, true)
                Box(
                    Modifier.align(Alignment.TopEnd).padding(2.dp).size(18.dp).clip(CircleShape)
                        .background(colors.error.copy(alpha = .85f)).clickable { onChange(selection - image) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_x), stringResource(Res.string.common_delete),
                        Modifier.size(11.dp), Color.White,
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun AlbumFilePicker(open: () -> Unit) {
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.sm)
    val label = stringResource(Res.string.reference_album_system_picker)
    Box(
        Modifier.aspectRatio(1f).clip(shape).background(colors.panel)
            .border(1.dp, colors.hairline, shape).clickable(onClick = open),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(Res.drawable.ic_folder_plus), null, Modifier.size(22.dp), colors.accent)
            Text(label, color = colors.subText, fontSize = 11.sp)
        }
    }
}

@Composable
private fun AlbumTile(number: Int, onClick: () -> Unit, thumbnail: @Composable () -> Unit) {
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.sm)
    val active = number > 0
    Box(
        Modifier.aspectRatio(1f).clip(shape).background(colors.bg)
            .border(if (active) 2.5.dp else .5.dp, if (active) colors.accent else colors.hairline, shape)
            .semantics { selected = active }.clickable(onClick = onClick),
    ) {
        thumbnail()
        if (active) Box(Modifier.fillMaxSize().background(colors.accent.copy(alpha = .12f)))
        Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).clip(CircleShape)
                .background(if (active) colors.accent else Color.Black.copy(alpha = .45f))
                .then(if (active) Modifier else Modifier.border(1.5.dp, Color.White.copy(alpha = .85f), CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (active) Text(number.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}
