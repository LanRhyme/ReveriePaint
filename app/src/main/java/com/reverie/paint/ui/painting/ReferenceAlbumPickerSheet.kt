/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.reverie.paint.R
import com.reverie.paint.core.MAX_REFERENCE_IMAGES
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReferenceAlbumManager
import com.reverie.paint.core.projectReferenceBitmap
import com.reverie.paint.studio.PaintingReferenceAlbumDialog
import com.reverie.paint.ui.theme.Morandi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.reverienook.revo.ui.RevoTextButton

@Composable
fun ReferenceAlbumPickerSheet(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    onConfirm: (List<Uri>) -> Unit
) {
    val context = LocalContext.current

    val permissionName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, permissionName) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    // Includes document-owned references, even when their original gallery files no longer exist.
    var selectedUris by remember {
        mutableStateOf(vm.referenceAlbumSelectedUris.distinct().take(MAX_REFERENCE_IMAGES))
    }
    var albumUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var isLoadingPhotos by remember { mutableStateOf(false) }
    val systemPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        selectedUris = (selectedUris + uris).distinct().take(MAX_REFERENCE_IMAGES)
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            isLoadingPhotos = true
            albumUris = withContext(Dispatchers.IO) {
                ReferenceAlbumManager.queryAlbumPhotos(context).map { it.uri }
            }
            isLoadingPhotos = false
        }
    }

    val placeholder: (@Composable () -> Unit)? = when {
        !hasPermission -> {
            {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        stringResource(R.string.reference_album_permission_needed),
                        color = Morandi.subText, fontSize = 13.sp,
                    )
                    RevoTextButton(onClick = { permissionLauncher.launch(permissionName) }, primary = true) {
                        Text(stringResource(R.string.reference_album_grant_permission))
                    }
                    RevoTextButton(
                        onClick = { systemPickerLauncher.launch("image/*") }, contentColor = Morandi.accent,
                    ) { Text(stringResource(R.string.reference_album_system_picker)) }
                }
            }
        }
        isLoadingPhotos -> {
            { CircularProgressIndicator(color = Morandi.accent, modifier = Modifier.size(36.dp)) }
        }
        else -> null
    }
    PaintingReferenceAlbumDialog(
        images = albumUris,
        selection = selectedUris,
        onChange = { selectedUris = it },
        onDismiss = onDismiss,
        onConfirm = { onConfirm(selectedUris) },
        onOpenFiles = { systemPickerLauncher.launch("image/*") },
        galleryPlaceholder = placeholder,
    ) { uri, inStrip ->
        AlbumThumbnailItem(
            uri = uri, modifier = Modifier.fillMaxSize(),
            embeddedBitmap = if (inStrip) vm.projectReferenceBitmap(uri) else null,
        )
    }
}

@Composable
private fun AlbumThumbnailItem(
    uri: Uri,
    modifier: Modifier = Modifier,
    embeddedBitmap: Bitmap? = null
) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(uri, embeddedBitmap) {
        if (embeddedBitmap != null) {
            bitmap = embeddedBitmap
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            val bmp = ReferenceAlbumManager.loadThumbnail(context.contentResolver, uri)
            withContext(Dispatchers.Main) {
                bitmap = bmp
            }
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(Color(0xFF1E2024))
        )
    }
}
