// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.reverie.paint.R
import com.reverie.paint.core.export.writeStaticExport
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The engine has finished encoding. Copying a large PNG or REVP to a provider must not block the UI. */
internal fun PaintViewModel.deliverStaticExport(
    file: File,
    uri: Uri,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
) {
    finishStaticExport(file, R.string.export_toast_save_failed, { onSuccess() }, onError) {
        writeStaticExport(file, openOutputStream(uri, "wt"))
        uri
    }
}

internal fun PaintViewModel.publishGalleryExport(
    file: File,
    mimeType: String,
    onSuccess: (Uri) -> Unit,
    onError: (String) -> Unit,
) {
    finishStaticExport(file, R.string.toast_project_gallery_save_failed, onSuccess, onError) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ReveriePaint")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException(getString(R.string.toast_project_gallery_create_failed))
        try {
            writeStaticExport(file, openOutputStream(uri))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                if (update(uri, values, null, null) < 1) throw IOException()
            }
            uri
        } catch (e: Exception) {
            // Only this operation's newly inserted MediaStore row is ours to remove.
            runCatching { delete(uri, null, null) }
            throw e
        }
    }
}

private fun PaintViewModel.finishStaticExport(
    file: File,
    @StringRes errorRes: Int,
    onSuccess: (Uri) -> Unit,
    onError: (String) -> Unit,
    write: ContentResolver.() -> Uri,
) {
    viewModelScope.launch {
        val result = try {
            withContext(Dispatchers.IO) { appContext.contentResolver.write() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(getString(errorRes, e.message ?: getString(R.string.toast_save_failed_io)))
            return@launch
        } finally {
            file.delete()
        }
        onSuccess(result)
    }
}
