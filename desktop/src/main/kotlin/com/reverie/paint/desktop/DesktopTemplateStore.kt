// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.*
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.readKra
import com.reverie.paint.model.CanvasTemplate
import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.TemplateCatalog
import com.reverie.paint.model.TemplateCategories
import com.reverie.paint.model.TemplateEdit
import com.reverie.paint.studio.create.TemplateDetails
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Only app-owned UUID files enter the library. User filenames are display labels, never index paths. */
internal class DesktopTemplateStore(directory: File) {
    private val root = directory.resolve("templates").toPath().toAbsolutePath()
    private val index = root.resolve("templates_meta.json")
    private val maxIndexBytes = 4 * 1024 * 1024

    private fun file(id: String, ext: String): File {
        valid(UUID.fromString(id).toString() == id && ext in DocumentFiles.openExtensions)
        return root.resolve("$id.$ext").toFile()
    }

    @Synchronized
    fun load(): TemplateCatalog = fileIO(FileError.DAMAGED) {
        valid(!Files.isSymbolicLink(root))
        if (Files.notExists(index, NOFOLLOW_LINKS)) return@fileIO TemplateCatalog()
        valid(Files.isRegularFile(index, NOFOLLOW_LINKS))
        val bytes = Files.newInputStream(index, NOFOLLOW_LINKS).use { it.readNBytes(maxIndexBytes + 1) }
        valid(bytes.size <= maxIndexBytes)
        val data = JSONObject(bytes.decodeToString())
        supported(data.getInt("version") == 1)
        val tags = data.getJSONArray("categories")
        val categories = List(tags.length()) { tags.getString(it) }
        valid(categories.all(TemplateCategories::valid) && TemplateCategories.UNCATEGORIZED in categories)
        valid(categories.distinct().size == categories.size)
        val items = data.getJSONArray("templates")
        val ids = mutableSetOf<String>()
        val templates = List(items.length()) { i ->
            val item = items.getJSONObject(i)
            val id = item.getString("id")
            val stored = file(id, item.getString("format"))
            val category = item.getString("category")
            valid(ids.add(id) && category in categories && !Files.isSymbolicLink(stored.toPath()))
            CanvasTemplate(
                id, item.getString("name"), category, stored.path,
                width = item.getInt("width"), height = item.getInt("height"),
                dpi = item.getInt("dpi"), layerCount = item.getInt("layerCount"),
                description = item.getString("description"), createdAt = item.getLong("createdAt"),
            )
        }
        TemplateCatalog(categories, templates)
    }

    private fun publish(catalog: TemplateCatalog) {
        val items = JSONArray()
        for (t in catalog.templates) {
            items.put(JSONObject().apply {
                put("id", t.id)
                put("format", File(t.filePath).extension)
                put("name", t.name)
                put("category", t.category)
                put("description", t.description)
                put("createdAt", t.createdAt)
                put("width", t.width)
                put("height", t.height)
                put("dpi", t.dpi)
                put("layerCount", t.layerCount)
            })
        }
        val bytes = JSONObject().apply {
            put("version", 1)
            put("categories", JSONArray(catalog.categories))
            put("templates", items)
        }.toString().encodeToByteArray()
        if (bytes.size > maxIndexBytes) fail(FileError.LIMIT)
        atomicWrite(index.toFile()) { it.write(bytes) }
    }

    /** The sidecar lock serializes read/modify/write even when another desktop process is open. */
    @Synchronized
    private fun update(block: (TemplateCatalog) -> TemplateCatalog): TemplateCatalog = fileIO(FileError.WRITE) {
        Files.createDirectories(root)
        valid(!Files.isSymbolicLink(root))
        FileChannel.open(root.resolve(".lock"), CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
            channel.lock().use { block(load()) }
        }
    }

    fun edit(edit: TemplateEdit): TemplateCatalog = update { old ->
        val catalog = old.edited(edit)
        if (catalog != old) {
            publish(catalog)
            if (edit is TemplateEdit.Delete) {
                for (removed in old.templates.filter { it.id in edit.ids }) File(removed.filePath).delete()
            }
        }
        catalog
    }

    private fun insert(
        details: TemplateDetails, extension: String, dpi: Int? = null, write: (File) -> Unit,
    ): TemplateCatalog = update { old ->
        val id = UUID.randomUUID().toString()
        val stored = file(id, extension)
        Files.createFile(stored.toPath())
        try {
            write(stored)
            // Verify layer streams before publishing a KRA template, even if its preview looks intact.
            if (extension == "kra") archiveCodec.readKra(stored) { checkCanvas(it.width, it.height, it.planeCount) }
            // Validate compressed frames and indexed BMP rows before adding source files to the library.
            val decode = extension in listOf("webp", "bmp", "gif")
            val preview = readRecentPreview(stored, metadataOnly = !decode) ?: fail(FileError.DAMAGED)
            checkCanvas(preview.width, preview.height, preview.layers ?: 1)
            val template = CanvasTemplate(
                id, details.name, details.category, stored.path, width = preview.width, height = preview.height,
                dpi = dpi ?: preview.dpi ?: 300, layerCount = preview.layers ?: 0, description = details.description,
            )
            old.adding(template).also(::publish)
        } catch (e: Exception) {
            stored.delete()
            throw e
        }
    }

    fun importFile(source: File, category: String): TemplateCatalog {
        val version = FileVersion.observe(source)
        checkFileSize(source)
        val details = TemplateDetails(source.nameWithoutExtension, category, "")
        val length = source.length()
        return insert(details, source.extension.lowercase()) { stored ->
            source.inputStream().buffered().use { input ->
                stored.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var remaining = length
                    while (remaining > 0L) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read <= 0) fail(FileError.CHANGED)
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                    if (input.read() != -1) fail(FileError.CHANGED)
                }
            }
            version.checkCurrent()
        }
    }

    /** Only called on the serial engine queue. No save target, statistics or undo history is changed. */
    fun capture(
        details: TemplateDetails, dpi: Int, structured: Boolean, pigment: Boolean? = null,
        layerComps: LayerComps = LayerComps(),
    ) {
        insert(details, if (structured) "ora" else "revp", dpi) { stored ->
            val metadata = RasterMetadata(dpi = dpi, pigmentMixing = pigment, layerComps = layerComps)
            DocumentFiles.saveProject(stored, null, metadata)
        }
    }

    fun export(ids: Set<String>, destination: File) = fileIO(FileError.WRITE) {
        val selected = load().templates.filter { it.id in ids }
        valid(selected.size == ids.size && destination.isDirectory)
        val directory = destination.toPath()
        valid(directory.toRealPath() != root.toRealPath())
        for (item in selected) {
            val source = File(item.filePath)
            checkFileSize(source)
            val safe = item.name.filter { it.isLetterOrDigit() || it in " _-" }.trim().take(72)
            val stem = safe.ifBlank { item.id }
            val temp = Files.createTempFile(directory, ".reverie-", ".tmp")
            try {
                source.inputStream().use { input -> Files.newOutputStream(temp).use { input.copyTo(it) } }
                var suffix = ""
                var number = 1
                while (true) {
                    try {
                        Files.move(temp, directory.resolve("$stem$suffix.${source.extension}"))
                        break
                    } catch (_: FileAlreadyExistsException) {
                        suffix = " (${++number})"
                    }
                }
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }
}
