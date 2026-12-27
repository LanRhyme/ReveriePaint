// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.reverie.paint.core.brushstore.BrushMetadata
import com.reverie.paint.model.BrushBundleArchive
import com.reverie.paint.model.BrushBundleItem
import java.io.File

object KritaBundleManager {
    const val MIME_TYPE = BrushBundleArchive.MIME

    fun bundleFileName(title: String, native: Boolean = false) = BrushBundleArchive.fileName(title, native)

    /**
     * Builds and exports a standard Krita .bundle file containing the specified presets and brush tips.
     */
    fun exportBundle(
        context: Context? = null,
        bundleName: String,
        groupName: String,
        presets: List<Pair<String, File>>,
        tipAssets: List<File>,
        patternAssets: List<File> = emptyList(),
        customOutDir: File? = null,
        author: String = "",
        description: String = "",
        presetMetadata: Map<String, BrushMetadata> = emptyMap(),
        presetGroups: Map<String, String> = emptyMap(),
        myPaintPreviews: Map<String, File> = emptyMap(),
        reverieManifest: ByteArray? = null,
    ): File {
        val outDir = customOutDir ?: File(
            context?.cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp"), "export_bundles",
        )
        outDir.mkdirs()
        val bundle = File(outDir, bundleFileName(bundleName, reverieManifest != null))
        val available = presets.filter { it.second.exists() }
        val credits = available.mapNotNull { (name, file) ->
            presetMetadata[name]?.let { "paintoppresets/${file.name}" to it }
        }.toMap()
        fun item(file: File) = BrushBundleItem(file.name, file::inputStream)
        val previews = available.mapNotNull { (name, file) ->
            myPaintPreviews[name]?.takeIf { it.exists() }?.let { file.name to item(it) }
        }.toMap()
        val tags = available.mapNotNull { (name, file) -> presetGroups[name]?.let { file.name to it } }.toMap()
        bundle.outputStream().use { output ->
            BrushBundleArchive.write(
                output, bundleName, groupName, available.map { item(it.second) },
                tips = tipAssets.filter(File::exists).map(::item),
                patterns = patternAssets.filter(File::exists).map(::item),
                previews = previews,
                author = author.trim().ifBlank {
                    presetMetadata.values.map { it.author.trim() }.filter { it.isNotEmpty() }
                        .distinct().joinToString(", ")
                },
                description = description,
                groups = tags,
                credits = credits.takeIf { it.isNotEmpty() }?.let(BrushMetadata::encode),
                settings = reverieManifest,
            )
        }
        return bundle
    }

    /**
     * Share a bundle or kpp file via Android ACTION_SEND sheet
     */
    fun shareFile(context: Context, file: File, mimeType: String, title: String): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (e: Exception) {
            android.util.Log.e("KritaBundleManager", "shareFile failed", e)
            false
        }
    }
}
