// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.files.*
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.studio.FillPatternEntry
import com.reverie.paint.studio.FillPatternLibrary
import com.reverie.paint.studio.StudioPresets
import com.reverie.paint.studio.brushPatternItems
import com.reverie.paint.studio.scaledFillPattern
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** New imports are registered brush assets. Only unregistered legacy copies can be removed here. */
internal class DesktopFillPatterns(root: File, private val brushes: DesktopBrushAssetStore) {
    private val folder = root.resolve("fill-patterns")
    private val lock = root.resolve("fill-patterns.lock")
    private val stored = Regex("""([a-f0-9]{64})_([^/\\\p{Cc}]{1,48})\.png""")

    /** Called on the engine worker before presets resolve their texture references. Leave old files intact. */
    fun restore(): Map<String, String> {
        val shared = brushes.restore().toMutableMap()
        for (entry in entries()) {
            val name = sharedName(entry.id)
            if (name in shared) continue
            try {
                val asset = brushes.preparePng(name, read(entry.id)).install(entry.name)
                shared[asset.filename] = asset.label
            } catch (_: IOException) {
                // One damaged tile or a read-only library must not hide the remaining patterns.
            }
        }
        return shared
    }

    private fun sharedName(id: String) = "rp_p_${id.substringBefore('_')}.png"

    fun library(presets: StudioPresets, choose: suspend () -> File?) = FillPatternLibrary(
        list = {
            val custom = presets.customPatterns
            val shared = brushPatternItems(presets.patterns, custom)
            withContext(Dispatchers.IO) {
                entries().filterNot { sharedName(it.id) in custom } +
                    shared.map { FillPatternEntry(it.filename, it.name, deletable = false) }
            }
        },
        thumbnail = { id ->
            if (stored.matches(id)) withContext(Dispatchers.IO) {
                try {
                    image(id, PREVIEW_EDGE)
                } catch (_: IOException) {
                    null
                }
            } else brushes.thumbnail(id)
        },
        load = { id -> withContext(Dispatchers.IO) { image(id) } },
        preview = { it },
        scaled = { tile, percent, smooth ->
            withContext(Dispatchers.Default) { scaledFillPattern(tile, percent, smooth) }
        },
        delete = { id ->
            if (id in presets.customPatterns || sharedName(id) in presets.customPatterns) false
            else withContext(Dispatchers.IO) {
                var removed = false
                withLibraryLock(lock) { removed = Files.deleteIfExists(local(id).toPath()) }
                removed
            }
        },
        importPattern = {
            choose()?.let { file ->
                val (asset, tile) = withContext(Dispatchers.IO) {
                    val saved = brushes.install(file)
                    saved to image(saved.filename)
                }
                presets.customPatterns = presets.customPatterns + (asset.filename to asset.label)
                tile
            }
        },
    )

    private fun entries(): List<FillPatternEntry> {
        if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return emptyList()
        return folder.listFiles().orEmpty().mapNotNull { file ->
            val match = stored.matchEntire(file.name) ?: return@mapNotNull null
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return@mapNotNull null
            FillPatternEntry(file.name, match.groupValues[2])
        }.sortedBy { it.name.lowercase() }
    }

    private fun local(id: String): File {
        valid(stored.matches(id) && Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS))
        val file = folder.resolve(id)
        valid(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        return file
    }

    private fun digest(png: ByteArray) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png))

    private fun read(id: String): ByteArray {
        val limit = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 5
        val bytes = Files.newInputStream(local(id).toPath(), NOFOLLOW_LINKS).use { it.readNBytes(limit + 1) }
        valid(bytes.size <= limit && digest(bytes) == id.substringBefore('_'))
        return bytes
    }

    private fun image(id: String, edge: Int = IMPORT_PATTERN_EDGE): ImageBitmap = when {
        stored.matches(id) -> decode(read(id), edge)
        id.startsWith("rp_p_") -> decode(brushes.archivePng(id), edge)
        else -> builtinPattern(id, edge) ?: fail(FileError.DAMAGED)
    }

    private fun decode(bytes: ByteArray, edge: Int) = MemoryCacheImageInputStream(bytes.inputStream()).use {
        readImage(it, true, IMPORT_PATTERN_EDGE, IMPORT_PATTERN_EDGE).thumbnail(edge).toComposeImageBitmap()
    }
}
